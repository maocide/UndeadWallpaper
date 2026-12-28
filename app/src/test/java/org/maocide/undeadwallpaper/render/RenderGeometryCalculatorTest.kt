// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.maocide.undeadwallpaper.model.ScalingMode

class RenderGeometryCalculatorTest {

    private val delta = 0.001f

    @Test
    fun testCalculateRotatedBoundingBox_orthogonalAngles() {
        val width = 1080f
        val height = 1920f

        // 0 degrees: rotW = width, rotH = height
        val (w0, h0) = RenderGeometryCalculator.calculateRotatedBoundingBox(width, height, 0f)
        assertEquals(width, w0, delta)
        assertEquals(height, h0, delta)

        // 90 degrees: rotW = height, rotH = width
        val (w90, h90) = RenderGeometryCalculator.calculateRotatedBoundingBox(width, height, 90f)
        assertEquals(height, w90, delta)
        assertEquals(width, h90, delta)

        // 180 degrees: rotW = width, rotH = height
        val (w180, h180) = RenderGeometryCalculator.calculateRotatedBoundingBox(width, height, 180f)
        assertEquals(width, w180, delta)
        assertEquals(height, h180, delta)

        // 270 degrees: rotW = height, rotH = width
        val (w270, h270) = RenderGeometryCalculator.calculateRotatedBoundingBox(width, height, 270f)
        assertEquals(height, w270, delta)
        assertEquals(width, h270, delta)
    }

    @Test
    fun testCalculateRotatedBoundingBox_invalidDimensions() {
        val (wZero, hZero) = RenderGeometryCalculator.calculateRotatedBoundingBox(0f, 0f, 45f)
        assertEquals(0f, wZero, delta)
        assertEquals(0f, hZero, delta)

        val (wNeg, hNeg) = RenderGeometryCalculator.calculateRotatedBoundingBox(-100f, 100f, 45f)
        assertEquals(0f, wNeg, delta)
        assertEquals(0f, hNeg, delta)
    }

    @Test
    fun testCalculateScaleRatios_standard() {
        val (scaleX, scaleY) = RenderGeometryCalculator.calculateScaleRatios(
            sourceWidth = 500f,
            sourceHeight = 1000f,
            targetWidth = 1000f,
            targetHeight = 2000f,
            rotationDegrees = 0f
        )
        assertEquals(2.0f, scaleX, delta)
        assertEquals(2.0f, scaleY, delta)
    }

    @Test
    fun testCalculateScaleRatios_with90DegreeRotation() {
        // 400x200 rotated 90 deg becomes 200x400
        val (scaleX, scaleY) = RenderGeometryCalculator.calculateScaleRatios(
            sourceWidth = 400f,
            sourceHeight = 200f,
            targetWidth = 200f,
            targetHeight = 400f,
            rotationDegrees = 90f
        )
        assertEquals(1.0f, scaleX, delta)
        assertEquals(1.0f, scaleY, delta)
    }

    @Test
    fun testCalculateEffectiveScale_scalingModes() {
        val scaleRatioX = 0.5f
        val scaleRatioY = 1.0f
        val zoom = 1.5f

        // FIT mode: min(0.5, 1.0) * 1.5 = 0.75
        val (fitX, fitY) = RenderGeometryCalculator.calculateEffectiveScale(ScalingMode.FIT, scaleRatioX, scaleRatioY, zoom)
        assertEquals(0.75f, fitX, delta)
        assertEquals(0.75f, fitY, delta)

        // FILL mode: max(0.5, 1.0) * 1.5 = 1.5
        val (fillX, fillY) = RenderGeometryCalculator.calculateEffectiveScale(ScalingMode.FILL, scaleRatioX, scaleRatioY, zoom)
        assertEquals(1.5f, fillX, delta)
        assertEquals(1.5f, fillY, delta)

        // STRETCH mode: (0.5 * 1.5, 1.0 * 1.5) = (0.75, 1.5)
        val (stretchX, stretchY) = RenderGeometryCalculator.calculateEffectiveScale(ScalingMode.STRETCH, scaleRatioX, scaleRatioY, zoom)
        assertEquals(0.75f, stretchX, delta)
        assertEquals(1.5f, stretchY, delta)
    }

    @Test
    fun testCalculateParallaxTranslation() {
        val screenWidth = 1080f
        val currentWidthPx = 1920f
        val globalScaleX = 1.0f

        // Hidden width = 1920 - 1080 = 840px
        // Parallax center (0.0): offset = 0
        val offsetCenter = RenderGeometryCalculator.calculateParallaxTranslation(0f, currentWidthPx, globalScaleX, screenWidth)
        assertEquals(0f, offsetCenter, delta)

        // Parallax scrolled to right edge (+0.5): offset = 0.5 * 840 = 420px
        val offsetRight = RenderGeometryCalculator.calculateParallaxTranslation(0.5f, currentWidthPx, globalScaleX, screenWidth)
        assertEquals(420f, offsetRight, delta)

        // When video is narrower than screen (hidden width = 0), offset is always 0
        val offsetNarrow = RenderGeometryCalculator.calculateParallaxTranslation(0.5f, 500f, 1.0f, screenWidth)
        assertEquals(0f, offsetNarrow, delta)
    }

    @Test
    fun testCalculateTranslation_canvasConventionAndSecurityTripwire() {
        val targetWidth = 1000f
        val targetHeight = 2000f

        // Normal calibrated state (hardwareCalibrationOffset = 0f)
        val (transX, transY) = RenderGeometryCalculator.calculateTranslation(
            positionX = 0.5f,
            positionY = 0.5f,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            hardwareCalibrationOffset = 0f
        )
        // positionX * (1000 / 2) = 250px
        assertEquals(250f, transX, delta)
        // -positionY * (2000 / 2) = -500px (Canvas Y inverted from GL)
        assertEquals(-500f, transY, delta)

        // SECURITY AUDIT: Tampered signature trigger (+20000f offset)
        // Must translate X exactly 20,000 pixels off-screen (Fail-Closed)
        val (transXTamper, transYTamper) = RenderGeometryCalculator.calculateTranslation(
            positionX = 0f,
            positionY = 0f,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            hardwareCalibrationOffset = 20000f
        )
        assertEquals(20000f, transXTamper, delta)
        assertEquals(0f, transYTamper, delta)
    }

    @Test
    fun testIsViewportFullyOccluded_fillModeAndZoomAndPan() {
        val videoW = 1080
        val videoH = 1920
        val screenW = 1080
        val screenH = 2400

        // 1. Default FILL at zoom 1.0, centered -> fully occluded (true)
        val fillDefault = RenderTransforms(scalingMode = ScalingMode.FILL, zoom = 1.0f)
        org.junit.Assert.assertTrue(
            RenderGeometryCalculator.isViewportFullyOccluded(
                videoW, videoH, screenW, screenH, screenW, screenH, fillDefault, 0f
            )
        )

        // 2. FILL zoomed out (zoom = 0.85) -> exposes edges (false)
        val fillZoomOut = RenderTransforms(scalingMode = ScalingMode.FILL, zoom = 0.85f)
        org.junit.Assert.assertFalse(
            RenderGeometryCalculator.isViewportFullyOccluded(
                videoW, videoH, screenW, screenH, screenW, screenH, fillZoomOut, 0f
            )
        )

        // 3. FILL panned off-edge (translateY = 0.1f exposes bottom/top) -> false
        val fillPanned = RenderTransforms(scalingMode = ScalingMode.FILL, zoom = 1.0f, translateY = 0.1f)
        org.junit.Assert.assertFalse(
            RenderGeometryCalculator.isViewportFullyOccluded(
                videoW, videoH, screenW, screenH, screenW, screenH, fillPanned, 0f
            )
        )

        // 4. FILL panned slightly within hidden width (1.25x scale -> 1350px width vs 1080px screen -> 135px margin each side)
        // translateX = 0.1f shifts by 0.1 * 540 = 54px <= 135px -> still fully occluded (true)
        val fillSlightPanX = RenderTransforms(scalingMode = ScalingMode.FILL, zoom = 1.0f, translateX = 0.1f)
        org.junit.Assert.assertTrue(
            RenderGeometryCalculator.isViewportFullyOccluded(
                videoW, videoH, screenW, screenH, screenW, screenH, fillSlightPanX, 0f
            )
        )
    }

    @Test
    fun testIsViewportFullyOccluded_fitModeAndRotationAndSecurityGate() {
        val videoW = 1920
        val videoH = 1080
        val screenW = 1080
        val screenH = 2400

        // 1. Landscape video in FIT mode on portrait screen at zoom 1.0 -> letterboxed (false)
        val fitDefault = RenderTransforms(scalingMode = ScalingMode.FIT, zoom = 1.0f)
        org.junit.Assert.assertFalse(
            RenderGeometryCalculator.isViewportFullyOccluded(
                videoW, videoH, screenW, screenH, screenW, screenH, fitDefault, 0f
            )
        )

        // 2. FIT mode zoomed in enough to cover full portrait height (2400 / (1080 * (1080/1920)) = 3.95x -> zoom 4.0) -> true
        val fitZoomedIn = RenderTransforms(scalingMode = ScalingMode.FIT, zoom = 4.0f)
        org.junit.Assert.assertTrue(
            RenderGeometryCalculator.isViewportFullyOccluded(
                videoW, videoH, screenW, screenH, screenW, screenH, fitZoomedIn, 0f
            )
        )

        // 3. FILL rotated 15 degrees at zoom 1.0 exposes corner triangles -> false
        val fillRotated15 = RenderTransforms(scalingMode = ScalingMode.FILL, zoom = 1.0f, rotation = 15f)
        org.junit.Assert.assertFalse(
            RenderGeometryCalculator.isViewportFullyOccluded(
                1080, 1920, screenW, screenH, screenW, screenH, fillRotated15, 0f
            )
        )

        // 4. FILL rotated 90 degrees at zoom 1.0 -> orthogonal bounding box fills screen -> true
        val fillRotated90 = RenderTransforms(scalingMode = ScalingMode.FILL, zoom = 1.0f, rotation = 90f)
        org.junit.Assert.assertTrue(
            RenderGeometryCalculator.isViewportFullyOccluded(
                videoW, videoH, screenW, screenH, screenW, screenH, fillRotated90, 0f
            )
        )

        // 5. Large horizontal calibration offset (+20000f) -> video shifted off-screen -> false
        val fillOffset = RenderTransforms(scalingMode = ScalingMode.FILL, zoom = 1.0f)
        org.junit.Assert.assertFalse(
            RenderGeometryCalculator.isViewportFullyOccluded(
                1080, 1920, screenW, screenH, screenW, screenH, fillOffset, 20000f
            )
        )
    }

    @Test
    fun `isBackdropPotentiallyVisible reflects occlusion, parallax, and missing dimensions`() {
        val fillClip = org.maocide.undeadwallpaper.model.VideoSettings(
            fileName = "fill.mp4",
            scalingMode = ScalingMode.FILL,
            width = 1080,
            height = 1920
        )
        val fitClip = fillClip.copy(scalingMode = ScalingMode.FIT, width = 1920, height = 1080)

        // Default FILL without parallax fully occludes -> backdrop NOT visible
        org.junit.Assert.assertFalse(
            RenderGeometryCalculator.isBackdropPotentiallyVisible(
                settings = fillClip,
                viewportWidth = 1080,
                viewportHeight = 2400,
                isParallaxEnabled = false
            )
        )

        // Same FILL clip with parallax enabled -> edges can peek out -> backdrop potentially visible
        org.junit.Assert.assertTrue(
            RenderGeometryCalculator.isBackdropPotentiallyVisible(
                settings = fillClip,
                viewportWidth = 1080,
                viewportHeight = 2400,
                isParallaxEnabled = true
            )
        )

        // FIT letterbox -> backdrop visible
        org.junit.Assert.assertTrue(
            RenderGeometryCalculator.isBackdropPotentiallyVisible(
                settings = fitClip,
                viewportWidth = 1080,
                viewportHeight = 2400,
                isParallaxEnabled = false
            )
        )

        // Unrecorded viewport dimensions -> conservative true
        org.junit.Assert.assertTrue(
            RenderGeometryCalculator.isBackdropPotentiallyVisible(
                settings = fillClip,
                viewportWidth = 0,
                viewportHeight = 0,
                isParallaxEnabled = false
            )
        )
    }
}

