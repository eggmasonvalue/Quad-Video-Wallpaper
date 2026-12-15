package org.maocide.undeadwallpaper.service

/**
 * Strict single-source-of-truth lifecycle management for the Live Wallpaper engine.
 * Eliminates race conditions between boolean flags (e.g. isPlayerInitialized, isPlayerReleasing)
 * by defining explicit states and acceptable transitions.
 */
sealed class EngineState {
    /** The player does not exist or has been fully released. */
    object Uninitialized : EngineState()

    /** ExoPlayer is currently being built or preparing. Prevents redundant initializations. */
    object Initializing : EngineState()

    /** Player is prepared and attached to a surface. */
    object Ready : EngineState()

    /**
     * Irrecoverable media corruption or hardware decoder starvation.
     * The engine shows a neutral static error frame instead of a video.
     * @param cause Diagnostic reason for entering the error fallback.
     * @param isZeroDecoder True if hardware decoders are starved, forcing static rendering without MediaCodec.
     */
    data class ErrorFallback(val cause: String, val isZeroDecoder: Boolean = false) : EngineState()

    /** The player is currently being destroyed. Ignore all startup requests. */
    object Releasing : EngineState()
}

sealed class EngineEvent {
    /** Request to build and prepare the player (e.g. onSurfaceCreated). */
    object InitializeRequested : EngineEvent()

    /** Signals the async initialization coroutine has finished preparing the player. */
    object InitializationComplete : EngineEvent()

    /**
     * Screen turned on or off.
     * @param isVisible True if the screen is on and wallpaper is visible.
     * @param forceRestart True if the wakeup check detected a dead thread/surface and requires a hard reset.
     */
    data class VisibilityChanged(val isVisible: Boolean, val forceRestart: Boolean = false) : EngineEvent()

    /** Request to destroy the player (e.g. onSurfaceDestroyed or fatal error). */
    object ReleaseRequested : EngineEvent()

    /** Irrecoverable hardware decoder failure. */
    data class HardwareFailure(val reason: String) : EngineEvent()

    /** Irrecoverable media failure or decoder starvation triggering the static error fallback. */
    data class EnterErrorFallback(val cause: String, val isZeroDecoder: Boolean = false) : EngineEvent()
}

/**
 * Side-effects that the Service must execute in response to a state transition.
 */
sealed class EngineEffect {
    data class StartInitialization(val lumaScale: Float = 1.0f) : EngineEffect()
    data class ApplyPlayWhenReady(val play: Boolean) : EngineEffect()
    data class StartErrorFallback(val cause: String, val isZeroDecoder: Boolean) : EngineEffect()
    object StartRelease : EngineEffect()
    object None : EngineEffect()
}

/**
 * Pure state machine. Given a state and an event, computes the next state and the required side-effect.
 * No Android dependencies: display-confinement luma for non-default-display
 * previews is applied by the renderer/service layer, never by package checks.
 */
class EngineFSM {
    var state: EngineState = EngineState.Uninitialized
        private set

    @Synchronized
    fun transition(event: EngineEvent): EngineEffect {
        val (nextState, effect) = reduce(state, event)
        this.state = nextState
        return effect
    }

    private fun reduce(currentState: EngineState, event: EngineEvent): Pair<EngineState, EngineEffect> {
        return when (currentState) {
            is EngineState.Uninitialized -> {
                when (event) {
                    is EngineEvent.InitializeRequested -> Pair(
                        EngineState.Initializing,
                        EngineEffect.StartInitialization(lumaScale = 1.0f)
                    )

                    is EngineEvent.VisibilityChanged -> {
                        if (event.isVisible) {
                            Pair(EngineState.Initializing, EngineEffect.StartInitialization(lumaScale = 1.0f))
                        } else {
                            Pair(currentState, EngineEffect.None)
                        }
                    }

                    is EngineEvent.EnterErrorFallback -> Pair(
                        EngineState.ErrorFallback(event.cause, event.isZeroDecoder),
                        EngineEffect.StartErrorFallback(event.cause, event.isZeroDecoder)
                    )

                    else -> Pair(currentState, EngineEffect.None)
                }
            }

            is EngineState.Initializing -> {
                when (event) {
                    is EngineEvent.InitializationComplete -> Pair(
                        EngineState.Ready,
                        EngineEffect.None
                    )

                    is EngineEvent.ReleaseRequested -> Pair(EngineState.Releasing, EngineEffect.StartRelease)
                    is EngineEvent.HardwareFailure -> Pair(EngineState.Releasing, EngineEffect.StartRelease)

                    is EngineEvent.EnterErrorFallback -> Pair(
                        EngineState.ErrorFallback(event.cause, event.isZeroDecoder),
                        EngineEffect.StartErrorFallback(event.cause, event.isZeroDecoder)
                    )

                    // A new init request while initializing (e.g. slot change, GL fallback)
                    // restarts the initialization process.
                    is EngineEvent.InitializeRequested -> Pair(
                        EngineState.Initializing,
                        EngineEffect.StartInitialization(lumaScale = 1.0f)
                    )

                    // Visibility changes while initializing are fed back by the Service
                    // once InitializationComplete fires.
                    else -> Pair(currentState, EngineEffect.None)
                }
            }

            is EngineState.Ready -> {
                when (event) {
                    is EngineEvent.VisibilityChanged -> {
                        if (event.forceRestart) {
                            Pair(EngineState.Initializing, EngineEffect.StartInitialization(lumaScale = 1.0f))
                        } else {
                            Pair(currentState, EngineEffect.ApplyPlayWhenReady(event.isVisible))
                        }
                    }

                    is EngineEvent.ReleaseRequested -> Pair(EngineState.Releasing, EngineEffect.StartRelease)
                    is EngineEvent.InitializeRequested -> Pair(
                        EngineState.Initializing,
                        EngineEffect.StartInitialization(lumaScale = 1.0f)
                    ) // Force re-init from UI
                    is EngineEvent.HardwareFailure -> Pair(EngineState.Releasing, EngineEffect.StartRelease)

                    is EngineEvent.EnterErrorFallback -> Pair(
                        EngineState.ErrorFallback(event.cause, event.isZeroDecoder),
                        EngineEffect.StartErrorFallback(event.cause, event.isZeroDecoder)
                    )

                    else -> Pair(currentState, EngineEffect.None)
                }
            }

            is EngineState.ErrorFallback -> {
                when (event) {
                    is EngineEvent.VisibilityChanged -> {
                        if (currentState.isZeroDecoder) {
                            Pair(currentState, EngineEffect.None)
                        } else {
                            Pair(currentState, EngineEffect.ApplyPlayWhenReady(event.isVisible))
                        }
                    }

                    is EngineEvent.InitializeRequested -> {
                        // Exit ramp: user selected a new video (or another slot resolved).
                        Pair(
                            EngineState.Initializing,
                            EngineEffect.StartInitialization(lumaScale = 1.0f)
                        )
                    }

                    is EngineEvent.ReleaseRequested -> Pair(EngineState.Releasing, EngineEffect.StartRelease)

                    is EngineEvent.EnterErrorFallback -> {
                        val upgradedZeroDecoder = currentState.isZeroDecoder || event.isZeroDecoder
                        Pair(
                            EngineState.ErrorFallback(event.cause, upgradedZeroDecoder),
                            if (upgradedZeroDecoder != currentState.isZeroDecoder) {
                                EngineEffect.StartErrorFallback(event.cause, true)
                            } else {
                                EngineEffect.None
                            }
                        )
                    }

                    else -> Pair(currentState, EngineEffect.None)
                }
            }

            is EngineState.Releasing -> {
                when (event) {
                    is EngineEvent.InitializeRequested -> Pair(
                        EngineState.Initializing,
                        EngineEffect.StartInitialization(lumaScale = 1.0f)
                    )

                    is EngineEvent.VisibilityChanged -> {
                        if (event.isVisible) {
                            Pair(EngineState.Initializing, EngineEffect.StartInitialization(lumaScale = 1.0f))
                        } else {
                            Pair(currentState, EngineEffect.None)
                        }
                    }

                    else -> Pair(currentState, EngineEffect.None)
                }
            }
        }
    }
}
