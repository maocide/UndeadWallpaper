package org.maocide.undeadwallpaper.utils

import org.maocide.undeadwallpaper.model.VideoSettings
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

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
     * Normalize clear-color channel.
     */
    fun computeAttenuatedClearChannel(
        channelFloat: Float,
        effectiveLumaScale: Float,
        hardwareCalibrationOffset: Float
    ): Float {
        val clampedChannel = channelFloat.coerceIn(0.0f, 1.0f)
        val clampedLuma = effectiveLumaScale.coerceIn(0.0f, 1.0f)
        val calFactor = computeCalibrationAttenuation(hardwareCalibrationOffset)
        return clampedChannel * clampedLuma * calFactor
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

    private const val WALLPAPER_DARK_TEXT_LUMINANCE_THRESHOLD = 0.65f

    /**
     * Returns true when dark text/icons achieve higher contrast on top of a solid UI swatch [argb]
     * (WCAG relative luminance crossover > 0.179).
     */
    fun supportsDarkText(argb: Int): Boolean {
        return computeRelativeLuminance(argb) > 0.179f
    }

    /**
     * Returns true when a full-screen rendered wallpaper canvas color [argb] is genuinely bright
     * enough to warrant dark system status-bar/lockscreen icons (aligned with AOSP WallpaperColors
     * bright-wallpaper luminance threshold, avoiding premature flips to black UI on mid-tone videos).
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
     * Returns true if any color-grading parameter differs from its neutral identity value (`1.0f`).
     */
    fun hasColorGrading(brightness: Float, contrast: Float, saturation: Float): Boolean {
        return abs(brightness - 1.0f) >= 1e-4f ||
                abs(contrast - 1.0f) >= 1e-4f ||
                abs(saturation - 1.0f) >= 1e-4f
    }

    /**
     * Applies the exact OpenGL fragment shader color-grading equations from `RenderShaders`
     * (Rec. 709 saturation -> mid-gray contrast -> linear brightness offset) to an ARGB integer.
     *
     * Used to keep Material You Auto Palette colors visually synchronized with per-video
     * brightness, contrast, and saturation sliders without re-extracting video frames.
     */
    fun applyColorGrading(
        argb: Int,
        brightness: Float,
        contrast: Float,
        saturation: Float
    ): Int {
        if (!hasColorGrading(brightness, contrast, saturation)) {
            return (0xFF shl 24) or (argb and 0xFFFFFF)
        }

        var r = extractRedFloat(argb)
        var g = extractGreenFloat(argb)
        var b = extractBlueFloat(argb)

        // Rec. 709 Saturation: mix(vec3(luma), rgb, uSaturation)
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        r = luma + (r - luma) * saturation
        g = luma + (g - luma) * saturation
        b = luma + (b - luma) * saturation

        // Mid-gray Contrast: (rgb - 0.5) * uContrast + 0.5
        r = (r - 0.5f) * contrast + 0.5f
        g = (g - 0.5f) * contrast + 0.5f
        b = (b - 0.5f) * contrast + 0.5f

        // Linear Brightness Offset: rgb += (uBrightness - 1.0) * 0.5
        val brightnessOffset = (brightness - 1.0f) * 0.5f
        r = (r + brightnessOffset).coerceIn(0.0f, 1.0f)
        g = (g + brightnessOffset).coerceIn(0.0f, 1.0f)
        b = (b + brightnessOffset).coerceIn(0.0f, 1.0f)

        return packOpaqueArgb(
            r = (r * 255.0f).roundToInt(),
            g = (g * 255.0f).roundToInt(),
            b = (b * 255.0f).roundToInt()
        )
    }

    /**
     * Resolves the Material You palette and canvas contrast hints for [settings].
     *
     * Canvas contrast hints ([darkTextHintBit] / `WallpaperColors.HINT_SUPPORTS_DARK_TEXT`)
     * are ALWAYS derived from the rendered video canvas (including per-video color grading),
     * never from [VideoSettings.customAccentColor], so choosing a bright Monet accent on a
     * dark video never flips the lockscreen clock or status bar icons to unreadable black.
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
            saturation = settings.saturation
        )
        val gradedPrimaryInt = rawPrimaryInt?.let {
            applyColorGrading(it, settings.brightness, settings.contrast, settings.saturation)
        }

        val canvasColorHints = if (hasGrading && gradedPrimaryInt != null) {
            val baseHints = (settings.colorHints ?: 0) and darkTextHintBit.inv()
            if (supportsWallpaperDarkText(gradedPrimaryInt)) {
                baseHints or darkTextHintBit
            } else {
                baseHints
            }
        } else {
            settings.colorHints ?: 0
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
            applyColorGrading(it, settings.brightness, settings.contrast, settings.saturation)
        }
        val tertiaryColorInt = settings.tertiaryColor?.let {
            applyColorGrading(it, settings.brightness, settings.contrast, settings.saturation)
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
