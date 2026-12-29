// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class BlurHelperTest {

    @Test
    fun `portrait downscale maintains aspect ratio and clamps width to maxDimension`() {
        val (w, h) = BlurHelper.calculateDownscaledDimensions(1080, 1920, 320)
        assertEquals(320, w)
        assertEquals(568, h)
    }

    @Test
    fun `landscape downscale maintains aspect ratio and clamps width to maxDimension`() {
        val (w, h) = BlurHelper.calculateDownscaledDimensions(1920, 1080, 320)
        assertEquals(320, w)
        assertEquals(180, h)
    }

    @Test
    fun `square downscale reduces to maxDimension square`() {
        val (w, h) = BlurHelper.calculateDownscaledDimensions(1000, 1000, 320)
        assertEquals(320, w)
        assertEquals(320, h)
    }

    @Test
    fun `smaller dimensions than maxDimension remain unchanged without upscaling`() {
        val (w, h) = BlurHelper.calculateDownscaledDimensions(200, 400, 320)
        assertEquals(200, w)
        assertEquals(400, h)
    }

    @Test
    fun `dimension matching maxDimension remains unchanged`() {
        val (w, h) = BlurHelper.calculateDownscaledDimensions(320, 480, 320)
        assertEquals(320, w)
        assertEquals(480, h)
    }

    @Test
    fun `extreme aspect ratio coercing height to at least 1`() {
        val (w, h) = BlurHelper.calculateDownscaledDimensions(1000, 1, 320)
        assertEquals(320, w)
        assertEquals(1, h)
    }

    @Test
    fun `invalid or zero dimensions return zero pair`() {
        val zero = BlurHelper.calculateDownscaledDimensions(0, 0, 320)
        assertEquals(0, zero.first)
        assertEquals(0, zero.second)

        val negative = BlurHelper.calculateDownscaledDimensions(-100, 500, 320)
        assertEquals(0, negative.first)
        assertEquals(0, negative.second)
    }

    @Test
    fun `custom maxDimension is respected`() {
        val (w, h) = BlurHelper.calculateDownscaledDimensions(1920, 1080, 480)
        assertEquals(480, w)
        assertEquals(270, h)
    }

    @Test
    fun `calculateAmbientDimensions clamps longest edge for both portrait and landscape`() {
        // Portrait 1080x1920 -> height clamped to 96, width = 54
        val (pw, ph) = BlurHelper.calculateAmbientDimensions(1080, 1920, 96)
        assertEquals(54, pw)
        assertEquals(96, ph)

        // Landscape 1920x1080 -> width clamped to 96, height = 54
        val (lw, lh) = BlurHelper.calculateAmbientDimensions(1920, 1080, 96)
        assertEquals(96, lw)
        assertEquals(54, lh)

        // Square 512x512 -> 96x96
        val (sw, sh) = BlurHelper.calculateAmbientDimensions(512, 512, 96)
        assertEquals(96, sw)
        assertEquals(96, sh)

        // Already smaller than maxDimension remains unchanged
        val (smallW, smallH) = BlurHelper.calculateAmbientDimensions(48, 64, 96)
        assertEquals(48, smallW)
        assertEquals(64, smallH)

        // Invalid dimensions return (0, 0)
        assertEquals(Pair(0, 0), BlurHelper.calculateAmbientDimensions(0, 100, 96))
        assertEquals(Pair(0, 0), BlurHelper.calculateAmbientDimensions(100, -5, 96))
    }

    @Test
    fun `blurPixelsSeparable preserves uniform solid color without drift`() {
        val width = 16
        val height = 16
        val solidColor = (0xFF shl 24) or (120 shl 16) or (200 shl 8) or 60
        val pixels = IntArray(width * height) { solidColor }

        BlurHelper.blurPixelsSeparable(pixels, width, height, radius = 4, passes = 3)

        for (p in pixels) {
            assertEquals(solidColor, p)
        }
    }

    @Test
    fun `blurPixelsSeparable smooths high-contrast step boundary into continuous gradient`() {
        val width = 20
        val height = 10
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        // Left half black (0), right half white (255)
        val pixels = IntArray(width * height) { idx ->
            val x = idx % width
            if (x < width / 2) black else white
        }

        BlurHelper.blurPixelsSeparable(pixels, width, height, radius = 3, passes = 3)

        val midRow = (height / 2) * width
        val leftEdgeR = (pixels[midRow + 0] ushr 16) and 0xFF
        val beforeBoundaryR = (pixels[midRow + 8] ushr 16) and 0xFF
        val afterBoundaryR = (pixels[midRow + 11] ushr 16) and 0xFF
        val rightEdgeR = (pixels[midRow + width - 1] ushr 16) and 0xFF

        // Must be strictly monotonic and intermediate across the blurred boundary
        org.junit.Assert.assertTrue("Left edge should stay dark ($leftEdgeR)", leftEdgeR < 20)
        org.junit.Assert.assertTrue("Before boundary should be intermediate ($beforeBoundaryR)", beforeBoundaryR in 40..127)
        org.junit.Assert.assertTrue("After boundary should be intermediate ($afterBoundaryR)", afterBoundaryR in 128..215)
        org.junit.Assert.assertTrue("Right edge should stay bright ($rightEdgeR)", rightEdgeR > 235)
        org.junit.Assert.assertTrue(leftEdgeR < beforeBoundaryR && beforeBoundaryR < afterBoundaryR && afterBoundaryR < rightEdgeR)
    }
}
