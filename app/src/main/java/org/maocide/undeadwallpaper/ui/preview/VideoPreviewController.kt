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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.data.VideoFileManager
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.render.RenderGeometryCalculator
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
    private var decoderRetryJob: Job? = null
    private var ambientLoadJob: Job? = null
    private var lastAmbientVideoUri: String = ""
    private var lastRequestedUri: android.net.Uri? = null
    private var decoderRetryCount: Int = 0
    private var textureView: TextureView? = null
    private var isHostResumed: Boolean = false

    // Lazily created so constructing the controller (picker still open, no backdrop
    // needed yet) costs nothing; Phase 4 may inject a shared instance instead.
    private val videoFileManager: VideoFileManager by lazy {
        VideoFileManager(context.applicationContext)
    }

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
        cancelDecoderRetry()
        if (uri != lastRequestedUri) {
            decoderRetryCount = 0
            lastRequestedUri = uri
        }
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
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_READY) {
                                decoderRetryCount = 0
                            }
                        }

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
                                val failedUri = lastRequestedUri ?: getSelectedVideoUri()
                                val newUri = getSelectedVideoUri()
                                    ?: preferencesManager.getActiveVideoUri(getSelectedSlot())?.toUri()
                                if (newUri != null && newUri != failedUri) {
                                    onVideoMigrated(newUri)
                                    return
                                }
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.error_cannot_play_video),
                                    Toast.LENGTH_SHORT
                                ).show()
                                releasePlayer()
                                return
                            }

                            val isTransientDecoderError =
                                error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                                        error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
                                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                                        error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED

                            if (isTransientDecoderError && decoderRetryCount < MAX_DECODER_RETRIES && isHostResumed) {
                                val retryUri = lastRequestedUri ?: getSelectedVideoUri()
                                decoderRetryCount++
                                releasePlayer()
                                if (retryUri != null) {
                                    FileLogger.w(
                                        tag,
                                        "Transient preview decoder error (${error.errorCodeName}); retrying once in ${DECODER_RETRY_DELAY_MS}ms."
                                    )
                                    decoderRetryJob = coroutineScope.launch {
                                        delay(DECODER_RETRY_DELAY_MS)
                                        val activeUri = getSelectedVideoUri()
                                        if (isHostResumed && activeUri == retryUri) {
                                            loadVideo(retryUri)
                                        }
                                    }
                                }
                                return
                            }

                            Toast.makeText(
                                context,
                                context.getString(R.string.error_cannot_play_video),
                                Toast.LENGTH_SHORT
                            ).show()
                            releasePlayer()
                        }
                    })
                }
            previewPlayer = player
            previewFsm.processEvent(PreviewFsm.PreviewEvent.PlayerAttached(player))
        }

        player.setMediaItem(MediaItem.fromUri(uri))

        if (surface != null && surface.isValid) {
            player.setVideoSurface(surface)
            player.prepare()
        } else {
            attachPlayerToGlSurface()
        }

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
        // Tuning edits (backdrop mode/zoom) arrive through this overload without a URI;
        // resolve the selected preview URI (guarded by fileName) so backdrop toggles
        // load/clear the ambient bitmap without requiring a playback restart.
        val ambientUri = getSelectedVideoUri()
            ?: preferencesManager.getActiveVideoUri(getSelectedSlot())?.toUri()
        if (ambientUri != null && ambientUri.lastPathSegment == settings.fileName) {
            updateAmbientBackdrop(ambientUri, settings)
        }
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
        updateAmbientBackdrop(targetUri, settings)
        renderer.requestRender()
    }

    /**
     * Feeds the pre-blurred ambient backdrop bitmap for [targetUri] into the GL layer
     * (off the main thread), unless the backdrop mode is solid or the video quad
     * potentially occludes the whole preview viewport.
     */
    private fun updateAmbientBackdrop(targetUri: android.net.Uri, settings: VideoSettings) {
        val renderer = previewGlRenderer ?: return
        val targetUriString = targetUri.toString()
        val previewW = textureView?.width?.takeIf { it > 0 } ?: 0
        val previewH = textureView?.height?.takeIf { it > 0 } ?: 0
        val isBackdropVisible = RenderGeometryCalculator.isBackdropPotentiallyVisible(
            settings = settings,
            viewportWidth = previewW,
            viewportHeight = previewH,
            isParallaxEnabled = false
        )

        if (settings.backdropMode == BackdropMode.SOLID_COLOR || !isBackdropVisible) {
            ambientLoadJob?.cancel()
            ambientLoadJob = null
            lastAmbientVideoUri = ""
            renderer.setAmbientBackdrop(null)
        } else if (targetUriString != lastAmbientVideoUri) {
            lastAmbientVideoUri = targetUriString
            ambientLoadJob?.cancel()
            ambientLoadJob = coroutineScope.launch {
                try {
                    val ambientBitmap = withContext(Dispatchers.IO) {
                        videoFileManager.getOrGenerateAmbientBackdrop(targetUri)
                    }
                    previewGlRenderer?.setAmbientBackdrop(ambientBitmap)
                    previewGlRenderer?.requestRender()
                } catch (e: Exception) {
                    if (e is CancellationException) {
                        throw e
                    }
                    FileLogger.e(tag, "Error loading ambient backdrop for preview", e)
                }
            }
        }
    }

    fun onResume(targetUri: android.net.Uri?) {
        cancelDecoderRetry()
        decoderRetryCount = 0
        isHostResumed = true
        previewFsm.processEvent(PreviewFsm.PreviewEvent.HostResumed(true))
        updateSurfaceDimensions()
        if (targetUri != null && previewPlayer == null) {
            loadVideo(targetUri)
        }
    }

    fun onPause() {
        cancelDecoderRetry()
        decoderRetryCount = 0
        isHostResumed = false
        previewFsm.processEvent(PreviewFsm.PreviewEvent.HostResumed(false))
        releasePlayer()
        releaseGlRenderer()
    }

    fun cleanup() {
        isHostResumed = false
        cancelDecoderRetry()
        decoderRetryCount = 0
        lastRequestedUri = null
        ambientLoadJob?.cancel()
        ambientLoadJob = null
        lastAmbientVideoUri = ""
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
                if (player.playbackState == Player.STATE_IDLE) {
                    player.prepare()
                }
                refreshTransforms(forceRedraw = false)
            } else if (previewPlayer === player && previewGlRenderer === renderer) {
                FileLogger.e(tag, "Preview GL surface unavailable; aborting preview playback.")
                releasePlayer()
            }
        }
    }

    private fun cancelDecoderRetry() {
        decoderRetryJob?.cancel()
        decoderRetryJob = null
    }

    private fun releasePlayer() {
        cancelDecoderRetry()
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
        ambientLoadJob?.cancel()
        ambientLoadJob = null
        lastAmbientVideoUri = ""
        previewGlRenderer?.release()
        previewGlRenderer = null
    }

    companion object {
        private const val PREVIEW_MIN_BUFFER_MS = 500
        private const val PREVIEW_MAX_BUFFER_MS = 1_500
        private const val PREVIEW_BUFFER_FOR_PLAYBACK_MS = 50
        private const val PREVIEW_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 150
        private const val PREVIEW_BUFFER_BYTES = 2 * 1024 * 1024
        private const val MAX_DECODER_RETRIES = 1
        private const val DECODER_RETRY_DELAY_MS = 300L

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
