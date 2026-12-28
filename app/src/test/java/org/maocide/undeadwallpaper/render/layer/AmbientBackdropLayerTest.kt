// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render.layer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientBackdropLayerTest {

    private val delta = 0.01f

    @Test
    fun `calculateCenterCropQuad covers entire portrait viewport with landscape texture and overscan`() {
        val viewportW = 1080
        val viewportH = 2400
        val texW = 96
        val texH = 54 // 16:9 landscape

        val bounds = AmbientBackdropLayer.calculateCenterCropQuad(
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            textureWidth = texW,
            textureHeight = texH,
            overscan = 1.04f,
            hardwareCalibrationOffset = 0f
        )

        // Must completely cover [0, 1080] x [0, 2400] with overscan
        assertTrue("Left (${bounds.left}) must be <= 0", bounds.left < 0f)
        assertTrue("Top (${bounds.top}) must be <= 0", bounds.top < 0f)
        assertTrue("Right (${bounds.right}) must be >= 1080", bounds.right > viewportW)
        assertTrue("Bottom (${bounds.bottom}) must be >= 2400", bounds.bottom > viewportH)

        // Centered around (540, 1200)
        assertEquals(540f, (bounds.left + bounds.right) / 2f, delta)
        assertEquals(1200f, (bounds.top + bounds.bottom) / 2f, delta)
    }

    @Test
    fun `calculateCenterCropQuad applies hardwareCalibrationOffset translation`() {
        val bounds = AmbientBackdropLayer.calculateCenterCropQuad(
            viewportWidth = 1080,
            viewportHeight = 2400,
            textureWidth = 54,
            textureHeight = 96,
            overscan = 1.0f,
            hardwareCalibrationOffset = 20000f
        )

        // Entire quad must be shifted +20000px along X
        assertTrue("Shifted quad left (${bounds.left}) must exceed 19000", bounds.left > 19000f)
        assertEquals(20540f, (bounds.left + bounds.right) / 2f, delta)
    }
}
