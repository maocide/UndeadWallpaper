// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render.layer

import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.utils.ColorMathHelper

/**
 * Per-frame inputs shared by every [GLLayer]. One instance per renderer, refilled in place before
 * each frame, so drawing allocates nothing. GL thread only.
 */
class FrameContext {
    var viewportWidth = 0
    var viewportHeight = 0

    /** Program the renderer draws the video with; layers switch back to it when done. */
    var baseProgramId = 0

    /**
     * Precomputed column-major 3x3 color-grading matrix and additive RGB offset (zero-alloc).
     * Written only by [updateColorGrade].
     */
    val colorMatrix = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    )
    val colorOffset = FloatArray(3)

    // Inputs [colorMatrix]/[colorOffset] were last computed from; NaN forces the first computation.
    private var gradedBrightness = Float.NaN
    private var gradedContrast = Float.NaN
    private var gradedSaturation = Float.NaN
    private var gradedTemperature = Float.NaN
    private var gradedTint = Float.NaN
    private var gradedHue = Float.NaN

    /**
     * Recomputes [colorMatrix] and [colorOffset] only when an input changed.
     * Returns true if they changed, so a renderer that caches uniforms can re-upload them.
     */
    fun updateColorGrade(
        brightness: Float,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        tint: Float,
        hue: Float
    ): Boolean {
        if (brightness == gradedBrightness &&
            contrast == gradedContrast &&
            saturation == gradedSaturation &&
            temperature == gradedTemperature &&
            tint == gradedTint &&
            hue == gradedHue
        ) {
            return false
        }
        gradedBrightness = brightness
        gradedContrast = contrast
        gradedSaturation = saturation
        gradedTemperature = temperature
        gradedTint = tint
        gradedHue = hue
        ColorMathHelper.computeColorGrade(
            brightness = brightness,
            contrast = contrast,
            saturation = saturation,
            temperature = temperature,
            tint = tint,
            hue = hue,
            outMatrix9 = colorMatrix,
            outOffset3 = colorOffset
        )
        return true
    }
    var hardwareCalibrationOffset = 0f

    var backdropMode = BackdropMode.SOLID_COLOR
    var isViewportOccluded = false

    /** Type B Thanatosis: no decoder, the static frame replaces the video. */
    var isZeroDecoder = false

    /** Drawing for the system wallpaper preview. */
    var isPreview = false
}
