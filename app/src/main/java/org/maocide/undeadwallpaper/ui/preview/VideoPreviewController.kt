package org.maocide.undeadwallpaper.ui.preview

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultAllocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.utils.FileLogger
import java.io.FileNotFoundException
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/**
 * Controller governing the video preview surface, OpenGL ES [PreviewVideoRenderer],
 * and Media3 [ExoPlayer] lifecycle for the Compose preview card.
 *
 * Decoupled from any View binding: the Compose layer owns a [TextureView] inside an
 * `AndroidView` and calls [bind] / [unbind] and [onResume] / [onPause] from its
 * lifecycle effects. Playback is muted and looping.
 *
 * Transforms are slot-aware: settings are always read with
 * `(getSelectedSlot(), fileName)` so tuning one slot never leaks into another.
 */
@OptIn(UnstableApi::class)
class VideoPreviewController(
    private val context: Context,
    private val preferencesManager: PreferencesManager,
    private val coroutineScope: CoroutineScope,
    private val previewFsm: PreviewFsm,
    private val getSelectedVideoUri: () -> android.net.Uri?,
    private val getSelectedSlot: () -> WallpaperSlot = { WallpaperSlot.HOME_LIGHT },
    private val onVideoMigrated: (android.net.Uri) -> Unit = {}
) {
    private val tag = "VideoPreviewController"

    private var previewPlayer: ExoPlayer? = null
    private var previewGlRenderer: PreviewVideoRenderer? = null
    private var previewSurfaceAttachmentJob: Job? = null
    private var textureView: TextureView? = null
    private var isHostResumed: Boolean = false

    val needsRecovery: Boolean
        get() = previewPlayer == null || previewPlayer?.playerError != null

    /**
     * Attaches this controller to [view] (called from the Compose `AndroidView`
     * factory/update). Safe to call repeatedly with the same view.
     */
    fun bind(view: TextureView) {
        if (textureView === view) return
        textureView = view
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                if (!isHostResumed) return
                ensureGlRenderer().onSurfaceAvailable(surface, width, height)
                attachPlayerToGlSurface()
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                previewGlRenderer?.onSurfaceSizeChanged(width, height)
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                previewPlayer?.clearVideoSurface()
                releaseGlRenderer()
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                // No-op
            }
        }
        if (view.isAvailable) {
            val surface = view.surfaceTexture
            if (surface != null && isHostResumed) {
                ensureGlRenderer().onSurfaceAvailable(surface, view.width, view.height)
                attachPlayerToGlSurface()
            }
        }
    }

    fun unbind() {
        textureView?.surfaceTextureListener = null
        textureView = null
        cleanup()
    }

    /** Kept for lifecycle callers; Compose sizing is handled by the container. */
    fun updateSurfaceDimensions() {
        val view = textureView ?: return
        if (view.width > 0 && view.height > 0) {
            previewGlRenderer?.onSurfaceSizeChanged(view.width, view.height)
        }
    }

    fun loadVideo(uri: android.net.Uri) {
        val renderer = ensureGlRenderer()
        val surface = renderer.getVideoSurface()

        var player = previewPlayer
        if (player?.playerError != null) {
            releasePlayer()
            player = null
        }

        if (player == null) {
            val loadControl = DefaultLoadControl.Builder()
                .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
                .setBufferDurationsMs(
                    PREVIEW_MIN_BUFFER_MS,
                    PREVIEW_MAX_BUFFER_MS,
                    PREVIEW_BUFFER_FOR_PLAYBACK_MS,
                    PREVIEW_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
                )
                .setTargetBufferBytes(PREVIEW_BUFFER_BYTES)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()

            player = ExoPlayer.Builder(context)
                .setLoadControl(loadControl)
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_ALL
                    volume = 0f

                    addListener(object : Player.Listener {
                        override fun onVideoSizeChanged(videoSize: VideoSize) {
                            if (videoSize.width > 0 && videoSize.height > 0) {
                                previewGlRenderer?.setVideoSize(videoSize.width, videoSize.height)
                                previewGlRenderer?.requestRender()
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            FileLogger.e(tag, "ExoPlayer error in preview: ${error.message}", error)

                            var isFileNotFound = false
                            var currentCause: Throwable? = error
                            while (currentCause != null) {
                                if (currentCause is FileNotFoundException) {
                                    isFileNotFound = true
                                    break
                                }
                                currentCause = currentCause.cause
                            }

                            if (isFileNotFound) {
                                val newUri = getSelectedVideoUri()
                                    ?: preferencesManager.getActiveVideoUri(getSelectedSlot())?.toUri()
                                if (newUri != null) {
                                    onVideoMigrated(newUri)
                                }
                                return
                            }

                            Toast.makeText(
                                context,
                                context.getString(R.string.error_cannot_play_video),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    })
                }
            previewPlayer = player
            previewFsm.processEvent(PreviewFsm.PreviewEvent.PlayerAttached(player))
        }

        if (surface != null && surface.isValid) {
            player.setVideoSurface(surface)
        } else {
            attachPlayerToGlSurface()
        }

        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()

        refreshTransforms(uri = uri, forceRedraw = false)
    }

    fun refreshTransforms(settings: VideoSettings, forceRedraw: Boolean = false) {
        val renderer = previewGlRenderer ?: return
        val w = settings.width ?: 0
        val h = settings.height ?: 0
        if (w > 0 && h > 0) {
            renderer.setVideoSize(w, h)
        }
        renderer.publishTransforms(settings)
        if (forceRedraw) {
            renderer.requestRender()
        }
    }

    fun refreshTransforms(uri: android.net.Uri? = null, forceRedraw: Boolean = false) {
        val renderer = previewGlRenderer ?: return
        val targetUri = uri
            ?: getSelectedVideoUri()
            ?: preferencesManager.getActiveVideoUri(getSelectedSlot())?.toUri()
            ?: return
        val fileName = targetUri.lastPathSegment ?: return
        val settings = preferencesManager.getVideoSettings(getSelectedSlot(), fileName)
        refreshTransforms(settings, forceRedraw)
        renderer.requestRender()
    }

    fun onResume(targetUri: android.net.Uri?) {
        isHostResumed = true
        previewFsm.processEvent(PreviewFsm.PreviewEvent.HostResumed(true))
        updateSurfaceDimensions()
        if (targetUri != null && previewPlayer == null) {
            loadVideo(targetUri)
        }
    }

    fun onPause() {
        isHostResumed = false
        previewFsm.processEvent(PreviewFsm.PreviewEvent.HostResumed(false))
        releasePlayer()
        releaseGlRenderer()
    }

    fun cleanup() {
        isHostResumed = false
        previewSurfaceAttachmentJob?.cancel()
        previewSurfaceAttachmentJob = null
        textureView?.surfaceTextureListener = null
        textureView = null
        releasePlayer()
        releaseGlRenderer()
    }

    private fun ensureGlRenderer(): PreviewVideoRenderer {
        val existing = previewGlRenderer
        val view = textureView
        val w = view?.width?.takeIf { it > 0 } ?: 0
        val h = view?.height?.takeIf { it > 0 } ?: 0

        if (existing != null) {
            if (view?.isAvailable == true) {
                val texture = view.surfaceTexture
                if (texture != null) {
                    existing.onSurfaceAvailable(texture, w, h)
                }
            }
            return existing
        }

        val renderer = PreviewVideoRenderer(context.applicationContext)
        previewGlRenderer = renderer

        if (view?.isAvailable == true) {
            val texture = view.surfaceTexture
            if (texture != null) {
                renderer.onSurfaceAvailable(texture, w, h)
            }
        }
        return renderer
    }

    private fun attachPlayerToGlSurface() {
        val player = previewPlayer ?: return
        val renderer = previewGlRenderer ?: return

        previewSurfaceAttachmentJob?.cancel()
        previewSurfaceAttachmentJob = coroutineScope.launch {
            val surface = withTimeoutOrNull(3000L.milliseconds) {
                renderer.waitForVideoSurface()
            }
            if (surface != null && surface.isValid && previewPlayer === player && previewGlRenderer === renderer) {
                player.setVideoSurface(surface)
                refreshTransforms(forceRedraw = false)
            }
        }
    }

    private fun releasePlayer() {
        previewSurfaceAttachmentJob?.cancel()
        previewSurfaceAttachmentJob = null
        previewFsm.processEvent(PreviewFsm.PreviewEvent.PlayerReleased)
        previewPlayer?.stop()
        previewPlayer?.clearVideoSurface()
        previewPlayer?.release()
        previewPlayer = null
    }

    private fun releaseGlRenderer() {
        previewSurfaceAttachmentJob?.cancel()
        previewSurfaceAttachmentJob = null
        previewGlRenderer?.release()
        previewGlRenderer = null
    }

    companion object {
        private const val PREVIEW_MIN_BUFFER_MS = 500
        private const val PREVIEW_MAX_BUFFER_MS = 1_500
        private const val PREVIEW_BUFFER_FOR_PLAYBACK_MS = 50
        private const val PREVIEW_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 150
        private const val PREVIEW_BUFFER_BYTES = 2 * 1024 * 1024

        /**
         * Pure calculation of phone frame dimensions inside the preview container.
         * Enforces proportional aspect scaling of [screenRatio] with [insetPx] boundary clearance.
         */
        fun calculateFrameDimensions(
            containerWidth: Int,
            containerHeight: Int,
            insetPx: Int,
            screenRatio: Float
        ): Pair<Int, Int> {
            if (containerWidth <= 0 || containerHeight <= 0) return Pair(0, 0)
            val maxAvailableWidth = (containerWidth - insetPx * 2).coerceAtLeast(1)
            val maxAvailableHeight = (containerHeight - insetPx * 2).coerceAtLeast(1)
            val availableRatio = maxAvailableWidth.toFloat() / maxAvailableHeight.toFloat()

            val targetWidth: Int
            val targetHeight: Int
            if (screenRatio <= availableRatio) {
                targetHeight = maxAvailableHeight
                targetWidth = (maxAvailableHeight * screenRatio).roundToInt().coerceAtLeast(1)
            } else {
                targetWidth = maxAvailableWidth
                targetHeight = (maxAvailableWidth / screenRatio).roundToInt().coerceAtLeast(1)
            }
            return Pair(targetWidth, targetHeight)
        }
    }
}
