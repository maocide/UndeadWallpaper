// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.service

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy

class EngineFSMTest {

    private class FakeContext(private val pkg: String = "org.maocide.undeadwallpaper") : android.content.ContextWrapper(null) {
        override fun getPackageName(): String = pkg
    }

    private lateinit var fsm: EngineFSM

    @Before
    fun setUp() {
        fsm = EngineFSM(FakeContext())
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
    fun enterThanatosis_fromInitializing_transitionsToThanatosis() {
        fsm.transition(EngineEvent.InitializeRequested)

        val effect = fsm.transition(EngineEvent.EnterThanatosis("Corrupted MP4 container", isZeroDecoder = false))
        assertEquals(EngineState.Thanatosis("Corrupted MP4 container", isZeroDecoder = false, isReleased = false), fsm.state)
        assertTrue(effect is EngineEffect.StartThanatosis)
        val thanatosisEffect = effect as EngineEffect.StartThanatosis
        assertEquals("Corrupted MP4 container", thanatosisEffect.cause)
        assertEquals(false, thanatosisEffect.isZeroDecoder)
    }

    @Test
    fun enterThanatosis_fromReady_transitionsToThanatosisZeroDecoder() {
        fsm.transition(EngineEvent.InitializeRequested)
        fsm.transition(EngineEvent.InitializationComplete)

        val effect = fsm.transition(EngineEvent.EnterThanatosis("Hardware VPU Starvation", isZeroDecoder = true))
        assertEquals(EngineState.Thanatosis("Hardware VPU Starvation", isZeroDecoder = true, isReleased = false), fsm.state)
        assertTrue(effect is EngineEffect.StartThanatosis)
        val thanatosisEffect = effect as EngineEffect.StartThanatosis
        assertEquals("Hardware VPU Starvation", thanatosisEffect.cause)
        assertEquals(true, thanatosisEffect.isZeroDecoder)
    }

    @Test
    fun thanatosis_typeA_throttlesOnVisibilityChanged() {
        fsm.transition(EngineEvent.EnterThanatosis("Missing URI", isZeroDecoder = false))

        // Screen turned off in pocket: pause quarantine video
        val effectOff = fsm.transition(EngineEvent.VisibilityChanged(isVisible = false))
        assertEquals(EngineState.Thanatosis("Missing URI", isZeroDecoder = false, isReleased = false), fsm.state)
        assertEquals(EngineEffect.ApplyPlayWhenReady(false), effectOff)

        // Screen turned on: resume quarantine video
        val effectOn = fsm.transition(EngineEvent.VisibilityChanged(isVisible = true))
        assertEquals(EngineState.Thanatosis("Missing URI", isZeroDecoder = false, isReleased = false), fsm.state)
        assertEquals(EngineEffect.ApplyPlayWhenReady(true), effectOn)
    }

    @Test
    fun thanatosis_typeB_zeroDecoder_ignoresVisibilityThrottle() {
        fsm.transition(EngineEvent.EnterThanatosis("Decoder OOM", isZeroDecoder = true))

        // Screen turned off: zero-decoder static texture requires no ExoPlayer playWhenReady calls
        val effectOff = fsm.transition(EngineEvent.VisibilityChanged(isVisible = false))
        assertEquals(EngineState.Thanatosis("Decoder OOM", isZeroDecoder = true, isReleased = false), fsm.state)
        assertEquals(EngineEffect.None, effectOff)

        val effectOn = fsm.transition(EngineEvent.VisibilityChanged(isVisible = true))
        assertEquals(EngineState.Thanatosis("Decoder OOM", isZeroDecoder = true, isReleased = false), fsm.state)
        assertEquals(EngineEffect.None, effectOn)
    }

    @Test
    fun thanatosis_upgradesToZeroDecoderIfNewlyRequested() {
        fsm.transition(EngineEvent.EnterThanatosis("Initial container error", isZeroDecoder = false))
        assertEquals(EngineState.Thanatosis("Initial container error", isZeroDecoder = false, isReleased = false), fsm.state)

        // Subsequent hardware error elevates to zero-decoder
        val effect = fsm.transition(EngineEvent.EnterThanatosis("Secondary codec exhaustion", isZeroDecoder = true))
        assertEquals(EngineState.Thanatosis("Secondary codec exhaustion", isZeroDecoder = true, isReleased = false), fsm.state)
        assertEquals(EngineEffect.StartThanatosis("Secondary codec exhaustion", isZeroDecoder = true), effect)

        // Redundant zero-decoder does not re-emit StartThanatosis
        val redundantEffect = fsm.transition(EngineEvent.EnterThanatosis("Another error", isZeroDecoder = true))
        assertEquals(EngineState.Thanatosis("Another error", isZeroDecoder = true, isReleased = false), fsm.state)
        assertEquals(EngineEffect.None, redundantEffect)
    }

    @Test
    fun thanatosis_systemInitialize_restoresDisplay_neverExits() {
        fsm.transition(EngineEvent.EnterThanatosis("Dead media", isZeroDecoder = false))

        // Surface created, unlock broadcast, GL loss: none of them may load a video.
        val effect = fsm.transition(EngineEvent.InitializeRequested)
        assertEquals(EngineState.Thanatosis("Dead media", isZeroDecoder = false, isReleased = false), fsm.state)
        assertEquals(EngineEffect.RestoreThanatosis("Dead media", isZeroDecoder = false), effect)
    }

    @Test
    fun thanatosis_userVideoSelected_visible_exitsToInitializing() {
        fsm.transition(EngineEvent.EnterThanatosis("Dead media", isZeroDecoder = false))

        val effect = fsm.transition(EngineEvent.UserVideoSelected(isVisible = true))
        assertEquals(EngineState.Initializing, fsm.state)
        assertTrue(effect is EngineEffect.StartInitialization)

        fsm.transition(EngineEvent.InitializationComplete)
        assertEquals(EngineState.Ready, fsm.state)
    }

    @Test
    fun thanatosis_userVideoSelected_hidden_releasesThenInitializesWhenVisible() {
        fsm.transition(EngineEvent.EnterThanatosis("Dead media", isZeroDecoder = true))

        // The app covers the wallpaper while the user picks a video.
        val release = fsm.transition(EngineEvent.UserVideoSelected(isVisible = false))
        assertEquals(EngineState.Releasing, fsm.state)
        assertEquals(EngineEffect.StartRelease, release)

        val init = fsm.transition(EngineEvent.VisibilityChanged(isVisible = true))
        assertEquals(EngineState.Initializing, fsm.state)
        assertTrue(init is EngineEffect.StartInitialization)
    }

    @Test
    fun thanatosis_releaseRequested_staysInThanatosis_andRestoresOnNewSurface() {
        fsm.transition(EngineEvent.EnterThanatosis("Dead media", isZeroDecoder = false))

        val release = fsm.transition(EngineEvent.ReleaseRequested)
        assertEquals(EngineState.Thanatosis("Dead media", isZeroDecoder = false, isReleased = true), fsm.state)
        assertEquals(EngineEffect.StartRelease, release)

        // Released twice (surface destroyed, then engine destroyed): release only once.
        assertEquals(EngineEffect.None, fsm.transition(EngineEvent.ReleaseRequested))

        // Hidden while released: nothing to throttle.
        assertEquals(EngineEffect.None, fsm.transition(EngineEvent.VisibilityChanged(isVisible = false)))

        val restore = fsm.transition(EngineEvent.InitializeRequested)
        assertEquals(EngineState.Thanatosis("Dead media", isZeroDecoder = false, isReleased = false), fsm.state)
        assertEquals(EngineEffect.RestoreThanatosis("Dead media", isZeroDecoder = false), restore)
    }

    @Test
    fun thanatosis_released_restoresWhenShownAgain() {
        // Preview hidden releases decoders; shown again on the same surface restores the display.
        fsm.transition(EngineEvent.EnterThanatosis("Dead media", isZeroDecoder = false))
        fsm.transition(EngineEvent.ReleaseRequested)

        val effect = fsm.transition(EngineEvent.VisibilityChanged(isVisible = true))
        assertEquals(EngineState.Thanatosis("Dead media", isZeroDecoder = false, isReleased = false), fsm.state)
        assertEquals(EngineEffect.RestoreThanatosis("Dead media", isZeroDecoder = false), effect)
    }

    @Test
    fun thanatosis_hardwareFailure_releasesAndStays() {
        fsm.transition(EngineEvent.EnterThanatosis("Dead media", isZeroDecoder = false))

        val effect = fsm.transition(EngineEvent.HardwareFailure("GL Context Lost"))
        assertEquals(EngineState.Thanatosis("Dead media", isZeroDecoder = false, isReleased = true), fsm.state)
        assertEquals(EngineEffect.StartRelease, effect)
    }

    @Test
    fun thanatosis_upgradeWhileReleased_isAppliedOnRestore() {
        fsm.transition(EngineEvent.EnterThanatosis("Dead media", isZeroDecoder = false))
        fsm.transition(EngineEvent.ReleaseRequested)

        val upgrade = fsm.transition(EngineEvent.EnterThanatosis("Late decoder error", isZeroDecoder = true))
        assertEquals(EngineState.Thanatosis("Late decoder error", isZeroDecoder = true, isReleased = true), fsm.state)
        assertEquals(EngineEffect.None, upgrade)

        val restore = fsm.transition(EngineEvent.InitializeRequested)
        assertEquals(EngineEffect.RestoreThanatosis("Late decoder error", isZeroDecoder = true), restore)
    }

    @Test
    fun userVideoSelected_outsideThanatosis_actsAsPlainReinitOrRelease() {
        fsm.transition(EngineEvent.InitializeRequested)
        fsm.transition(EngineEvent.InitializationComplete)

        assertTrue(fsm.transition(EngineEvent.UserVideoSelected(isVisible = true)) is EngineEffect.StartInitialization)
        assertEquals(EngineState.Initializing, fsm.state)

        assertEquals(EngineEffect.StartRelease, fsm.transition(EngineEvent.UserVideoSelected(isVisible = false)))
        assertEquals(EngineState.Releasing, fsm.state)
    }
}
