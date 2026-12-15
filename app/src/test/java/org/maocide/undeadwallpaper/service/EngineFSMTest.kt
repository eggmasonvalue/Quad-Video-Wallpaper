package org.maocide.undeadwallpaper.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EngineFSMTest {

    private lateinit var fsm: EngineFSM

    @Before
    fun setUp() {
        fsm = EngineFSM()
    }

    @Test
    fun initialState_isUninitialized() {
        assertEquals(EngineState.Uninitialized, fsm.state)
    }

    @Test
    fun initializeRequested_fromUninitialized_transitionsToInitializing() {
        val effect = fsm.transition(EngineEvent.InitializeRequested)
        assertEquals(EngineState.Initializing, fsm.state)
        assertTrue(effect is EngineEffect.StartInitialization)
        assertEquals(1.0f, (effect as EngineEffect.StartInitialization).lumaScale, 0.001f)
    }

    @Test
    fun initializationComplete_fromInitializing_transitionsToReady() {
        fsm.transition(EngineEvent.InitializeRequested)
        val effect = fsm.transition(EngineEvent.InitializationComplete)
        assertEquals(EngineState.Ready, fsm.state)
        assertEquals(EngineEffect.None, effect)
    }

    @Test
    fun enterErrorFallback_fromInitializing_transitionsToErrorFallback() {
        fsm.transition(EngineEvent.InitializeRequested)

        val effect = fsm.transition(EngineEvent.EnterErrorFallback("Corrupted MP4 container", isZeroDecoder = false))
        assertEquals(EngineState.ErrorFallback("Corrupted MP4 container", isZeroDecoder = false), fsm.state)
        assertTrue(effect is EngineEffect.StartErrorFallback)
        val errorFallbackEffect = effect as EngineEffect.StartErrorFallback
        assertEquals("Corrupted MP4 container", errorFallbackEffect.cause)
        assertEquals(false, errorFallbackEffect.isZeroDecoder)
    }

    @Test
    fun enterErrorFallback_fromReady_transitionsToErrorFallbackZeroDecoder() {
        fsm.transition(EngineEvent.InitializeRequested)
        fsm.transition(EngineEvent.InitializationComplete)

        val effect = fsm.transition(EngineEvent.EnterErrorFallback("Hardware VPU Starvation", isZeroDecoder = true))
        assertEquals(EngineState.ErrorFallback("Hardware VPU Starvation", isZeroDecoder = true), fsm.state)
        assertTrue(effect is EngineEffect.StartErrorFallback)
        val errorFallbackEffect = effect as EngineEffect.StartErrorFallback
        assertEquals("Hardware VPU Starvation", errorFallbackEffect.cause)
        assertEquals(true, errorFallbackEffect.isZeroDecoder)
    }

    @Test
    fun errorFallback_typeA_throttlesOnVisibilityChanged() {
        fsm.transition(EngineEvent.EnterErrorFallback("Missing URI", isZeroDecoder = false))

        // Screen turned off in pocket: pause quarantine video
        val effectOff = fsm.transition(EngineEvent.VisibilityChanged(isVisible = false))
        assertEquals(EngineState.ErrorFallback("Missing URI", isZeroDecoder = false), fsm.state)
        assertEquals(EngineEffect.ApplyPlayWhenReady(false), effectOff)

        // Screen turned on: resume quarantine video
        val effectOn = fsm.transition(EngineEvent.VisibilityChanged(isVisible = true))
        assertEquals(EngineState.ErrorFallback("Missing URI", isZeroDecoder = false), fsm.state)
        assertEquals(EngineEffect.ApplyPlayWhenReady(true), effectOn)
    }

    @Test
    fun errorFallback_typeB_zeroDecoder_ignoresVisibilityThrottle() {
        fsm.transition(EngineEvent.EnterErrorFallback("Decoder OOM", isZeroDecoder = true))

        // Screen turned off: zero-decoder static texture requires no ExoPlayer playWhenReady calls
        val effectOff = fsm.transition(EngineEvent.VisibilityChanged(isVisible = false))
        assertEquals(EngineState.ErrorFallback("Decoder OOM", isZeroDecoder = true), fsm.state)
        assertEquals(EngineEffect.None, effectOff)

        val effectOn = fsm.transition(EngineEvent.VisibilityChanged(isVisible = true))
        assertEquals(EngineState.ErrorFallback("Decoder OOM", isZeroDecoder = true), fsm.state)
        assertEquals(EngineEffect.None, effectOn)
    }

    @Test
    fun errorFallback_upgradesToZeroDecoderIfNewlyRequested() {
        fsm.transition(EngineEvent.EnterErrorFallback("Initial container error", isZeroDecoder = false))
        assertEquals(EngineState.ErrorFallback("Initial container error", isZeroDecoder = false), fsm.state)

        // Subsequent hardware error elevates to zero-decoder
        val effect = fsm.transition(EngineEvent.EnterErrorFallback("Secondary codec exhaustion", isZeroDecoder = true))
        assertEquals(EngineState.ErrorFallback("Secondary codec exhaustion", isZeroDecoder = true), fsm.state)
        assertEquals(EngineEffect.StartErrorFallback("Secondary codec exhaustion", isZeroDecoder = true), effect)

        // Redundant zero-decoder does not re-emit StartErrorFallback
        val redundantEffect = fsm.transition(EngineEvent.EnterErrorFallback("Another error", isZeroDecoder = true))
        assertEquals(EngineState.ErrorFallback("Another error", isZeroDecoder = true), fsm.state)
        assertEquals(EngineEffect.None, redundantEffect)
    }

    @Test
    fun errorFallback_exitRampExitRamp_onInitializeRequested() {
        fsm.transition(EngineEvent.EnterErrorFallback("Dead media", isZeroDecoder = false))

        // User picked a new valid video in the Settings UI
        val effect = fsm.transition(EngineEvent.InitializeRequested)
        assertEquals(EngineState.Initializing, fsm.state)
        assertTrue(effect is EngineEffect.StartInitialization)

        // Resurrected to Ready
        fsm.transition(EngineEvent.InitializationComplete)
        assertEquals(EngineState.Ready, fsm.state)
    }

    @Test
    fun errorFallback_releaseRequested_transitionsToReleasing() {
        fsm.transition(EngineEvent.EnterErrorFallback("Dead media", isZeroDecoder = false))

        val effect = fsm.transition(EngineEvent.ReleaseRequested)
        assertEquals(EngineState.Releasing, fsm.state)
        assertEquals(EngineEffect.StartRelease, effect)
    }
}
