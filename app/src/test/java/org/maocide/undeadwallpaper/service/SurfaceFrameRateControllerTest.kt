// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.service

import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SurfaceFrameRateControllerTest {

    private data class Vote(val frameRate: Float, val compatibility: Int)

    private class FakeTarget(var valid: Boolean = true) : SurfaceFrameRateTarget {
        val votes = mutableListOf<Vote>()
        val presentationTimeStates = mutableListOf<Boolean>()

        override fun isSurfaceValid(): Boolean = valid

        override fun setFrameRate(frameRate: Float, compatibility: Int) {
            votes.add(Vote(frameRate, compatibility))
        }

        override fun setPresentationTimeEnabled(enabled: Boolean) {
            presentationTimeStates.add(enabled)
        }
    }

    @Test
    fun trackRateTakesPrecedenceEvenWhenMetadataArrivesSecond() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val target = FakeTarget()
        val controller = SurfaceFrameRateController(scope, settleDelayMs = 20L, target = target)

        controller.sync(isVisible = true, isPlayingVideo = true)
        controller.onTrackFrameRateChanged("file:///clip_ntsc.mp4", 23.976f)
        controller.onClipChanged("file:///clip_ntsc.mp4", 24f)

        assertEquals(
            listOf(
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(23.976f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            ),
            target.votes
        )
        scope.cancel()
    }

    @Test
    fun metadataFallbackUsedUntilTrackRateArrives() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val target = FakeTarget()
        val controller = SurfaceFrameRateController(scope, settleDelayMs = 20L, target = target)

        controller.sync(isVisible = true, isPlayingVideo = true)
        controller.onClipChanged("file:///clip_ntsc.mp4", 30f)
        controller.onTrackFrameRateChanged("file:///clip_ntsc.mp4", 29.97f)

        assertEquals(
            listOf(
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(30f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE),
                Vote(29.97f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            ),
            target.votes
        )
        scope.cancel()
    }

    @Test
    fun unknownTrackRateOnNextClipClearsStaleVoteInSamePlayerChunk() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val target = FakeTarget()
        val controller = SurfaceFrameRateController(scope, settleDelayMs = 20L, target = target)

        controller.sync(isVisible = true, isPlayingVideo = true)
        controller.onClipChanged("file:///clip_48.mp4", 48f)
        controller.onTrackFrameRateChanged("file:///clip_48.mp4", 48f)

        // Next clip in LOOP_ALL has no metadata and ExoPlayer reports Format.NO_VALUE -> 0f
        controller.onTrackFrameRateChanged("file:///clip_unknown.mp4", 0f)
        controller.onClipChanged("file:///clip_unknown.mp4", 0f)

        // Followed by 32 fps clip
        controller.onClipChanged("file:///clip_32.mp4", 32f)
        controller.onTrackFrameRateChanged("file:///clip_32.mp4", 32f)

        assertEquals(
            listOf(
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE),
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(32f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            ),
            target.votes
        )
        scope.cancel()
    }

    @Test
    fun unknownTrackRateFallsBackToStoredMetadataWhenPresent() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val target = FakeTarget()
        val controller = SurfaceFrameRateController(scope, settleDelayMs = 20L, target = target)

        controller.sync(isVisible = true, isPlayingVideo = true)
        controller.onClipChanged("file:///clip_48.mp4", 48f)
        controller.onTrackFrameRateChanged("file:///clip_48.mp4", 48f)

        // Next clip has metadata 30 fps, but track reports NO_VALUE -> 0f
        controller.onClipChanged("file:///clip_30_noval.mp4", 30f)
        controller.onTrackFrameRateChanged("file:///clip_30_noval.mp4", 0f)

        assertEquals(
            listOf(
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE),
                Vote(30f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            ),
            target.votes
        )
        scope.cancel()
    }

    @Test
    fun kineticBurstClearsVoteAndRestoresOnSettle() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val target = FakeTarget()
        val controller = SurfaceFrameRateController(scope, settleDelayMs = 20L, target = target)

        controller.sync(isVisible = true, isPlayingVideo = true)
        controller.onTrackFrameRateChanged("file:///clip_48.mp4", 48f)

        controller.onKineticActiveChanged(true)
        controller.onKineticActiveChanged(true) // deduped
        controller.onKineticActiveChanged(false)

        assertEquals(
            listOf(
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE),
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            ),
            target.votes
        )
        assertEquals(listOf(true, false, true), target.presentationTimeStates)
        scope.cancel()
    }

    @Test
    fun parallaxIgnoresStationaryOffsetAndRestoresAfterSettleDelay() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val target = FakeTarget()
        val controller = SurfaceFrameRateController(scope, settleDelayMs = 30L, target = target)

        controller.sync(isVisible = true, isPlayingVideo = true)
        controller.onTrackFrameRateChanged("file:///clip_48.mp4", 48f)

        // Initial stationary callback and identical repeat should NOT lift vote
        controller.onParallaxOffset(0.5f)
        controller.onParallaxOffset(0.5f)
        assertEquals(2, target.votes.size)

        // Real movement lifts vote once, multiple moves do not spam
        controller.onParallaxOffset(0.55f)
        controller.onParallaxOffset(0.60f)
        assertEquals(Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT), target.votes.last())
        assertEquals(3, target.votes.size)
        assertEquals(listOf(true, false), target.presentationTimeStates)

        // After settle delay, restores clip FPS and presentation timestamps
        delay(80L)
        assertEquals(Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE), target.votes.last())
        assertEquals(4, target.votes.size)
        assertEquals(listOf(true, false, true), target.presentationTimeStates)
        scope.cancel()
    }

    @Test
    fun hiddenStaticAndSurfaceRecreationBehaveCorrectly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val target = FakeTarget()
        val controller = SurfaceFrameRateController(scope, settleDelayMs = 20L, target = target)

        controller.sync(isVisible = true, isPlayingVideo = true)
        controller.onTrackFrameRateChanged("file:///clip_48.mp4", 48f)

        // Hidden clears vote
        controller.sync(isVisible = false, isPlayingVideo = true)
        // Visible restores vote
        controller.sync(isVisible = true, isPlayingVideo = true)
        // Type B Thanatosis / ONE_SHOT completed clears vote
        controller.sync(isVisible = true, isPlayingVideo = false)
        // Resume playback restores vote
        controller.sync(isVisible = true, isPlayingVideo = true)
        // Surface recreation invalidates cache and re-votes even though rate is still 48f
        controller.onSurfaceRecreated()

        assertEquals(
            listOf(
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE),
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE),
                Vote(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT),
                Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE),
                Vote(48f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            ),
            target.votes
        )
        scope.cancel()
    }
}
