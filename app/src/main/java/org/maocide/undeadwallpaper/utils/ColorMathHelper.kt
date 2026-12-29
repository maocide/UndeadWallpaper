// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.utils

import org.maocide.undeadwallpaper.model.VideoSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin representation of the resolved wallpaper palette and canvas contrast hints
 * ready to be wrapped into Android's `WallpaperColors` by `UndeadWallpaperService`.
 */
data class ResolvedWallpaperPalette(
    val primaryArgb: Int,
    val secondaryArgb: Int?,
    val tertiaryArgb: Int?,
    val colorHints: Int,
    val isCustomAccent: Boolean,
    val isGraded: Boolean
)

/**
 * Pure-Kotlin color mathematics for the OpenGL clear-color pipeline, 2D 3-stop Lightness
 * color spectrum, hex serialization, and Material You dark-text contrast heuristics.
 *
 * Kept 100% free of Android framework static dependencies so all equations can be
 * deterministically verified in local JVM unit tests.
 */
object ColorMathHelper {

    const val DEFAULT_BACKDROP_COLOR: Int = 0xFF000000.toInt()
    const val DEFAULT_CUSTOM_ACCENT_COLOR: Int = 0xFF6750A4.toInt()

    private val HEX_6_REGEX = Regex("^[0-9A-Fa-f]{6}$")

    /**
     * Extracts the normalized red channel in `[0.0f, 1.0f]` from an ARGB integer.
     */
    fun extractRedFloat(argb: Int): Float = ((argb ushr 16) and 0xFF) / 255.0f

    /**
     * Extracts the normalized green channel in `[0.0f, 1.0f]` from an ARGB integer.
     */
    fun extractGreenFloat(argb: Int): Float = ((argb ushr 8) and 0xFF) / 255.0f

    /**
     * Extracts the normalized blue channel in `[0.0f, 1.0f]` from an ARGB integer.
     */
    fun extractBlueFloat(argb: Int): Float = (argb and 0xFF) / 255.0f

    /**
     * Packs 8-bit `(r, g, b)` channels into an opaque `0xFFRRGGBB` integer.
     */
    fun packOpaqueArgb(r: Int, g: Int, b: Int): Int {
        val rc = r.coerceIn(0, 255) and 0xFF
        val gc = g.coerceIn(0, 255) and 0xFF
        val bc = b.coerceIn(0, 255) and 0xFF
        return (0xFF shl 24) or (rc shl 16) or (gc shl 8) or bc
    }

    /**
     * Calibration factor
     */
    fun computeCalibrationAttenuation(hardwareCalibrationOffset: Float): Float {
        return 1.0f / (1.0f + abs(hardwareCalibrationOffset))
    }

    /**
     * Converts normalized 2D spectrum coordinates `(xNorm, yNorm)` in `[0.0f, 1.0f]`
     * into an opaque ARGB integer matching the 3-stop Lightness GPU `ComposeShader`:
     * - Horizontal axis (`xNorm`): 360-degree Hue sweep (`0.0 = Red -> 1.0 = Red`).
     * - Vertical axis (`yNorm`): `0.0 = Pure White`, `0.5 = Pure Hue`, `1.0 = Pitch Black`.
     */
    fun spectrumCoordinatesToArgb(xNorm: Float, yNorm: Float): Int {
        val x = xNorm.coerceIn(0.0f, 1.0f)
        val y = yNorm.coerceIn(0.0f, 1.0f)

        val hueDeg = (x * 360.0f).coerceIn(0.0f, 360.0f)
        val (hR, hG, hB) = pureHueToRgbFloats(hueDeg)

        val r: Float
        val g: Float
        val b: Float

        if (y <= 0.5f) {
            // Top half: White (y=0.0 -> t=0.0) -> Pure Hue (y=0.5 -> t=1.0)
            val t = (y * 2.0f).coerceIn(0.0f, 1.0f)
            r = 1.0f + (hR - 1.0f) * t
            g = 1.0f + (hG - 1.0f) * t
            b = 1.0f + (hB - 1.0f) * t
        } else {
            // Bottom half: Pure Hue (y=0.5 -> t=1.0) -> Black (y=1.0 -> t=0.0)
            val t = ((1.0f - y) * 2.0f).coerceIn(0.0f, 1.0f)
            r = hR * t
            g = hG * t
            b = hB * t
        }

        return packOpaqueArgb(
            r = (r * 255.0f).roundToInt(),
            g = (g * 255.0f).roundToInt(),
            b = (b * 255.0f).roundToInt()
        )
    }

    /**
     * Inverse mapping from an ARGB integer to normalized 2D spectrum coordinates `(xNorm, yNorm)`
     * in `[0.0f, 1.0f]` for positioning the selection reticle.
     *
     * Because the 3-stop vertical gradient satisfies `0.5 * (maxC + minC) == 1.0 - yNorm`
     * everywhere on the spectrum plane, `yNorm = 1.0f - 0.5f * (maxC + minC)` is an exact
     * bijective inverse of [spectrumCoordinatesToArgb].
     */
    fun argbToSpectrumCoordinates(argb: Int): Pair<Float, Float> {
        val r = extractRedFloat(argb)
        val g = extractGreenFloat(argb)
        val b = extractBlueFloat(argb)

        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC

        val hueDeg = if (delta < 1e-5f) {
            0.0f
        } else {
            val rawHue = when (maxC) {
                r -> 60.0f * (((g - b) / delta) % 6.0f)
                g -> 60.0f * (((b - r) / delta) + 2.0f)
                else -> 60.0f * (((r - g) / delta) + 4.0f)
            }
            if (rawHue < 0.0f) rawHue + 360.0f else rawHue
        }

        val xNorm = (hueDeg / 360.0f).coerceIn(0.0f, 1.0f)
        val lightness = 0.5f * (maxC + minC)
        val yNorm = (1.0f - lightness).coerceIn(0.0f, 1.0f)

        return Pair(xNorm, yNorm)
    }

    /**
     * Formats an ARGB integer as a canonical 7-character uppercase `#RRGGBB` string.
     */
    fun formatHex(argb: Int): String {
        val rgb = argb and 0xFFFFFF
        return String.format(java.util.Locale.ROOT, "#%06X", rgb)
    }

    /**
     * Parses a user-supplied hex color string (`#RRGGBB` or `RRGGBB`) into an opaque ARGB integer,
     * returning `null` if the string is not a complete, valid 6-digit hexadecimal color.
     */
    fun parseHexOrNull(input: String?): Int? {
        if (input == null) return null
        val cleaned = input.trim().removePrefix("#")
        if (!HEX_6_REGEX.matches(cleaned)) return null
        return try {
            val rgb = cleaned.toInt(16)
            (0xFF shl 24) or (rgb and 0xFFFFFF)
        } catch (_: NumberFormatException) {
            null
        }
    }

    /**
     * Computes WCAG 2.1 relative luminance in `[0.0f, 1.0f]` from an sRGB ARGB integer.
     */
    fun computeRelativeLuminance(argb: Int): Float {
        val r = linearizeChannel(extractRedFloat(argb))
        val g = linearizeChannel(extractGreenFloat(argb))
        val b = linearizeChannel(extractBlueFloat(argb))
        return (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0.0f, 1.0f)
    }

    /**
     * Returns true when dark text/icons achieve higher contrast on top of a solid UI swatch [argb]
     * (WCAG relative luminance crossover > 0.179).
     */
    fun supportsDarkText(argb: Int): Boolean {
        return computeRelativeLuminance(argb) > 0.179f
    }

    private const val WALLPAPER_DARK_TEXT_LUMINANCE_THRESHOLD = 0.65f

    /**
     * Returns true when the (graded) video primary [argb] is bright enough to warrant dark system
     * status-bar/lockscreen text. App-owned, deterministic rule: identical on every OS version and OEM.
     */
    fun supportsWallpaperDarkText(argb: Int): Boolean {
        return computeRelativeLuminance(argb) > WALLPAPER_DARK_TEXT_LUMINANCE_THRESHOLD
    }

    /**
     * Returns an opaque contrasting stroke color (`0xFF000000` on light colors, `0xFFFFFFFF` on dark colors)
     * for drawing the selection reticle ring on top of [argb].
     */
    fun getContrastingStrokeColor(argb: Int): Int {
        return if (supportsDarkText(argb)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    /**
     * Returns true if any color-grading parameter differs from its neutral identity value.
     */
    fun hasColorGrading(
        brightness: Float,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        tint: Float,
        hue: Float
    ): Boolean {
        return abs(brightness - 1.0f) >= 1e-4f ||
                abs(contrast - 1.0f) >= 1e-4f ||
                abs(saturation - 1.0f) >= 1e-4f ||
                abs(temperature) >= 1e-4f ||
                abs(tint) >= 1e-4f ||
                abs(hue) >= 1e-3f
    }

    private const val LUMA_R = 0.2126f
    private const val LUMA_G = 0.7152f
    private const val LUMA_B = 0.0722f
    private val INV_SQRT_3 = (1.0 / sqrt(3.0)).toFloat()

    /**
     * Precomputes the affine 3x3 color-grading matrix ([outMatrix9]) and additive RGB offset
     * ([outOffset3]) for the unified `rgb_out = uColorMatrix * rgb_in + uColorOffset` pipeline.
     *
     * Writes [outMatrix9] in **OpenGL ES 2.0 column-major order** (`outMatrix9[col * 3 + row]`)
     * so callers can upload directly via `GLES20.glUniformMatrix3fv(..., transpose = false, ...)`.
     *
     * Composed order (`M = (c * S) * (H * W)`):
     * 1. White-balance gain `W`: [temperature] in `[-1, 1]` (Cool ↔ Warm) and [tint] in `[-1, 1]` (Green ↔ Magenta).
     * 2. Hue rotation `H`: Rodrigues 3D rotation of [hue] degrees around the neutral gray axis `(1, 1, 1)`.
     * 3. Rec. 709 saturation `S`: `mix(vec3(dot(rgb, lumaWeights)), rgb, saturation)`.
     * 4. Mid-gray contrast `c` + linear brightness shift `o = 0.5 * (brightness - contrast)`.
     *
     * Zero allocations: callers pass pre-allocated buffers (`FloatArray(9)` and `FloatArray(3)`).
     */
    fun computeColorGrade(
        brightness: Float,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        tint: Float,
        hue: Float,
        outMatrix9: FloatArray,
        outOffset3: FloatArray
    ) {
        require(outMatrix9.size >= 9) { "outMatrix9 must have at least 9 elements" }
        require(outOffset3.size >= 3) { "outOffset3 must have at least 3 elements" }

        // 1. White-balance diagonal gains W = diag(gR, gG, gB)
        val gR = 1.0f + 0.25f * temperature + 0.10f * tint
        val gG = 1.0f - 0.20f * tint
        val gB = 1.0f - 0.25f * temperature + 0.10f * tint

        // 2. Hue rotation H(theta) around (1, 1, 1) / sqrt(3)
        val rad = hue * (PI / 180.0)
        val cosH = cos(rad).toFloat()
        val sinH = sin(rad).toFloat()
        val oneMinusCosOver3 = (1.0f - cosH) / 3.0f
        val k = sinH * INV_SQRT_3

        val hDiag = cosH + oneMinusCosOver3
        val hNeg = oneMinusCosOver3 - k
        val hPos = oneMinusCosOver3 + k

        // B = H * W (row-major entries bRC = H[R, C] * g[C])
        val b00 = hDiag * gR; val b01 = hNeg * gG;  val b02 = hPos * gB
        val b10 = hPos * gR;  val b11 = hDiag * gG; val b12 = hNeg * gB
        val b20 = hNeg * gR;  val b21 = hPos * gG;  val b22 = hDiag * gB

        // 3. A = contrast * S (Rec. 709 saturation + contrast)
        val invSat = 1.0f - saturation
        val sr = invSat * LUMA_R * contrast
        val sg = invSat * LUMA_G * contrast
        val sb = invSat * LUMA_B * contrast
        val cs = contrast * saturation

        // 4. M = A * B, written directly in OpenGL ES 2.0 column-major order (col * 3 + row).
        // Since A[r, k] = (sr/sg/sb) + cs * delta(r, k), (A * B)[r, c] = lumaDot(col c) + cs * B[r, c].
        val dot0 = sr * b00 + sg * b10 + sb * b20
        val dot1 = sr * b01 + sg * b11 + sb * b21
        val dot2 = sr * b02 + sg * b12 + sb * b22

        // Column 0
        outMatrix9[0] = dot0 + cs * b00
        outMatrix9[1] = dot0 + cs * b10
        outMatrix9[2] = dot0 + cs * b20

        // Column 1
        outMatrix9[3] = dot1 + cs * b01
        outMatrix9[4] = dot1 + cs * b11
        outMatrix9[5] = dot1 + cs * b21

        // Column 2
        outMatrix9[6] = dot2 + cs * b02
        outMatrix9[7] = dot2 + cs * b12
        outMatrix9[8] = dot2 + cs * b22

        val offset = 0.5f * (brightness - contrast)
        outOffset3[0] = offset
        outOffset3[1] = offset
        outOffset3[2] = offset
    }

    /**
     * Applies the exact unified color-grading transform from [computeColorGrade] to an ARGB integer.
     *
     * Used to keep Material You Auto Palette colors visually synchronized with per-video
     * color grading without re-extracting video frames.
     */
    fun applyColorGrading(
        argb: Int,
        brightness: Float,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        tint: Float,
        hue: Float
    ): Int {
        if (!hasColorGrading(brightness, contrast, saturation, temperature, tint, hue)) {
            return (0xFF shl 24) or (argb and 0xFFFFFF)
        }

        val m = FloatArray(9)
        val o = FloatArray(3)
        computeColorGrade(brightness, contrast, saturation, temperature, tint, hue, m, o)

        val rIn = extractRedFloat(argb)
        val gIn = extractGreenFloat(argb)
        val bIn = extractBlueFloat(argb)

        val r = (m[0] * rIn + m[3] * gIn + m[6] * bIn + o[0]).coerceIn(0.0f, 1.0f)
        val g = (m[1] * rIn + m[4] * gIn + m[7] * bIn + o[1]).coerceIn(0.0f, 1.0f)
        val b = (m[2] * rIn + m[5] * gIn + m[8] * bIn + o[2]).coerceIn(0.0f, 1.0f)

        return packOpaqueArgb(
            r = (r * 255.0f).roundToInt(),
            g = (g * 255.0f).roundToInt(),
            b = (b * 255.0f).roundToInt()
        )
    }

    /**
     * Resolves the Material You palette and canvas contrast hints for [settings].
     *
     * The dark-text hint ([darkTextHintBit] / `WallpaperColors.HINT_SUPPORTS_DARK_TEXT`) is ALWAYS
     * decided by the app's own rule ([supportsWallpaperDarkText]) on the graded video primary, with
     * neutral sliders too, so the verdict never switches algorithm when a slider moves and never
     * depends on the OS version's `WallpaperColors.fromBitmap` thresholds. The other stored hint bits
     * are kept. Never derived from [VideoSettings.customAccentColor], so a bright Monet accent on a
     * dark video can't flip the clock or status bar icons to black. Without an extracted primary the
     * stored hints are used as-is. Users override via the forced status bar mode.
     *
     * @param settings The authoritative color-source [VideoSettings].
     * @param darkTextHintBit The platform bitmask for dark-text support (`WallpaperColors.HINT_SUPPORTS_DARK_TEXT`).
     * @return The resolved palette, or `null` if neither a custom accent nor an extracted video primary color exists.
     */
    fun resolveWallpaperPalette(
        settings: VideoSettings,
        darkTextHintBit: Int
    ): ResolvedWallpaperPalette? {
        val rawPrimaryInt = settings.primaryColor
        val hasGrading = hasColorGrading(
            brightness = settings.brightness,
            contrast = settings.contrast,
            saturation = settings.saturation,
            temperature = settings.temperature,
            tint = settings.tint,
            hue = settings.hue
        )
        val gradedPrimaryInt = rawPrimaryInt?.let {
            applyColorGrading(
                argb = it,
                brightness = settings.brightness,
                contrast = settings.contrast,
                saturation = settings.saturation,
                temperature = settings.temperature,
                tint = settings.tint,
                hue = settings.hue
            )
        }

        val storedHints = settings.colorHints ?: 0
        val canvasColorHints = if (gradedPrimaryInt != null) {
            val baseHints = storedHints and darkTextHintBit.inv()
            if (supportsWallpaperDarkText(gradedPrimaryInt)) baseHints or darkTextHintBit else baseHints
        } else {
            storedHints
        }

        val customAccentInt = settings.customAccentColor
        if (customAccentInt != null) {
            return ResolvedWallpaperPalette(
                primaryArgb = customAccentInt,
                secondaryArgb = null,
                tertiaryArgb = null,
                colorHints = canvasColorHints,
                isCustomAccent = true,
                isGraded = hasGrading
            )
        }

        val primaryColorInt = gradedPrimaryInt ?: return null
        val secondaryColorInt = settings.secondaryColor?.let {
            applyColorGrading(
                argb = it,
                brightness = settings.brightness,
                contrast = settings.contrast,
                saturation = settings.saturation,
                temperature = settings.temperature,
                tint = settings.tint,
                hue = settings.hue
            )
        }
        val tertiaryColorInt = settings.tertiaryColor?.let {
            applyColorGrading(
                argb = it,
                brightness = settings.brightness,
                contrast = settings.contrast,
                saturation = settings.saturation,
                temperature = settings.temperature,
                tint = settings.tint,
                hue = settings.hue
            )
        }

        return ResolvedWallpaperPalette(
            primaryArgb = primaryColorInt,
            secondaryArgb = secondaryColorInt,
            tertiaryArgb = tertiaryColorInt,
            colorHints = canvasColorHints,
            isCustomAccent = false,
            isGraded = hasGrading
        )
    }

    private fun linearizeChannel(c: Float): Float {
        return if (c <= 0.04045f) {
            c / 12.92f
        } else {
            ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        }
    }

    private fun pureHueToRgbFloats(hueDeg: Float): Triple<Float, Float, Float> {
        val h = ((hueDeg % 360.0f) + 360.0f) % 360.0f
        val sector = h / 60.0f
        val x = 1.0f - abs((sector % 2.0f) - 1.0f)
        return when {
            sector < 1.0f -> Triple(1.0f, x, 0.0f)
            sector < 2.0f -> Triple(x, 1.0f, 0.0f)
            sector < 3.0f -> Triple(0.0f, 1.0f, x)
            sector < 4.0f -> Triple(0.0f, x, 1.0f)
            sector < 5.0f -> Triple(x, 0.0f, 1.0f)
            else -> Triple(1.0f, 0.0f, x)
        }
    }
}
