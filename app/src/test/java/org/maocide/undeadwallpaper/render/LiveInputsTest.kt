// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maocide.undeadwallpaper.kinetic.KineticDeltas
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.VideoSettings
import kotlin.concurrent.thread

class LiveInputsTest {

    private fun RenderTransforms.draw(settings: VideoSettings, inputs: LiveInputs) =
        synthesize(settings, inputs.deltas, inputs.lumaScale, inputs.parallaxX)

    @Test
    fun parallaxDuringTouchEffect_keepsTheEffect() {
        val mailbox = LiveInputsMailbox()
        mailbox.publishDeltas(KineticDeltas(deltaX = 0.2f, deltaZoom = 0.1f))
        mailbox.publishParallax(0.3f)

        assertTrue(mailbox.acquire())
        val out = RenderTransforms().draw(VideoSettings("a.mp4", positionX = 0.1f, zoom = 2f), mailbox.current)
        assertEquals(0.3f, out.translateX, 1e-6f)
        assertEquals(2.2f, out.zoom, 1e-6f)
        assertEquals(0.3f, out.parallaxX, 1e-6f)
    }

    @Test
    fun clipChange_takesNewSettingsAndKeepsLiveInputs() {
        val mailbox = LiveInputsMailbox()
        mailbox.publishParallax(0.3f)
        mailbox.publishLumaScale(0.5f)
        mailbox.acquire()

        val out = RenderTransforms()
        out.draw(VideoSettings("a.mp4", saturation = 0f), mailbox.current)
        out.draw(
            VideoSettings(
                "b.mp4", saturation = 1.5f,
                backdropMode = BackdropMode.SOLID_COLOR, backdropColor = 0xFFFF0000.toInt()
            ),
            mailbox.current
        )
        assertEquals(1.5f, out.saturation, 0f)
        assertEquals(0.3f, out.parallaxX, 0f)
        assertEquals(1f * 0.5f - 50f, out.brightness, 1e-4f)
        assertEquals(0.5f, out.clearR, 1e-6f)
    }

    @Test
    fun acquire_onlyReportsNewData() {
        val mailbox = LiveInputsMailbox()
        assertFalse(mailbox.acquire())
        repeat(5) {
            mailbox.publishParallax(it + 1f)
            mailbox.publishParallax(it + 1.5f)
            assertTrue(mailbox.acquire())
            assertEquals(it + 1.5f, mailbox.current.parallaxX, 0f)
            assertFalse(mailbox.acquire())
            assertEquals(it + 1.5f, mailbox.current.parallaxX, 0f)
        }
    }

    @Test
    fun concurrentPublishing_neverGoesBackToOldData() {
        val mailbox = LiveInputsMailbox()
        val last = 2_000_000
        val producer = thread { for (i in 1..last) mailbox.publishParallax(i.toFloat()) }
        var seen = 0f
        while (seen < last) {
            if (!mailbox.acquire()) continue
            val value = mailbox.current.parallaxX
            assertTrue("went back from $seen to $value", value >= seen)
            seen = value
        }
        producer.join()
    }
}
