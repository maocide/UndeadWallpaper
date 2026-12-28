// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.maocide.undeadwallpaper.render.FrameClipRing.State

class FrameClipRingTest {

    private val frameNs = 16_666_667L
    private val startNs = 5_000_000_000_123L

    private fun ringWithMatch(): FrameClipRing<String> = FrameClipRing<String>().apply {
        record(startNs, "A")
        assertEquals("A", resolve(startNs))
        assertEquals(State.EXACT, state)
    }

    @Test
    fun frameAfterTransition_belongsToNextClip() {
        val ring = ringWithMatch()
        ring.record(startNs + frameNs, "A")
        ring.record(startNs + 2 * frameNs, "B") // queued before GL drew the previous frame
        assertEquals("A", ring.resolve(startNs + frameNs))
        assertEquals("B", ring.resolve(startNs + 2 * frameNs))
    }

    @Test
    fun droppedFirstFrameOfClip_secondFrameStillNamesIt() {
        val ring = ringWithMatch()
        ring.record(startNs + frameNs, "B")
        ring.record(startNs + 2 * frameNs, "B")
        assertEquals("B", ring.resolve(startNs + 2 * frameNs))
    }

    @Test
    fun releaseTimeMovingBackwards_isStillMatched() {
        val ring = ringWithMatch()
        ring.record(startNs - 4_000_000L, "B")
        assertEquals("B", ring.resolve(startNs - 4_000_000L))
    }

    @Test
    fun loopingPlaylist_neverDrifts() {
        val ring = ringWithMatch()
        val clips = listOf("A", "B", "C")
        for (i in 1..3_000) {
            val clip = clips[(i / 10) % clips.size]
            ring.record(startNs + i * frameNs, clip)
            assertEquals(clip, ring.resolve(startNs + i * frameNs))
        }
    }

    @Test
    fun redraws_areNotMisses() {
        val ring = ringWithMatch()
        repeat(100) { assertNull(ring.resolve(startNs)) }
        assertEquals(State.EXACT, ring.state)
    }

    @Test
    fun timestampsRoundedToMicroseconds_areUnsupported() {
        val ring = FrameClipRing<String>()
        for (i in 0 until FrameClipRing.MAX_CONSECUTIVE_MISSES) {
            val releaseNs = startNs + i * 1_000_000L // always ends in 123 ns
            ring.record(releaseNs, "A")
            assertNull(ring.resolve(releaseNs / 1_000L * 1_000L))
        }
        assertEquals(State.UNSUPPORTED, ring.state)
    }

    @Test
    fun missesAfterExact_becomeUnsupportedAndStayThere() {
        val ring = ringWithMatch()
        repeat(FrameClipRing.MAX_CONSECUTIVE_MISSES) { assertNull(ring.resolve(startNs + 7 + it)) }
        assertEquals(State.UNSUPPORTED, ring.state)

        ring.record(startNs + frameNs, "B")
        assertNull(ring.resolve(startNs + frameNs))
        ring.onNewSurface()
        assertEquals(State.UNSUPPORTED, ring.state)
    }

    @Test
    fun fewMisses_thenMatch_staysExact() {
        val ring = ringWithMatch()
        repeat(10) { round ->
            repeat(FrameClipRing.MAX_CONSECUTIVE_MISSES - 1) { ring.resolve(startNs + 7 + round * 10 + it) }
            val ts = startNs + (round + 1) * frameNs
            ring.record(ts, "B")
            assertEquals("B", ring.resolve(ts))
        }
        assertEquals(State.EXACT, ring.state)
    }

    @Test
    fun zeroTimestamp_isFineBeforeFrames_butNotWhileTheyFlow() {
        val ring = FrameClipRing<String>()
        repeat(100) { ring.resolve(0L) }
        assertEquals(State.PROBING, ring.state)

        repeat(FrameClipRing.MAX_FRAMES_WITHOUT_TIMESTAMP) { ring.record(startNs + it, "A") }
        assertNull(ring.resolve(0L))
        assertEquals(State.UNSUPPORTED, ring.state)
    }

    @Test
    fun newSurface_forgetsOldFramesButKeepsVerdict() {
        val ring = ringWithMatch()
        ring.record(startNs + frameNs, "A")
        ring.onNewSurface()
        assertNull(ring.resolve(startNs + frameNs))
        assertNull(ring.resolve(0L))
        assertEquals(State.EXACT, ring.state)
    }
}
