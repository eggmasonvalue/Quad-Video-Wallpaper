package org.maocide.undeadwallpaper.service

import org.maocide.undeadwallpaper.BuildConfig

import org.maocide.undeadwallpaper.data.PlaylistManager
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.data.SlotResolver
import org.maocide.undeadwallpaper.data.VideoFileManager
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.PlaybackMode
import org.maocide.undeadwallpaper.model.SlotTarget
import org.maocide.undeadwallpaper.model.UiModeKind
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.model.ScalingMode
import org.maocide.undeadwallpaper.model.StartTime
import org.maocide.undeadwallpaper.model.StatusBarColor
import org.maocide.undeadwallpaper.render.RenderGeometryCalculator
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import org.maocide.undeadwallpaper.utils.FileLogger
import org.maocide.undeadwallpaper.utils.HapticHelper

import android.app.KeyguardManager
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.service.wallpaper.WallpaperService
import android.view.Display
import android.view.MotionEvent
import android.view.Surface


import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maocide.undeadwallpaper.event.WallpaperEvent
import org.maocide.undeadwallpaper.event.WallpaperEventBus
import org.maocide.undeadwallpaper.input.WallpaperGestureManager
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.kinetic.KineticDeltas
import org.maocide.undeadwallpaper.kinetic.KineticTransformPipeline
import org.maocide.undeadwallpaper.model.KineticEffectType


import kotlin.math.log
import kotlin.random.Random


class UndeadWallpaperService : WallpaperService() {

    companion object {
        private const val PARALLAX_FRAME_RATE_SETTLE_MS = 250L
    }

    // The currently created engine (home, lock and preview engines are
    // separate instances over time; only one is forwarded config changes).
    private var activeEngine: MyWallpaperEngine? = null

    private enum class RefreshOutcome { RELOAD_REQUESTED, REFRESHED_ONLY, EMPTY_BLACK, PENDING_INIT, NO_CHANGE }

    override fun onCreateEngine(): Engine {
        val engine = MyWallpaperEngine()
        activeEngine = engine
        return engine
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Light/dark appearance flipped: re-resolve the slot for this engine.
        activeEngine?.handleConfigurationChanged(newConfig)
    }


    private inner class MyWallpaperEngine : Engine(), WallpaperPlayerListener {

        private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        // Lazy instantiation for performance reuse
        private val prefs by lazy { PreferencesManager(baseContext) }
        private val playlistManager by lazy { PlaylistManager(baseContext, prefs) }
        private val videoFileManager by lazy { VideoFileManager(baseContext) }
        private lateinit var currentScalingMode: ScalingMode

        private val wallpaperPlayer = WallpaperPlayer(baseContext, this)
        private val fsm = EngineFSM()

        private fun processEvent(event: EngineEvent) {
            val effect = fsm.transition(event)
            when (effect) {
                is EngineEffect.StartInitialization -> {
                    renderer?.setErrorFallback(false)
                    initializePlayer(effect.lumaScale)
                }

                is EngineEffect.ApplyPlayWhenReady -> wallpaperPlayer.setPlayWhenReadyAsync(effect.play)
                is EngineEffect.StartErrorFallback -> handleErrorFallback(effect.cause, effect.isZeroDecoder)
                is EngineEffect.StartRelease -> {
                    renderer?.setErrorFallback(false)
                    releasePlayer()
                }

                is EngineEffect.None -> { /* no-op */
                }
            }
            // A slot change latched while Initializing is applied now that a
            // stable player exists (or has been released).
            if (event is EngineEvent.InitializationComplete && pendingSlotChange) {
                pendingSlotChange = false
                refreshResolvedSlot("pendingAfterInit")
            }
        }

        /**
         * Neutral static error screen: release the player (returning decoders
         * to the OS) and let the GL renderer draw the static error frame.
         * No bundled media asset is played in the error state.
         */
        private fun handleErrorFallback(cause: String, isZeroDecoder: Boolean) {
            FileLogger.e(TAG, "Entering error fallback. Cause: $cause, ZeroDecoder: $isZeroDecoder")

            playerSetupJob?.cancel()
            transitionJob?.cancel()
            renderer?.setIsTransitioning(false)

            playbackWatchdog.stop()
            gestureManager.destroy()
            kineticPipeline.reset()
            frameRateController.clearParallaxBoost()
            frameRateController.onPlaybackCleared()
            ambientBackdropJob?.cancel()
            ambientBackdropJob = null
            lastAmbientVideoUri = ""
            renderer?.setAmbientBackdrop(null)
            syncFrameRate()

            // Serialized release: chain onto any in-flight release so decoders are
            // deterministically returned to the OS before any re-initialization.
            val previousRelease = playerReleaseJob
            playerReleaseJob = serviceScope.launch {
                previousRelease?.join()
                if (wallpaperPlayer.getPlayerInstance() != null) {
                    wallpaperPlayer.releaseAsync().join()
                }
            }
            renderer?.setErrorFallback(true)
        }

        private var surfaceHolder: SurfaceHolder? = null
        private var playheadTime: Long = 0L
        private val TAG: String = javaClass.simpleName
        private var isScalingModeSet = false
        private var useFallbackSurface = false
        private var activeLumaScale: Float = 1.0f

        private var currentPlaybackMode = PlaybackMode.LOOP

        private var loadedVideoUriString = ""
        private var lastAmbientVideoUri = ""
        private var hasPlaybackCompleted = false

        // --- 4-slot resolution state ---
        /** Slot currently requested (target x mode), before fallback. */
        private var requestedSlot: WallpaperSlot? = null
        /** Slot [SlotResolver] currently resolves to for this engine (may be a fallback). */
        private var resolvedSlot: WallpaperSlot? = null
        /** Slot whose video is actually loaded in the player. */
        private var loadedSlot: WallpaperSlot? = null
        /** A slot change arrived while Initializing; re-evaluated on InitializationComplete. */
        private var pendingSlotChange = false
        /** Last flags reported by [Engine.getWallpaperFlags]. */
        private var wallpaperFlags: Int = 0
        /** Latched target for shared (HOME+LOCK) engines while not visible. */
        private var lastKnownTarget: SlotTarget = SlotTarget.HOME

        private val frameRateController = SurfaceFrameRateController(
            scope = serviceScope,
            settleDelayMs = PARALLAX_FRAME_RATE_SETTLE_MS,
            target = object : SurfaceFrameRateTarget {
                override fun isSurfaceValid(): Boolean = surfaceHolder?.surface?.isValid == true

                override fun setFrameRate(frameRate: Float, compatibility: Int) {
                    val surface = surfaceHolder?.surface ?: return
                    if (!surface.isValid) return
                    surface.setFrameRate(
                        frameRate,
                        compatibility,
                        Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
                    )
                    FileLogger.i(TAG, "Surface frame rate vote: rate=$frameRate, compatibility=$compatibility")
                }

                override fun setPresentationTimeEnabled(enabled: Boolean) {
                    renderer?.setPresentationTimeEnabled(enabled)
                }
            }
        )

        private var renderer: GLVideoRenderer? = null

        // Hardware Info

        private var playerSetupJob: kotlinx.coroutines.Job? = null
        private var transitionJob: kotlinx.coroutines.Job? = null
        private var playerReleaseJob: kotlinx.coroutines.Job? = null
        private var ambientBackdropJob: kotlinx.coroutines.Job? = null

        private val playbackWatchdog = PlaybackWatchdog(wallpaperPlayer.playbackDispatcher) {
            FileLogger.e(TAG, "Watchdog: STALL CONFIRMED. Restarting player.")
            processEvent(EngineEvent.InitializeRequested) // Force restart
        }

        // Touch Interaction State
        private var isCurrentlyListeningForTouch = true // Engine onCreate defaults to true
        private val parallaX: Float = 0.5f - (Random.nextFloat() * 0.30f - 0.15f)

        private var surfaceWidth = 0
        private var surfaceHeight = 0
        private val currentKineticDeltas = KineticDeltas()

        private val kineticPipeline = KineticTransformPipeline(
            onDeltasUpdated = { deltas ->
                currentKineticDeltas.copyFrom(deltas)
                // Publish against the renderer's cached base settings snapshot (no prefs
                // IPC per Choreographer tick), gated on Ready so transforms never
                // synthesize behind the static error overlay.
                if (renderer?.isTransitioning() != true && fsm.state is EngineState.Ready) {
                    renderer?.publishKineticDeltas(currentKineticDeltas)
                }
            },
            requestRender = {
                renderer?.requestRender()
            },
            onActiveStateChanged = { isActive ->
                frameRateController.onKineticActiveChanged(isActive)
            }
        )

        // Initialize gesture manager
        private val gestureManager = WallpaperGestureManager(
            context = baseContext,
            isDisplayActive = { isDefaultDisplay() && activeLumaScale > 0.0f },
            onKineticTouch = { x, y ->
                val triggered = kineticPipeline.onTouch(x, y, surfaceWidth, surfaceHeight)
                if (triggered && prefs.isKineticHapticsEnabled()) {
                    HapticHelper.performKineticImpactFeedback(applicationContext, kineticPipeline.effectType)
                }
            }
        )

        private fun isEnginePlayingVideo(): Boolean {
            val state = fsm.state
            return !hasPlaybackCompleted &&
                    state !is EngineState.Uninitialized &&
                    state !is EngineState.Releasing &&
                    !(state is EngineState.ErrorFallback && state.isZeroDecoder)
        }

        private fun syncFrameRate() {
            frameRateController.sync(isVisible = isVisible, isPlayingVideo = isEnginePlayingVideo())
        }

        /**
         * Reloads the player immediately when this (live) engine is visible. When hidden
         * (e.g. behind fullscreen Settings while the in-app preview holds a VPU decoder),
         * releases the stale player and defers initialization until
         * [onVisibilityChanged] regains visibility. Preview engines are exempt: the
         * system-picker preview is the surface actually being viewed.
         */
        private fun requestReinitOrDeferWhileHidden(reason: String) {
            resetPlaybackTimeline()
            if (isVisible || isPreview) {
                processEvent(EngineEvent.InitializeRequested)
            } else {
                FileLogger.i(TAG, "$reason while hidden: releasing stale player and deferring init until visible.")
                loadedVideoUriString = ""
                processEvent(EngineEvent.ReleaseRequested)
            }
        }

        /**
         * Resets the internal playback timeline variables.
         * @param seekPlayerToStart If true, also forces the active ExoPlayer instance to rewind to the beginning.
         */
        private fun resetPlaybackTimeline(seekPlayerToStart: Boolean = false) {
            playheadTime = 0L
            hasPlaybackCompleted = false
            if (seekPlayerToStart) {
                wallpaperPlayer.seekToDefaultPositionAsync()
            }
        }

        /**
         * Retrieves VideoSettings for the provided uri String.
         * @param uriString the uri string of the video to get settings from.
         */
        /** The slot this engine's playback/settings currently belong to. */
        private fun playbackSlot(): WallpaperSlot =
            loadedSlot ?: resolvedSlot ?: WallpaperSlot.HOME_LIGHT

        private fun getSettingsForUri(uriString: String): VideoSettings {
            val fileName = uriString.toUri().lastPathSegment ?: ""
            return prefs.getVideoSettings(playbackSlot(), fileName)
        }

        private fun updateActiveVideoState(newUriString: String) {
            loadedVideoUriString = newUriString
            val slot = playbackSlot()
            loadedSlot = slot
            prefs.saveActiveVideoUri(slot, newUriString)
        }

        private fun updateTouchListeningState() {
            val wantsTouchEvents = kineticPipeline.isEnabled

            // ONLY tell the OS to change the touch state if it's different from the current state.
            if (isCurrentlyListeningForTouch != wantsTouchEvents) {
                // BUGFIX: We MUST update our local state flag BEFORE calling setTouchEventsEnabled.
                // On some Android devices, setTouchEventsEnabled triggers a synchronous updateSurface()
                // which instantly fires onVisibilityChanged -> initializePlayer -> updateTouchListeningState.
                // If we don't update the flag first, we enter an infinite recursion loop.
                isCurrentlyListeningForTouch = wantsTouchEvents
                setTouchEventsEnabled(wantsTouchEvents)
                FileLogger.i(TAG, "Touch events enabled changed to: $wantsTouchEvents")
            }
        }

        @OptIn(UnstableApi::class)
        private suspend fun bindPlaylistToPlayer(keepCurrentPlayback: Boolean) {
            val dataSourceFactory = DefaultDataSource.Factory(baseContext)
            val mediaSourceFactory = ProgressiveMediaSource.Factory(dataSourceFactory)

            val mediaUri = getMediaUri() ?: return

            val slot = playbackSlot()
            val playlistUris = playlistManager.getPlaylistUris(slot)

            // Hybrid Gapless Batching:
            // Fetch the chunk of consecutive URIs that share identical visual settings.
            val chunkUris = playlistManager.getGaplessChunkUris(loadedVideoUriString, currentPlaybackMode, playlistUris, slot)

            // If the chunk is empty for some reason, fallback to the single mediaUri
            val urisToLoad = if (chunkUris.isNotEmpty()) chunkUris else listOf(loadedVideoUriString)

            val mediaSources = urisToLoad.map { uriStr ->
                val parsedUri = uriStr.toUri()
                val mediaItem = MediaItem.Builder().setUri(parsedUri).setMediaId(uriStr).build()
                mediaSourceFactory.createMediaSource(mediaItem)
            }

            // Full-Playlist Loop Optimization:
            // If the chunk we built contains every video in the playlist, they all share settings!
            // We can safely enable ExoPlayer's internal REPEAT_MODE_ALL. This gives perfect gapless looping
            // without ever hitting STATE_ENDED and incurring the manual flush pause.
            val canLoopAll = currentPlaybackMode == PlaybackMode.LOOP_ALL
                    && playlistUris.isNotEmpty() && chunkUris.size == playlistUris.size

            // Single-Item Shuffle Optimization:
            // With only 1 video in the playlist, shuffling has no sequence to regenerate.
            // We can safely loop it seamlessly instead of hitting STATE_ENDED and re-initializing the decoder.
            // NOTE: Multi-video SHUFFLE (> 1) MUST hit STATE_ENDED with REPEAT_MODE_OFF to regenerate a newly randomized sequence loop.
            val canLoopSingleVideoShuffle = currentPlaybackMode == PlaybackMode.SHUFFLE
                    && playlistUris.size == 1 && chunkUris.isNotEmpty()

            if (canLoopAll || canLoopSingleVideoShuffle) {
                wallpaperPlayer.setRepeatModeAsync(Player.REPEAT_MODE_ALL)
            } else if (currentPlaybackMode == PlaybackMode.LOOP_ALL || currentPlaybackMode == PlaybackMode.SHUFFLE) {
                wallpaperPlayer.setRepeatModeAsync(Player.REPEAT_MODE_OFF)
            }

            wallpaperPlayer.setMediaSourcesAsync(mediaSources)

            val pos = if (keepCurrentPlayback) {
                wallpaperPlayer.getCurrentPositionSuspend()
            } else {
                playheadTime
            }
            wallpaperPlayer.seekToAsync(0, pos)

            // If the player died from a background buffer error on the deleted file,
            // setMediaSources won't automatically restart it. We MUST call prepare!
            // (If it's already playing, prepare() is a safe no-op).
            wallpaperPlayer.prepareAsync()
        }


        /**
         * Home, lock and preview engines coexist: an engine only reacts to
         * slot events for the slot it requested, resolved to, or loaded.
         */
        private fun eventAppliesToThisEngine(slot: WallpaperSlot): Boolean =
            slot == requestedSlot || slot == resolvedSlot || slot == loadedSlot

        /**
         * After a refresh that did not itself start (or latch) an init, make
         * sure a player exists when there is a resolved video but the FSM is
         * in a non-playing state.
         */
        private fun ensurePlayingAfterRefresh(outcome: RefreshOutcome) {
            if (outcome == RefreshOutcome.RELOAD_REQUESTED ||
                outcome == RefreshOutcome.PENDING_INIT ||
                outcome == RefreshOutcome.EMPTY_BLACK
            ) {
                return
            }
            if (resolvedSlot != null && fsm.state !is EngineState.Initializing && fsm.state !is EngineState.Ready) {
                processEvent(EngineEvent.InitializeRequested)
            }
        }

        // Listen for internal configuration & playback events securely in-process
        private fun observeWallpaperEvents() {
            serviceScope.launch {
                WallpaperEventBus.events.collect { event ->
                    when (event) {
                        is WallpaperEvent.SlotVideoChanged -> {
                            if (!eventAppliesToThisEngine(event.slot)) {
                                FileLogger.d(TAG, "Ignoring SlotVideoChanged for ${event.slot} (this engine: requested=$requestedSlot resolved=$resolvedSlot loaded=$loadedSlot)")
                                return@collect
                            }
                            FileLogger.i(TAG, "Event received: Slot video changed for ${event.slot}, re-resolving.")
                            resetPlaybackTimeline()
                            loadedVideoUriString = ""
                            if (isVisible || isPreview) {
                                val outcome = refreshResolvedSlot("SlotVideoChanged")
                                ensurePlayingAfterRefresh(outcome)
                            } else {
                                // Hidden live engine: latch the new resolution and release
                                // the stale decoder; onVisibilityChanged(true) re-resolves
                                // (URI differs from the cleared loaded URI) and re-inits.
                                computeAndLatchResolution()
                                loadedVideoUriString = ""
                                if (fsm.state is EngineState.Ready || fsm.state is EngineState.Initializing) {
                                    processEvent(EngineEvent.ReleaseRequested)
                                }
                            }
                            if (isVisible) notifyColorsChanged()
                        }

                        is WallpaperEvent.SlotPlaybackModeChanged -> {
                            if (!eventAppliesToThisEngine(event.slot)) {
                                FileLogger.d(TAG, "Ignoring SlotPlaybackModeChanged for ${event.slot}")
                                return@collect
                            }
                            FileLogger.i(TAG, "Event received: Playback mode changed for ${event.slot}, full re-initialization requested.")
                            if (fsm.state is EngineState.Initializing) {
                                pendingSlotChange = true
                            } else {
                                resolvedSlot?.let { currentPlaybackMode = prefs.getSlotPlaybackMode(it) }
                                requestReinitOrDeferWhileHidden("Slot playback mode changed")
                            }
                        }

                        is WallpaperEvent.StatusBarColorChanged -> {
                            FileLogger.i(TAG, "Event received: Color changed -> Update just sys colors.")
                            if (isVisible) notifyColorsChanged()
                        }

                        is WallpaperEvent.ThemeColorsChanged -> {
                            if (!eventAppliesToThisEngine(event.slot)) {
                                FileLogger.d(TAG, "Ignoring ThemeColorsChanged for ${event.slot}")
                                return@collect
                            }
                            FileLogger.i(TAG, "Event received: Theme colors changed for ${event.slot} (isAnchorVideo=${event.isAnchorVideo}).")
                            if (isVisible && event.isAnchorVideo) {
                                notifyColorsChanged()
                            }
                        }

                        is WallpaperEvent.PlaylistReordered -> {
                            FileLogger.i(TAG, "Event received: Playlist reordered for ${event.slot}. Syncing ExoPlayer timeline.")
                            // A reorder/removal may change which slot resolves; re-evaluate first.
                            val outcome = refreshResolvedSlot("PlaylistReordered")
                            if (outcome == RefreshOutcome.NO_CHANGE &&
                                fsm.state is EngineState.Ready &&
                                eventAppliesToThisEngine(event.slot)
                            ) {
                                bindPlaylistToPlayer(keepCurrentPlayback = true)
                            }
                        }

                        is WallpaperEvent.VideoSettingsChanged -> {
                            if (!eventAppliesToThisEngine(event.slot)) {
                                FileLogger.d(TAG, "Ignoring VideoSettingsChanged for ${event.fileName} in ${event.slot}")
                                return@collect
                            }
                            FileLogger.i(
                                TAG,
                                "Event received: Video settings changed for ${event.fileName} in ${event.slot}"
                            )
                            if (currentPlaybackMode == PlaybackMode.LOOP_ALL || currentPlaybackMode == PlaybackMode.SHUFFLE) {
                                requestReinitOrDeferWhileHidden("Video settings changed in playlist mode")
                            } else {
                                val activeFileName = loadedVideoUriString.toUri().lastPathSegment
                                if (activeFileName == event.fileName) {
                                    refreshRenderer()
                                    renderer?.requestRender()
                                }
                            }
                        }

                        is WallpaperEvent.KineticSettingsChanged -> {
                            FileLogger.i(TAG, "Event received: Kinetic settings changed.")
                            kineticPipeline.effectType = prefs.getKineticEffectType()
                            kineticPipeline.intensity = prefs.getKineticIntensity()
                            updateTouchListeningState()
                        }

                        is WallpaperEvent.ParallaxChanged -> {
                            FileLogger.i(TAG, "Event received: Parallax changed.")
                            if (!prefs.isParallaxEnabled()) {
                                frameRateController.resetParallaxTracking()
                                renderer?.setParallaxOffset(0f)
                            }
                        }
                    }
                }
            }
        }

        // The receiver that listens exclusively for OS-level Direct Boot unlock
        private val userUnlockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_USER_UNLOCKED) {
                    FileLogger.i(
                        TAG,
                        "Broadcast received: User Unlocked. Initializing player safely and restoring colors."
                    )
                    // Credential storage is available now; deferred logger init becomes possible.
                    FileLogger.init(baseContext)
                    val outcome = refreshResolvedSlot("userUnlocked")
                    ensurePlayingAfterRefresh(outcome)
                    notifyColorsChanged()
                }
            }
        }

        /**
         * System state relevant to slot resolution for shared HOME+LOCK engines
         * and to light/dark mode flips.
         */
        private val systemStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_USER_PRESENT -> {
                        // Device unlocked/unlocked past keyguard: we are on Home (or preview).
                        lastKnownTarget = SlotTarget.HOME
                        FileLogger.i(TAG, "Broadcast received: USER_PRESENT. Re-resolving slot.")
                        val outcome = refreshResolvedSlot("userPresent")
                        ensurePlayingAfterRefresh(outcome)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        // Latch the target sampled now; visibility(true) re-checks keyguard.
                        lastKnownTarget = if (isKeyguardLockedNow()) SlotTarget.LOCK else lastKnownTarget
                        FileLogger.i(TAG, "Broadcast received: SCREEN_OFF. Latched target=$lastKnownTarget")
                    }
                    Intent.ACTION_CONFIGURATION_CHANGED -> {
                        FileLogger.i(TAG, "Broadcast received: CONFIGURATION_CHANGED. Re-resolving slot.")
                        val outcome = refreshResolvedSlot("configurationChangedReceiver")
                        ensurePlayingAfterRefresh(outcome)
                    }
                }
            }
        }

        /**
         * Advances playlist to the next chunk of consecutive videos sharing visual settings.
         */
        private fun skipNextVideo() {
            if (fsm.state !is EngineState.Ready) return

            transitionJob?.cancel()
            transitionJob = serviceScope.launch {
                val nextUriString = playlistManager.getNextUri(loadedVideoUriString, currentPlaybackMode, playbackSlot())

                if (nextUriString == null) {
                    FileLogger.w(TAG, "Transition aborted: Next URI is null.")
                    return@launch
                }

                FileLogger.i(TAG, "Transitioning across boundary to: $nextUriString")

                // Lock out manual/parallax/kinetic render requests and stop active somatic animations
                // BEFORE updating loadedVideoUriString so outgoing frames never latch incoming settings
                renderer?.setIsTransitioning(true)
                kineticPipeline.reset()

                // Now update the state
                updateActiveVideoState(nextUriString)
                resetPlaybackTimeline()

                // Stage the new video's matrix transforms BEFORE ExoPlayer prepares and pushes the first frame
                refreshRenderer()

                // ALWAYS Hot-swap via Chunking! (bindPlaylistToPlayer handles setMediaSources + seek + prepare)
                bindPlaylistToPlayer(keepCurrentPlayback = false)
                wallpaperPlayer.setPlayWhenReadyAsync(true)
            }
        }

        override fun onTouchEvent(event: MotionEvent?) {
            super.onTouchEvent(event)

            // If we actively decided we don't want touches, ignore any ghost touches
            // the Android OS accidentally forwards to us anyway.
            // Most likely needed too for VIVO and CHINESE phones.
            if (!isCurrentlyListeningForTouch || event == null) return

            gestureManager.onTouchEvent(event)
        }

        private fun computeEffectiveLumaScale(): Float {
            val isConfined = isDefaultDisplay()
            val displayLumaModifier = if (isPreview && !isConfined) 0.0f else 1.0f
            val effectiveLumaScale = activeLumaScale * displayLumaModifier

            if (BuildConfig.DEBUG) {
                FileLogger.d(
                    TAG,
                    "DisplayConfinement: isPreview=$isPreview isConfined=$isConfined effectiveLumaScale=$effectiveLumaScale"
                )
            }
            return effectiveLumaScale
        }

        /**
         * Uses the VideoSettings of the current uri to recompute matrix/uniforms on GL Renderer
         * It is done here to be as late and synced to playback as possible.
         */
        private fun refreshRenderer() {
            if (loadedVideoUriString.isBlank()) return

            val activeSettings = getSettingsForUri(loadedVideoUriString)

            val w = activeSettings.width ?: 0
            val h = activeSettings.height ?: 0
            if (w > 0 && h > 0) {
                renderer?.setVideoSize(w, h)
            }

            val effectiveLumaScale = computeEffectiveLumaScale()

            currentScalingMode = activeSettings.scalingMode
            renderer?.publishTransforms(activeSettings, currentKineticDeltas, effectiveLumaScale)

            val targetUriForRate = loadedVideoUriString
            val metadataFps = activeSettings.fps?.toFloat() ?: 0f
            serviceScope.launch {
                frameRateController.onClipChanged(targetUriForRate, metadataFps)
            }

            // Ambient backdrop: only needed when the video quad may not fully occlude
            // the viewport; SOLID_COLOR clears via RenderTransforms clearR/G/B instead.
            if (renderer != null) {
                val isBackdropVisible = RenderGeometryCalculator.isBackdropPotentiallyVisible(
                    settings = activeSettings,
                    viewportWidth = surfaceWidth,
                    viewportHeight = surfaceHeight,
                    isParallaxEnabled = prefs.isParallaxEnabled() || kineticPipeline.isEnabled
                )

                if (activeSettings.backdropMode == BackdropMode.SOLID_COLOR || !isBackdropVisible) {
                    ambientBackdropJob?.cancel()
                    ambientBackdropJob = null
                    lastAmbientVideoUri = ""
                    renderer?.setAmbientBackdrop(null)
                } else if (loadedVideoUriString != lastAmbientVideoUri) {
                    val targetUriString = loadedVideoUriString
                    lastAmbientVideoUri = targetUriString
                    ambientBackdropJob?.cancel()
                    ambientBackdropJob = serviceScope.launch {
                        val bitmap = withContext(Dispatchers.IO) {
                            videoFileManager.getOrGenerateAmbientBackdrop(targetUriString)
                        }
                        renderer?.setAmbientBackdrop(bitmap)
                        renderer?.requestRender()
                    }
                }
            }
        }

        // WallpaperPlayerListener implementations
        override fun onPlayerError(error: PlaybackException) {
            renderer?.setIsTransitioning(false)

            // Check if the file vanished (unlinked from disk, deleted, or path missing).
            // Do NOT silently return here — a missing video file must enter the error fallback
            // instead of stalling ExoPlayer and freezing on the last decoded frame!
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) {
                FileLogger.w(TAG, "Active video unlinked or missing (IO_FILE_NOT_FOUND). Entering ErrorFallback.")
                processEvent(EngineEvent.EnterErrorFallback(error.errorCodeName, isZeroDecoder = false))
                return
            }

            // Handled mostly by WallpaperPlayer, this is just for non-hardware errors or restart triggers
            if (BuildConfig.DEBUG) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(baseContext, "Error: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
                }
            }

            FileLogger.e(TAG, "PLAYER ERROR: ${error.errorCodeName}.")

            // Re-initialize if visible and retry limit not reached (retries handled by wallpaperPlayer but triggering re-init here)
            // If the wallpaperPlayer triggers a generic error, we just notify user.
            // If it triggered an auto-recovering hardware error, we might need to recreate the surface/player.
            // But wallpaperPlayer handles the retry delay internally and calls this. We actually need to initializePlayer here.
            val isDecoderError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED

            if (isDecoderError) {
                if (fsm.state is EngineState.ErrorFallback) {
                    // Decoder failed even in the error fallback! Elevate to zero-decoder!
                    processEvent(EngineEvent.EnterErrorFallback(error.errorCodeName, isZeroDecoder = true))
                } else if (isVisible) {
                    processEvent(EngineEvent.InitializeRequested)
                }
            } else {
                // Non-decoder error (corrupted media, missing file, etc.)
                if (fsm.state is EngineState.ErrorFallback) {
                    // Non-decoder error occurred while already in ErrorFallback; escalate to zero-decoder static texture
                    processEvent(EngineEvent.EnterErrorFallback(error.errorCodeName, isZeroDecoder = true))
                } else {
                    // Enter media error fallback!
                    processEvent(EngineEvent.EnterErrorFallback(error.errorCodeName, isZeroDecoder = false))
                }
            }
        }

        override fun onHardwareFailure(reason: String) {
            handleCriticalError(reason)
        }

        @OptIn(UnstableApi::class)
        override fun onVideoSizeChanged(width: Int, height: Int) {
            // Send video size to Renderer for Matrix Calculation
            renderer?.setVideoSize(width, height)

            // No more refreshed here, just on transition
            // refreshRenderer()

            // Use ExoPlayer's scaling only if fallback surface is used
            if (useFallbackSurface) {
                if (!isScalingModeSet) {
                    FileLogger.i(
                        TAG,
                        "Valid video size detected: ${width}x${height}. Setting scaling mode ONCE for fallback surface."
                    )

                    val videoAspectRatio = width.toFloat() / height.toFloat()
                    val isHorizontalVideo = videoAspectRatio > 1.0

                    val mode = if (isHorizontalVideo) {
                        VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                    } else {
                        VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                    }
                    wallpaperPlayer.setVideoScalingModeAsync(mode)

                    isScalingModeSet = true // SET THE FLAG SO THIS DOESN'T RUN AGAIN
                }
            }
        }

        override fun onVideoFrameRateChanged(mediaId: String, frameRate: Float) {
            serviceScope.launch {
                frameRateController.onTrackFrameRateChanged(mediaId, frameRate)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_ENDED -> {
                    FileLogger.i(TAG, "Playback ended!")

                    if (currentPlaybackMode == PlaybackMode.ONE_SHOT) {
                        hasPlaybackCompleted = true
                        wallpaperPlayer.pauseAsync()
                        serviceScope.launch { syncFrameRate() }
                    } else if (currentPlaybackMode == PlaybackMode.LOOP_ALL || currentPlaybackMode == PlaybackMode.SHUFFLE) {
                        skipNextVideo()
                    }
                }

                Player.STATE_READY -> {
                    if (currentPlaybackMode == PlaybackMode.ONE_SHOT && hasPlaybackCompleted) {
                        wallpaperPlayer.pauseAsync()
                    }
                }
            }
        }

        @OptIn(UnstableApi::class)
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Track chunk advancement internally for optimized batching.
            // Only refresh when the active URI actually changes so single-video LOOP repeats
            // don't trigger redundant Playlist checks and GL matrix rebuilds.
            val nextUriString = mediaItem?.mediaId
            if (nextUriString != null && nextUriString != loadedVideoUriString) {
                updateActiveVideoState(nextUriString)
                // Sync GL renderer matrix and uniforms to the incoming chunk item without forcing a draw
                refreshRenderer()
            }
        }

        override fun onRenderedFirstFrame() {
            FileLogger.i(TAG, "SUCCESS: onRenderedFirstFrame called. Decoder actually pushed a frame to the screen!")
            renderer?.setIsTransitioning(false)
        }

        /**
         * Handles parallax by processing launcher events.
         */
        override fun onOffsetsChanged(
            xOffset: Float, yOffset: Float,
            xOffsetStep: Float, yOffsetStep: Float,
            xPixelOffset: Int, yPixelOffset: Int
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)

            if (!prefs.isParallaxEnabled()) return

            val distanceFromCenter = kotlin.math.abs(xOffset - 0.5f)

            // Multiplier 1.0 at center, 0.0 at edges
            val safeMultiplier = 1.0f - (distanceFromCenter * 2.0f)

            val rOffset = parallaX - 0.5f

            // Fade offset near boundaries
            val safeCenter = 0.5f + (rOffset * safeMultiplier)

            val shiftX = (safeCenter - xOffset) * prefs.getParallaxStrength()
            renderer?.setParallaxOffset(shiftX)
            frameRateController.onParallaxOffset(shiftX)
        }

        /**
         * Emits the terminal ReleaseRequested event for a failed setup coroutine,
         * but only when this coroutine is still the registered setup job (a
         * superseding init must not be torn down by its cancelled predecessor).
         */
        private suspend fun emitTerminalReleaseIfCurrentSetupJob() {
            val currentJob = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            if (playerSetupJob === currentJob) {
                processEvent(EngineEvent.ReleaseRequested)
            }
        }

        private fun createAndAttachRenderer(holder: SurfaceHolder) {
            renderer = GLVideoRenderer(
                context = applicationContext,
                initialPresentationTimeEnabled = frameRateController.isPresentationTimeEnabled
            ) {
                FileLogger.e(TAG, "GLVideoRenderer reported Context/Surface Lost! Forcing Engine Restart.")
                processEvent(EngineEvent.HardwareFailure("GL Context Lost"))
                processEvent(EngineEvent.InitializeRequested)
            }
            renderer?.setIsPreview(this.isPreview)
            renderer?.onSurfaceCreated(holder)
        }

        @OptIn(UnstableApi::class)
        private fun initializePlayer(lumaScale: Float) {
            this.activeLumaScale = lumaScale

            // Direct Boot Check (FBE)
            // If the user hasn't unlocked the phone after a reboot, storage is heavily encrypted.
            // Do not attempt to read preferences or initialize the player.
            val userManager = getSystemService(Context.USER_SERVICE) as UserManager
            if (!userManager.isUserUnlocked) {
                FileLogger.w(TAG, "Phone is locked (Direct Boot). Aborting player initialization.")
                // Terminal FSM event: never strand the engine in Initializing.
                processEvent(EngineEvent.ReleaseRequested)
                return
            }

            // Cancel any in-flight startup or playlist transition jobs to prevent races.
            // The previous player is released sequentially inside the setup job below
            // (serialized via playerReleaseJob), not synchronously here.
            playerSetupJob?.cancel()
            transitionJob?.cancel()

            // Allow the OS to send MotionEvents to this engine
            kineticPipeline.reset()
            kineticPipeline.effectType = prefs.getKineticEffectType()
            kineticPipeline.intensity = prefs.getKineticIntensity()
            updateTouchListeningState()

            // Get a surface
            val holder = surfaceHolder
            if (holder == null) {
                renderer?.setIsTransitioning(false)
                FileLogger.w(TAG, "Cannot initialize player: surface is not ready.")
                processEvent(EngineEvent.ReleaseRequested)
                return
            }

            // Recover the GL renderer if a prior GL init failure detached it (fallback
            // surface latch) while the SurfaceHolder is still valid.
            if (renderer == null && !useFallbackSurface && holder.surface.isValid) {
                FileLogger.i(TAG, "Recreating GLVideoRenderer for valid SurfaceHolder during initialization.")
                createAndAttachRenderer(holder)
            }

            FileLogger.i(TAG, "Initializing ExoPlayer...")

            // Resolve the slot for this engine right now (target x mode -> fallback chain).
            val resolved = computeAndLatchResolution()
            loadedSlot = resolved
            currentPlaybackMode = resolved?.let { prefs.getSlotPlaybackMode(it) } ?: PlaybackMode.LOOP

            hasPlaybackCompleted = false

            val mediaUri = resolved?.let { getMediaUriForSlot(it) }
            loadedVideoUriString = mediaUri?.toString() ?: ""

            if (mediaUri == null) {
                // No slot has any video: clean neutral black frame, no error loop.
                renderer?.setIsTransitioning(false)
                renderer?.setErrorFallback(false)
                renderer?.requestRender()
                FileLogger.i(TAG, "No video resolved for any slot; showing empty black frame.")
                processEvent(EngineEvent.ReleaseRequested)
                return
            }

            val fileName = mediaUri.lastPathSegment ?: ""
            val activeSettings = prefs.getVideoSettings(playbackSlot(), fileName)

            // Lock out parallax/backdrop/kinetic redraws until the incoming decoder pushes frame #1
            renderer?.setIsTransitioning(true)

            playerSetupJob = serviceScope.launch {
                // Serialize against any in-flight release and release the previous player
                // sequentially BEFORE touching the GL surface or allocating a new ExoPlayer.
                playerReleaseJob?.join()
                if (wallpaperPlayer.getPlayerInstance() != null) {
                    playheadTime = wallpaperPlayer.getCurrentPositionSuspend()
                    wallpaperPlayer.releaseAsync().join()
                }
                isScalingModeSet = false

                // Await a valid GL Surface BEFORE creating ExoPlayer or preparing, so
                // MediaCodec never initializes headless on a placeholder surface.
                // HEAD fallback kept: on GL failure, latch the plain SurfaceHolder surface
                // and re-initialize against it instead of a software error frame.
                val finalSurface: android.view.Surface? = if (!useFallbackSurface) {
                    try {
                        kotlinx.coroutines.withTimeoutOrNull(3000L) {
                            renderer?.waitForVideoSurface()
                        } ?: run {
                            FileLogger.w(TAG, "GL Surface timeout (3.0s)! OS blocked it. Triggering fallback.")
                            throw java.util.concurrent.TimeoutException("Surface wait timed out")
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) {
                            ensureActive()
                        }
                        FileLogger.e(TAG, "GL Renderer failed to provide surface, falling back to default surface", e)
                        useFallbackSurface = true
                        releaseRenderer()
                        processEvent(EngineEvent.InitializeRequested) // force Reinit (fallback surface)
                        return@launch
                    }
                } else {
                    surfaceHolder?.surface
                }

                // If this job was cancelled, video switch or anything, STOP.
                if (!isActive) {
                    renderer?.setIsTransitioning(false)
                    emitTerminalReleaseIfCurrentSetupJob()
                    return@launch
                }

                // Check if engine is still initializing and both SurfaceHolder and GL video surface are valid.
                if (fsm.state !is EngineState.Initializing || surfaceHolder?.surface?.isValid != true) {
                    FileLogger.w(TAG, "Engine destroyed or surface invalid before player setup completed. Aborting.")
                    renderer?.setIsTransitioning(false)
                    emitTerminalReleaseIfCurrentSetupJob()
                    return@launch
                }

                if (finalSurface == null || !finalSurface.isValid) {
                    renderer?.setIsTransitioning(false)
                    FileLogger.e(
                        TAG,
                        "Surface became invalid before player setup finished. Aborting player initialization."
                    )
                    emitTerminalReleaseIfCurrentSetupJob()
                    return@launch
                }

                val playlistSettings = prefs.getPlaylistSettings(playbackSlot())
                val bufferConfig = BufferPolicyCalculator.compute(
                    playbackMode = currentPlaybackMode,
                    activeVideo = activeSettings,
                    playlist = playlistSettings
                )

                // Create the player with the final surface already attached; prepare() is
                // deferred to bindPlaylistToPlayer (no prepare-in-init).
                wallpaperPlayer.initializeAsync(finalSurface, currentPlaybackMode, bufferConfig).join()
                if (wallpaperPlayer.getPlayerInstance() == null) {
                    renderer?.setIsTransitioning(false)
                    emitTerminalReleaseIfCurrentSetupJob()
                    return@launch
                }

                if (!isActive || fsm.state !is EngineState.Initializing) {
                    renderer?.setIsTransitioning(false)
                    emitTerminalReleaseIfCurrentSetupJob()
                    return@launch
                }

                // Stage renderer transforms BEFORE preparing playback, then bind sources & prepare once.
                refreshRenderer()
                bindPlaylistToPlayer(keepCurrentPlayback = false)

                // DO NOT call play() here manually.
                // We tell the FSM that initialization is complete.
                processEvent(EngineEvent.InitializationComplete)

                // We then feed the current visibility state to the FSM so it can
                // compute the correct playWhenReady flag based on its rules!
                processEvent(EngineEvent.VisibilityChanged(isVisible))
                syncFrameRate()

                if (isVisible && fsm.state is EngineState.Ready) {
                    wallpaperPlayer.getPlayerInstance()?.let { playerInstance ->
                        playbackWatchdog.start(playerInstance, renderer)
                    }
                }
            }
        }

        /**
         * Releases the ExoPlayer instance.
         *
         * This function safely stops, clears, and releases the `mediaPlayer`. It stores the current
         * playback position (`playheadTime`) so that playback can be resumed from the same spot later.
         * It also resets the `isScalingModeSet` flag to ensure video scaling is recalculated when a
         * new player is initialized. The `mediaPlayer` instance is set to null after release.
         */
        private fun releasePlayer() {
            renderer?.setIsTransitioning(false)
            frameRateController.onPlaybackCleared()
            syncFrameRate()

            // Stop any in-flight startup or playlist-transition jobs
            playerSetupJob?.cancel()
            transitionJob?.cancel()

            // Chain onto any previous release so player teardown is strictly sequential;
            // initializePlayer joins playerReleaseJob before allocating a new player.
            val previousRelease = playerReleaseJob
            playerReleaseJob = serviceScope.launch {
                previousRelease?.join()
                // Fetch the position safely on the background thread before release
                if (wallpaperPlayer.getPlayerInstance() != null) {
                    playheadTime = wallpaperPlayer.getCurrentPositionSuspend()
                    wallpaperPlayer.releaseAsync().join()
                }
            }

            isScalingModeSet = false
        }

        /**
         * Releases the [GLVideoRenderer] and its associated resources.
         * This should be called when the underlying surface is destroyed.
         * It ensures that OpenGL contexts and other graphics-related
         * resources are properly cleaned up to prevent memory leaks.
         *
         */
        private fun releaseRenderer() {
            playerSetupJob?.cancel() // Startup job waiting for GL surface cancelled
            transitionJob?.cancel()
            ambientBackdropJob?.cancel()
            ambientBackdropJob = null
            lastAmbientVideoUri = ""

            if (renderer != null) {
                FileLogger.i(TAG, "Releasing GlRenderer...")
                renderer?.release()
                renderer = null
            }
        }

        // -------------------------------------------------------------------------------------
        // 4-slot resolution: target/mode detection + SlotResolver fallback chain
        // -------------------------------------------------------------------------------------

        private fun isUserUnlockedNow(): Boolean = try {
            (getSystemService(Context.USER_SERVICE) as? UserManager)?.isUserUnlocked ?: true
        } catch (_: Exception) {
            true
        }

        private fun isKeyguardLockedNow(): Boolean = try {
            (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked ?: false
        } catch (_: Exception) {
            false
        }

        /**
         * Which surface this engine serves. Preview engines use the UI-set
         * preview slot. Otherwise the wallpaper flags decide: FLAG_LOCK only
         * is the lock screen, FLAG_SYSTEM only is home, and a shared
         * (FLAG_SYSTEM | FLAG_LOCK) engine resolves dynamically via the
         * keyguard state, latched while invisible.
         */
        private fun detectTarget(): SlotTarget {
            if (isPreview) return prefs.getPreviewSlot().target

            val flags = try {
                getWallpaperFlags().also { wallpaperFlags = it }
            } catch (_: Exception) {
                wallpaperFlags
            }
            val isSystem = flags and WallpaperManager.FLAG_SYSTEM != 0
            val isLock = flags and WallpaperManager.FLAG_LOCK != 0
            return when {
                isLock && !isSystem -> SlotTarget.LOCK
                isSystem && !isLock -> SlotTarget.HOME
                isSystem && isLock -> {
                    if (isVisible || isPreview) {
                        lastKnownTarget = if (isKeyguardLockedNow()) SlotTarget.LOCK else SlotTarget.HOME
                    }
                    lastKnownTarget
                }
                else -> {
                    // Flags not reported yet: fall back to keyguard sampling while visible.
                    if (isVisible) {
                        lastKnownTarget = if (isKeyguardLockedNow()) SlotTarget.LOCK else SlotTarget.HOME
                    }
                    lastKnownTarget
                }
            }
        }

        /** Light/dark mode from the display configuration. */
        private fun detectMode(config: Configuration? = null): UiModeKind {
            val configuration = config
                ?: displayContext?.resources?.configuration
                ?: baseContext.resources.configuration
            return if ((configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) {
                UiModeKind.DARK
            } else {
                UiModeKind.LIGHT
            }
        }

        private fun requestedSlotNow(): WallpaperSlot {
            if (isPreview) return prefs.getPreviewSlot()
            return WallpaperSlot.of(detectTarget(), detectMode())
        }

        /**
         * Recomputes requested/resolved slot (no playback side effects) and
         * latches them. Returns the resolved slot, or null when every slot is empty.
         */
        private fun computeAndLatchResolution(): WallpaperSlot? {
            val requested = requestedSlotNow()
            requestedSlot = requested
            val resolution = prefs.resolveSlot(requested.target, requested.mode)
            resolvedSlot = resolution.resolvedSlot
            resolution.resolvedSlot?.let { currentPlaybackMode = prefs.getSlotPlaybackMode(it) }
            if (BuildConfig.DEBUG) {
                FileLogger.d(TAG, "Slot resolution for $requested -> ${resolution.resolvedSlot} (${resolution.describe()})")
            }
            return resolution.resolvedSlot
        }

        /**
         * Re-evaluates the resolved slot after a target/mode/flags/config change.
         * Different video URI -> reload; same URI but different slot -> colors +
         * renderer refresh only; Initializing -> latch [pendingSlotChange];
         * no slot populated -> clean black frame (no crash, no error loop).
         */
        private fun refreshResolvedSlot(reason: String): RefreshOutcome {
            if (!isUserUnlockedNow()) return RefreshOutcome.NO_CHANGE

            val resolutionCreated = computeAndLatchResolution()
            val resolved = resolutionCreated
            if (resolved == null) {
                pendingSlotChange = false
                loadedSlot = null
                loadedVideoUriString = ""
                if (fsm.state is EngineState.Ready || fsm.state is EngineState.Initializing) {
                    processEvent(EngineEvent.ReleaseRequested)
                }
                renderer?.setErrorFallback(false)
                renderer?.requestRender()
                FileLogger.i(TAG, "refreshResolvedSlot($reason): no slot has a video; empty black frame.")
                notifyColorsChanged()
                return RefreshOutcome.EMPTY_BLACK
            }

            if (fsm.state is EngineState.Initializing) {
                pendingSlotChange = true
                FileLogger.i(TAG, "refreshResolvedSlot($reason): initializing, latching pending slot change (resolved=$resolved).")
                return RefreshOutcome.PENDING_INIT
            }

            val newUriString = getMediaUriForSlot(resolved)?.toString() ?: ""
            return if (newUriString.isNotBlank() && newUriString != loadedVideoUriString) {
                if (!isVisible && !isPreview) {
                    // Hidden live engine: defer decoder (re)allocation until visible;
                    // onVisibilityChanged(true) re-runs this and the URI still differs.
                    FileLogger.i(TAG, "refreshResolvedSlot($reason): resolved URI changed while hidden=$resolved; deferring init until visible.")
                    RefreshOutcome.PENDING_INIT
                } else {
                    loadedSlot = resolved
                    if (prefs.getStartTime() == StartTime.RESTART) {
                        resetPlaybackTimeline()
                    }
                    FileLogger.i(TAG, "refreshResolvedSlot($reason): resolved URI changed, reloading (slot=$resolved).")
                    processEvent(EngineEvent.InitializeRequested)
                    RefreshOutcome.RELOAD_REQUESTED
                }
            } else {
                val slotChanged = loadedSlot != resolved
                loadedSlot = resolved
                if (slotChanged) {
                    FileLogger.i(TAG, "refreshResolvedSlot($reason): same video, slot changed to $resolved; refreshing colors/transforms.")
                    notifyColorsChanged()
                    refreshRenderer()
                }
                if (slotChanged) RefreshOutcome.REFRESHED_ONLY else RefreshOutcome.NO_CHANGE
            }
        }

        fun handleConfigurationChanged(newConfig: Configuration) {
            FileLogger.i(TAG, "Configuration changed (mode=${detectMode(newConfig)}); re-resolving slot.")
            val outcome = refreshResolvedSlot("configurationChanged")
            ensurePlayingAfterRefresh(outcome)
        }

        override fun onWallpaperFlagsChanged(which: Int) {
            super.onWallpaperFlagsChanged(which)
            wallpaperFlags = try {
                getWallpaperFlags()
            } catch (_: Exception) {
                wallpaperFlags
            }
            FileLogger.i(TAG, "onWallpaperFlagsChanged: which=$which flags=$wallpaperFlags isPreview=$isPreview")
            val outcome = refreshResolvedSlot("wallpaperFlagsChanged")
            ensurePlayingAfterRefresh(outcome)
        }

        private fun getMediaUriForSlot(slot: WallpaperSlot): Uri? {
            prefs.getActiveVideoUri(slot)?.let { return it.toUri() }
            val firstEntry = prefs.getPlaylistSettings(slot).firstOrNull() ?: return null
            val videosDir = baseContext.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES)
                ?.let { java.io.File(it, "videos") }
            val file = if (videosDir != null) java.io.File(videosDir, firstEntry.fileName) else java.io.File(firstEntry.fileName)
            return Uri.fromFile(file)
        }

        private fun getMediaUri(): Uri? {
            val slot = resolvedSlot ?: computeAndLatchResolution() ?: return null
            return getMediaUriForSlot(slot)
        }

        /**
         * Called when the video file is "illegal" for the hardware (too large/unsupported).
         * This prevents a boot loop of the service crashing and restarting.
         */
        private fun handleCriticalError(reason: String) {
            FileLogger.e(TAG, "CRITICAL ERROR: $reason. Entering zero-decoder error fallback.")

            if (BuildConfig.DEBUG) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(baseContext, "Wallpaper Disabled: $reason", Toast.LENGTH_LONG).show()
                }
            }

            // Clear this slot's active video so it doesn't reload on restart
            prefs.saveActiveVideoUri(playbackSlot(), null)

            // Transition FSM to the zero-decoder error fallback
            processEvent(EngineEvent.EnterErrorFallback(reason, isZeroDecoder = true))
        }


        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            FileLogger.i(TAG, "onSurfaceCreated")
            this.surfaceHolder = holder

            if (renderer != null) {
                FileLogger.w(
                    TAG,
                    "INFO: Non-standard lifecycle detected! onSurfaceCreated called without onSurfaceDestroyed. Renderer already exists."
                )
                renderer?.setIsPreview(this.isPreview)
                frameRateController.onSurfaceRecreated()
                return
            }

            if (!useFallbackSurface) {
                createAndAttachRenderer(holder)
            } else {
                FileLogger.i(TAG, "Using fallback surface, skipping GL Renderer creation")
            }
            frameRateController.onSurfaceRecreated()

            notifyColorsChanged()

            processEvent(EngineEvent.InitializeRequested)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            FileLogger.i(TAG, "onSurfaceChanged: New dimensions ${width}x${height}")

            surfaceWidth = width
            surfaceHeight = height
            prefs.saveRawScreenDimensions(width, height)

            this.surfaceHolder = holder

            if (!useFallbackSurface) {
                renderer?.onSurfaceChanged(width, height)
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            FileLogger.i(TAG, "onSurfaceDestroyed")
            frameRateController.onSurfaceDestroyed()
            playbackWatchdog.stop()
            processEvent(EngineEvent.ReleaseRequested)
            // Full reset for the next surface: the GL fallback latch and any
            // pending slot change must not leak into the next surface lifecycle.
            useFallbackSurface = false
            isScalingModeSet = false
            pendingSlotChange = false

            // Synchronously detach surface from ExoPlayer before destroying GL renderer/context
            try {
                runBlocking {
                    withTimeoutOrNull(250) {
                        wallpaperPlayer.clearVideoSurfaceSuspend()
                    }
                }
            } catch (e: Exception) {
                FileLogger.w(TAG, "Timeout or error clearing video surface on surface destroyed", e)
            }

            releaseRenderer()
            this.surfaceHolder = null
        }

        override fun onDestroy() {
            super.onDestroy()
            FileLogger.i(TAG, "Engine onDestroy")
            frameRateController.onSurfaceDestroyed()
            kineticPipeline.reset()
            playbackWatchdog.stop() // Kill the playback watchdog
            processEvent(EngineEvent.ReleaseRequested)

            try {
                runBlocking {
                    val destroyed = withTimeoutOrNull(500) {
                        wallpaperPlayer.destroySuspend()
                        true
                    }
                    if (destroyed == null) {
                        FileLogger.w(
                            TAG,
                            "Timed out destroying WallpaperPlayer on engine destroy; shutting down thread."
                        )
                        wallpaperPlayer.shutdownThread()
                    }
                }
            } catch (e: Exception) {
                FileLogger.w(TAG, "Error destroying WallpaperPlayer on engine destroy", e)
                wallpaperPlayer.shutdownThread()
            }

            releaseRenderer()
            gestureManager.destroy()
            try {
                unregisterReceiver(userUnlockReceiver)
            } catch (_: IllegalArgumentException) {
                FileLogger.w(TAG, "Receiver was not registered, skipping unregister.")
            }
            try {
                unregisterReceiver(systemStateReceiver)
            } catch (_: IllegalArgumentException) {
                FileLogger.w(TAG, "System receiver was not registered, skipping unregister.")
            }
            if (activeEngine === this@MyWallpaperEngine) {
                activeEngine = null
            }
            serviceScope.cancel()
        }


        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)

            FileLogger.i(
                TAG,
                "onVisibilityChanged: visible = $visible isPreview = $isPreview, playbackMode = $currentPlaybackMode"
            )

            if (visible) {
                renderer?.setIsPreview(this.isPreview)
                // Re-check target (home/lock via keyguard) and mode (light/dark)
                // every time this engine becomes visible.
                val refreshOutcome = refreshResolvedSlot("visibilityChanged")
                notifyColorsChanged()
                if (refreshOutcome == RefreshOutcome.RELOAD_REQUESTED) {
                    // initializePlayer feeds VisibilityChanged(true) on completion.
                    return
                }
                val currentUriOnDisk = getMediaUri()?.toString() ?: ""
                val isSurfaceDead = surfaceHolder?.surface?.isValid != true
                var wasJustInitialized = false

                // Check if player is initialized AND if the internal thread survived the sleep
                val isThreadDead = fsm.state is EngineState.Ready && !wallpaperPlayer.isPlaybackThreadAlive

                // Auto-recover from transient ErrorFallback when the wallpaper becomes
                // visible again and a valid media URI exists on disk.
                if (fsm.state is EngineState.ErrorFallback && currentUriOnDisk.isNotBlank() && !isSurfaceDead) {
                    FileLogger.i(TAG, "WakeUp Check: Attempting recovery from ErrorFallback on visibility.")
                    processEvent(EngineEvent.InitializeRequested)
                    wasJustInitialized = true
                }

                // We only force a restart if we are in Ready state and something is corrupted.
                val forceRestart =
                    !wasJustInitialized && fsm.state is EngineState.Ready && (currentUriOnDisk != loadedVideoUriString || isSurfaceDead || isThreadDead)

                if (forceRestart) {
                    if (isThreadDead) {
                        FileLogger.e(TAG, "WakeUp Check: ExoPlayer internal thread was killed by OS. Forcing restart.")
                    } else if (currentUriOnDisk != loadedVideoUriString) {
                        FileLogger.i(TAG, "WakeUp Check: URI changed while sleeping! Reloading.")
                    } else if (isSurfaceDead) {
                        FileLogger.w(TAG, "WakeUp Check: Surface died silently. Forcing restart.")
                    }

                    // If the user wants a restart, reset playhead BEFORE init
                    if (prefs.getStartTime() == StartTime.RESTART) {
                        resetPlaybackTimeline()
                    }

                    processEvent(EngineEvent.VisibilityChanged(isVisible = true, forceRestart = true))
                    wasJustInitialized = true
                }

                // Handle Timeline
                // We only apply timeline manipulations if the player wasn't just freshly initialized and engine is in Ready state.
                if (!wasJustInitialized && fsm.state is EngineState.Ready) {
                    val startTimePref = prefs.getStartTime()
                    when (startTimePref) {
                        StartTime.RESUME -> {
                            if (currentPlaybackMode == PlaybackMode.ONE_SHOT && hasPlaybackCompleted && !isPreview()) {
                                resetPlaybackTimeline(seekPlayerToStart = true)
                            }
                        }

                        StartTime.RESTART -> {
                            resetPlaybackTimeline(seekPlayerToStart = true)
                        }
                    }

                    // Always refresh the renderer settings before resuming playback in case
                    // the user edited them in the UI while the wallpaper was hidden.
                    refreshRenderer()
                }

                try {
                    // Tell FSM we are visible
                    if (!wasJustInitialized) {
                        processEvent(EngineEvent.VisibilityChanged(isVisible = true, forceRestart = false))
                    }

                    if (fsm.state is EngineState.Ready) {
                        wallpaperPlayer.getPlayerInstance()?.let { playerInstance ->
                            playbackWatchdog.start(playerInstance, renderer) // Monitor for playback running
                        }
                    }
                    syncFrameRate()
                } catch (e: IllegalStateException) {
                    FileLogger.e(
                        TAG,
                        "WakeUp Crash Prevented: ExoPlayer thread died silently during sleep. Forcing re-init."
                    )
                    processEvent(EngineEvent.InitializeRequested)
                }

            } else {
                playbackWatchdog.stop()
                gestureManager.destroy()
                kineticPipeline.reset()
                frameRateController.clearParallaxBoost()
                if (isPreview) {
                    FileLogger.i(TAG, "Preview hidden. Releasing player to save decoders.")
                    processEvent(EngineEvent.ReleaseRequested)
                } else { // It's the live wallpaper
                    // EXPLICIT CANCELLATION HOOK: Abort any pending async initialization!
                    if (playerSetupJob?.isActive == true) {
                        FileLogger.w(TAG, "Screen turned off while player was initializing. Aborting and releasing.")
                        processEvent(EngineEvent.ReleaseRequested)
                    } else {
                        processEvent(EngineEvent.VisibilityChanged(isVisible = false))
                        if (fsm.state is EngineState.Ready) {
                            serviceScope.launch {
                                playheadTime = wallpaperPlayer.getCurrentPositionSuspend()
                            }
                        }
                    }
                }
                syncFrameRate()
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            FileLogger.i(TAG, "Engine onCreate")
            if (isUserUnlockedNow()) {
                FileLogger.init(baseContext)
            }
            wallpaperFlags = try {
                getWallpaperFlags()
            } catch (_: Exception) {
                0
            }

            // Start listening for in-process UI configuration events
            observeWallpaperEvents()

            // OS-level Direct Boot broadcast
            val intentFilter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
            ContextCompat.registerReceiver(
                this@UndeadWallpaperService,
                userUnlockReceiver,
                intentFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )

            // Home/lock transitions (shared engine) + light/dark flips
            val systemFilter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            }
            ContextCompat.registerReceiver(
                this@UndeadWallpaperService,
                systemStateReceiver,
                systemFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }


        private fun getCachedColorsForActiveVideo(): WallpaperColors? {
            val slot = resolvedSlot ?: computeAndLatchResolution() ?: return null
            // Slot-scoped graded palette: anchor-with-accent-or-primary wins, else active
            // (accent-only anchors must not lose system colors). Canvas hints always come
            // from the graded video canvas, never the custom accent.
            val settings = prefs.resolveColorSourceSettings(slot) ?: return null
            val resolved = ColorMathHelper.resolveWallpaperPalette(
                settings = settings,
                darkTextHintBit = WallpaperColors.HINT_SUPPORTS_DARK_TEXT
            ) ?: return null

            val primaryColor = Color.valueOf(resolved.primaryArgb)
            val secondaryColor = resolved.secondaryArgb?.let { Color.valueOf(it) }
            val tertiaryColor = resolved.tertiaryArgb?.let { Color.valueOf(it) }

            if (resolved.isCustomAccent) {
                FileLogger.i(
                    javaClass.simpleName,
                    "Custom accent color (source=${settings.fileName}): ${ColorMathHelper.formatHex(resolved.primaryArgb)}, canvasHints=${resolved.colorHints}"
                )
            } else {
                FileLogger.i(
                    javaClass.simpleName,
                    "Cached colors (source=${settings.fileName}, graded=${resolved.isGraded}): $primaryColor, $secondaryColor, $tertiaryColor"
                )
            }

            return WallpaperColors(primaryColor, secondaryColor, tertiaryColor, resolved.colorHints)
        }

        override fun onComputeColors(): WallpaperColors? {
            // The system may ask for colors after a light/dark flip without any
            // visibility/config callback reaching this engine first. Re-check
            // resolution (side-effect free here); a real change is applied via
            // refreshResolvedSlot on the service scope to avoid re-entrant
            // notifyColorsChanged loops.
            val resolvedNow = computeAndLatchResolution()
            if (resolvedNow != loadedSlot && fsm.state !is EngineState.Initializing) {
                serviceScope.launch { refreshResolvedSlot("onComputeColors") }
            }
            val mode = prefs.getStatusBarColor()
            val cachedColors = getCachedColorsForActiveVideo() // Retrieve from model for the resolved slot

            // AUTO MODE: Best case scenario.
            // Give the OS the real video colors and let it figure out the contrast.
            if (mode == StatusBarColor.AUTO) {
                return cachedColors ?: super.onComputeColors()
            }

            val isLightText = (mode == StatusBarColor.LIGHT)

            // Keep the real video colors for Material You, but forcibly inject
            // or remove the Dark Text hint based on the user's setting.
            if (cachedColors != null) {
                var hints = cachedColors.colorHints
                hints = if (!isLightText) {
                    hints or WallpaperColors.HINT_SUPPORTS_DARK_TEXT // Force Black Icons
                } else {
                    hints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT.inv() // Force White Icons
                }

                return WallpaperColors(
                    cachedColors.primaryColor,
                    cachedColors.secondaryColor,
                    cachedColors.tertiaryColor,
                    hints
                )
            }

            return super.onComputeColors()
        }

        private fun isDefaultDisplay(): Boolean {
            val displayId = displayContext?.display?.displayId ?: Display.DEFAULT_DISPLAY
            if (BuildConfig.DEBUG && displayId != Display.DEFAULT_DISPLAY) {
                FileLogger.d(TAG, "isDefaultDisplay: detected displayId=$displayId (non-default)")
            }
            return displayId == Display.DEFAULT_DISPLAY
        }

        @Deprecated("Deprecated in Java") // This is needed for older Android versions
        override fun onCommand(
            action: String?,
            x: Int,
            y: Int,
            z: Int,
            extras: Bundle?,
            resultRequested: Boolean
        ): Bundle? {
            super.onCommand(action, x, y, z, extras, resultRequested)

            if (action == "android.wallpaper.reapply") {

                FileLogger.i(TAG, "Command received -> Re-initializing player.")
                // Full reset for major changes
                processEvent(EngineEvent.InitializeRequested)

            }

            return null
        }
    }
}