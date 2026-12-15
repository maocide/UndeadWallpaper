package org.maocide.undeadwallpaper.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maocide.undeadwallpaper.kinetic.KineticDeltas
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.RenderTransforms
import org.maocide.undeadwallpaper.model.VideoSettings
import kotlin.math.roundToInt

class ColorMathHelperTest {

    @Test
    fun `extractRedGreenBlueFloat and packOpaqueArgb round-trip cleanly`() {
        val color = ColorMathHelper.packOpaqueArgb(255, 128, 0)
        assertEquals(0xFFFF8000.toInt(), color)
        assertEquals(1.0f, ColorMathHelper.extractRedFloat(color), 0.001f)
        assertEquals(128f / 255f, ColorMathHelper.extractGreenFloat(color), 0.001f)
        assertEquals(0.0f, ColorMathHelper.extractBlueFloat(color), 0.001f)
    }

    @Test
    fun `clear-color attenuation collapses bright solid color to pure 0x00 black when attenuated`() {
        val brightMagenta = 0xFFFF00FF.toInt()
        val settings = VideoSettings(
            fileName = "clip.mp4",
            backdropMode = BackdropMode.SOLID_COLOR,
            backdropColor = brightMagenta
        )
        val transforms = RenderTransforms()

        // 1. Nominal calibration: lumaScale = 1.0f, calibrationOffset = 0.0f -> full magenta
        transforms.synthesize(settings, KineticDeltas(), effectiveLumaScale = 1.0f)
        val cleanCal = ColorMathHelper.computeCalibrationAttenuation(0.0f)
        assertEquals(1.0f, transforms.clearR * cleanCal, 0.0001f)
        assertEquals(0.0f, transforms.clearG * cleanCal, 0.0001f)
        assertEquals(1.0f, transforms.clearB * cleanCal, 0.0001f)

        // 2. Zero lumaScale (lumaScale = 0.0f, calibrationOffset = 0.0f)
        transforms.synthesize(settings, KineticDeltas(), effectiveLumaScale = 0.0f)
        assertEquals(0.0f, transforms.clearR * cleanCal, 0.0f)
        assertEquals(0.0f, transforms.clearG * cleanCal, 0.0f)
        assertEquals(0.0f, transforms.clearB * cleanCal, 0.0f)

        // 3. Large calibration offset (lumaScale = 1.0f, calibrationOffset = 20000.0f)
        transforms.synthesize(settings, KineticDeltas(), effectiveLumaScale = 1.0f)
        val offsetCal = ColorMathHelper.computeCalibrationAttenuation(20000.0f)
        val r8Bit = (transforms.clearR * offsetCal * 255.0f).roundToInt()
        val g8Bit = (transforms.clearG * offsetCal * 255.0f).roundToInt()
        val b8Bit = (transforms.clearB * offsetCal * 255.0f).roundToInt()
        assertEquals("Large calibration offset must quantize red channel to 0x00", 0, r8Bit)
        assertEquals("Large calibration offset must quantize green channel to 0x00", 0, g8Bit)
        assertEquals("Large calibration offset must quantize blue channel to 0x00", 0, b8Bit)

        // 4. AMBIENT_BLUR mode always synthesizes zero clear color
        val ambientSettings = settings.copy(backdropMode = BackdropMode.AMBIENT_BLUR)
        transforms.synthesize(ambientSettings, KineticDeltas(), effectiveLumaScale = 1.0f)
        assertEquals(0.0f, transforms.clearR, 0.0f)
        assertEquals(0.0f, transforms.clearG, 0.0f)
        assertEquals(0.0f, transforms.clearB, 0.0f)
    }

    @Test
    fun `3-stop Lightness spectrum maps White top, Pure Hue middle, and Pitch Black bottom`() {
        // Top (y = 0.0) -> Pure White regardless of x
        assertEquals(0xFFFFFFFF.toInt(), ColorMathHelper.spectrumCoordinatesToArgb(0.0f, 0.0f))
        assertEquals(0xFFFFFFFF.toInt(), ColorMathHelper.spectrumCoordinatesToArgb(0.6f, 0.0f))

        // Bottom (y = 1.0) -> Pitch Black regardless of x
        assertEquals(0xFF000000.toInt(), ColorMathHelper.spectrumCoordinatesToArgb(0.0f, 1.0f))
        assertEquals(0xFF000000.toInt(), ColorMathHelper.spectrumCoordinatesToArgb(0.8f, 1.0f))

        // Middle (y = 0.5) -> Pure Hues across horizontal sweep
        assertEquals(0xFFFF0000.toInt(), ColorMathHelper.spectrumCoordinatesToArgb(0.0f, 0.5f))
        assertEquals(0xFF00FF00.toInt(), ColorMathHelper.spectrumCoordinatesToArgb(120f / 360f, 0.5f))
        assertEquals(0xFF0000FF.toInt(), ColorMathHelper.spectrumCoordinatesToArgb(240f / 360f, 0.5f))
    }

    @Test
    fun `spectrumCoordinatesToArgb and argbToSpectrumCoordinates round-trip across the 2D plane`() {
        val sampleCoords = listOf(
            Pair(0.0f, 0.5f),      // Pure Red
            Pair(0.25f, 0.25f),    // Pastel Yellow-Green
            Pair(0.5f, 0.5f),      // Pure Cyan
            Pair(0.75f, 0.75f),    // Deep Violet
            Pair(0.9f, 0.35f)      // Rose Pink
        )

        for ((expectedX, expectedY) in sampleCoords) {
            val argb = ColorMathHelper.spectrumCoordinatesToArgb(expectedX, expectedY)
            val (actualX, actualY) = ColorMathHelper.argbToSpectrumCoordinates(argb)
            assertEquals("Hue xNorm mismatch for ($expectedX, $expectedY)", expectedX, actualX, 0.015f)
            assertEquals("Lightness yNorm mismatch for ($expectedX, $expectedY)", expectedY, actualY, 0.015f)
        }

        // Pure White & Pure Black vertical bounds
        val (_, whiteY) = ColorMathHelper.argbToSpectrumCoordinates(0xFFFFFFFF.toInt())
        assertEquals(0.0f, whiteY, 0.001f)

        val (_, blackY) = ColorMathHelper.argbToSpectrumCoordinates(0xFF000000.toInt())
        assertEquals(1.0f, blackY, 0.001f)
    }

    @Test
    fun `formatHex and parseHexOrNull validate strict 6-character hex strings`() {
        assertEquals("#000000", ColorMathHelper.formatHex(0xFF000000.toInt()))
        assertEquals("#6750A4", ColorMathHelper.formatHex(0xFF6750A4.toInt()))
        assertEquals("#FF00FF", ColorMathHelper.formatHex(0x00FF00FF))

        assertEquals(0xFF6750A4.toInt(), ColorMathHelper.parseHexOrNull("#6750a4"))
        assertEquals(0xFF6750A4.toInt(), ColorMathHelper.parseHexOrNull("  6750A4 "))
        assertEquals(0xFF000000.toInt(), ColorMathHelper.parseHexOrNull("#000000"))

        // Reject incomplete, overlong, or non-hex strings
        assertNull(ColorMathHelper.parseHexOrNull(null))
        assertNull(ColorMathHelper.parseHexOrNull(""))
        assertNull(ColorMathHelper.parseHexOrNull("#"))
        assertNull(ColorMathHelper.parseHexOrNull("#FFF"))
        assertNull(ColorMathHelper.parseHexOrNull("#12345"))
        assertNull(ColorMathHelper.parseHexOrNull("#1234567"))
        assertNull(ColorMathHelper.parseHexOrNull("#GG00FF"))
    }

    @Test
    fun `supportsDarkText and getContrastingStrokeColor switch cleanly between dark and light backgrounds`() {
        assertTrue(ColorMathHelper.supportsDarkText(0xFFFFFFFF.toInt()))
        assertTrue(ColorMathHelper.supportsDarkText(0xFFFFEB3B.toInt())) // Bright yellow
        assertFalse(ColorMathHelper.supportsDarkText(0xFF000000.toInt()))
        assertFalse(ColorMathHelper.supportsDarkText(0xFF1A1125.toInt())) // Deep goth purple

        assertEquals(0xFF000000.toInt(), ColorMathHelper.getContrastingStrokeColor(0xFFFFFFFF.toInt()))
        assertEquals(0xFFFFFFFF.toInt(), ColorMathHelper.getContrastingStrokeColor(0xFF000000.toInt()))
    }

    @Test
    fun `applyColorGrading mirrors RenderShaders Rec709 saturation, contrast, and brightness`() {
        val sampleColor = 0xFFCC3366.toInt()

        // 1. Neutral identity (1, 1, 1) -> exact unchanged color
        assertFalse(ColorMathHelper.hasColorGrading(1.0f, 1.0f, 1.0f))
        assertEquals(sampleColor, ColorMathHelper.applyColorGrading(sampleColor, 1.0f, 1.0f, 1.0f))

        // 2. Full desaturation (saturation = 0.0f) -> equal R=G=B Rec. 709 luma
        assertTrue(ColorMathHelper.hasColorGrading(1.0f, 1.0f, 0.0f))
        val desaturated = ColorMathHelper.applyColorGrading(sampleColor, 1.0f, 1.0f, 0.0f)
        val r = (desaturated ushr 16) and 0xFF
        val g = (desaturated ushr 8) and 0xFF
        val b = desaturated and 0xFF
        assertEquals(r, g)
        assertEquals(g, b)

        // 3. Max brightness (2.0f -> +0.5 offset) clamps bright colors cleanly to pure white
        val boosted = ColorMathHelper.applyColorGrading(0xFF999999.toInt(), 2.0f, 1.0f, 1.0f)
        assertEquals(0xFFFFFFFF.toInt(), boosted)

        // 4. Min brightness (0.0f -> -0.5 offset) clamps dark colors cleanly to pure black
        val dimmed = ColorMathHelper.applyColorGrading(0xFF444444.toInt(), 0.0f, 1.0f, 1.0f)
        assertEquals(0xFF000000.toInt(), dimmed)

        // 5. High contrast pushes above-midgray up and below-midgray down
        val contrasted = ColorMathHelper.applyColorGrading(0xFFC04080.toInt(), 1.0f, 1.5f, 1.0f)
        assertTrue(((contrasted ushr 16) and 0xFF) > 0xC0)
        assertTrue(((contrasted ushr 8) and 0xFF) < 0x40)
    }

    @Test
    fun `resolveWallpaperPalette decouples custom accent luminance from video canvas contrast hints`() {
        val hintDarkText = 1 shl 0 // Matches WallpaperColors.HINT_SUPPORTS_DARK_TEXT
        val hintDarkTheme = 1 shl 1 // Matches WallpaperColors.HINT_SUPPORTS_DARK_THEME

        // 1. Bright custom accent (Miku teal) on a dark video -> keeps dark canvas hints (white clock!)
        val mikuTeal = 0xFF39C5BB.toInt()
        assertTrue(ColorMathHelper.supportsDarkText(mikuTeal))
        val darkVideoWithBrightAccent = VideoSettings(
            fileName = "miku_night.mp4",
            primaryColor = 0xFF101520.toInt(),
            secondaryColor = 0xFF1A2233.toInt(),
            tertiaryColor = 0xFF202A40.toInt(),
            colorHints = hintDarkTheme,
            customAccentColor = mikuTeal
        )
        val resolvedDark = ColorMathHelper.resolveWallpaperPalette(darkVideoWithBrightAccent, hintDarkText)
        assertNotNull(resolvedDark)
        assertEquals(mikuTeal, resolvedDark!!.primaryArgb)
        assertNull(resolvedDark.secondaryArgb)
        assertNull(resolvedDark.tertiaryArgb)
        assertTrue(resolvedDark.isCustomAccent)
        assertFalse(resolvedDark.isGraded)
        assertEquals(hintDarkTheme, resolvedDark.colorHints)
        assertEquals(0, resolvedDark.colorHints and hintDarkText)

        // 2. Dark custom accent on a bright video -> keeps bright canvas hints (dark clock!)
        val deepPurple = 0xFF1A1125.toInt()
        assertFalse(ColorMathHelper.supportsDarkText(deepPurple))
        val brightVideoWithDarkAccent = VideoSettings(
            fileName = "snow_day.mp4",
            primaryColor = 0xFFF0F4F8.toInt(),
            colorHints = hintDarkText,
            customAccentColor = deepPurple
        )
        val resolvedBright = ColorMathHelper.resolveWallpaperPalette(brightVideoWithDarkAccent, hintDarkText)
        assertNotNull(resolvedBright)
        assertEquals(deepPurple, resolvedBright!!.primaryArgb)
        assertEquals(hintDarkText, resolvedBright.colorHints)

        // 3. Nudging contrast on a mid-tone video must NOT prematurely flip status bar to dark text,
        //    while genuinely bright graded video (> 0.65 luminance) updates canvas hints even with custom accent.
        val midToneContrasted = VideoSettings(
            fileName = "midtone.mp4",
            primaryColor = 0xFF808890.toInt(), // ~0.24 linear luminance (> 0.179 swatch crossover, < 0.65 wallpaper threshold)
            colorHints = hintDarkTheme,
            contrast = 1.15f
        )
        val resolvedMidTone = ColorMathHelper.resolveWallpaperPalette(midToneContrasted, hintDarkText)
        assertNotNull(resolvedMidTone)
        assertEquals(0, resolvedMidTone!!.colorHints and hintDarkText)

        val brightenedCanvas = darkVideoWithBrightAccent.copy(
            primaryColor = 0xFF8090A0.toInt(),
            brightness = 2.0f // Pushes primary to ~0xD0E0F0 (> 0.65 linear luminance)
        )
        val resolvedBrightened = ColorMathHelper.resolveWallpaperPalette(brightenedCanvas, hintDarkText)
        assertNotNull(resolvedBrightened)
        assertEquals(mikuTeal, resolvedBrightened!!.primaryArgb)
        assertTrue(resolvedBrightened.isGraded)
        assertEquals(hintDarkTheme or hintDarkText, resolvedBrightened.colorHints)

        // 4. Auto mode (customAccentColor == null) returns full 3-color palette and returns null if unextracted
        val autoSettings = darkVideoWithBrightAccent.copy(customAccentColor = null)
        val resolvedAuto = ColorMathHelper.resolveWallpaperPalette(autoSettings, hintDarkText)
        assertNotNull(resolvedAuto)
        assertFalse(resolvedAuto!!.isCustomAccent)
        assertEquals(0xFF101520.toInt(), resolvedAuto.primaryArgb)
        assertEquals(0xFF1A2233.toInt(), resolvedAuto.secondaryArgb)
        assertEquals(0xFF202A40.toInt(), resolvedAuto.tertiaryArgb)
        assertEquals(hintDarkTheme, resolvedAuto.colorHints)

        assertNull(ColorMathHelper.resolveWallpaperPalette(VideoSettings("empty.mp4"), hintDarkText))
    }

    @Test
    fun `1D hue bar sweep at yNorm 0_5 produces pure spectral hues monotonically`() {
        val expectedStops = listOf(
            0.0f to 0xFFFF0000.toInt(),         // 0° Red
            (1f / 6f) to 0xFFFFFF00.toInt(),    // 60° Yellow
            (2f / 6f) to 0xFF00FF00.toInt(),    // 120° Green
            (3f / 6f) to 0xFF00FFFF.toInt(),    // 180° Cyan
            (4f / 6f) to 0xFF0000FF.toInt(),    // 240° Blue
            (5f / 6f) to 0xFFFF00FF.toInt(),    // 300° Magenta
            1.0f to 0xFFFF0000.toInt()          // 360° Red wrap
        )

        for ((xNorm, expectedArgb) in expectedStops) {
            val actual = ColorMathHelper.spectrumCoordinatesToArgb(xNorm, 0.5f)
            assertEquals("Hue stop mismatch at xNorm=$xNorm", expectedArgb, actual)
        }

        // Monotonic round-trip across interior samples (excluding 0.0/1.0 wrap)
        var prevX = -1f
        for (step in 1..35) {
            val x = step / 36f
            val argb = ColorMathHelper.spectrumCoordinatesToArgb(x, 0.5f)
            val (roundTripX, roundTripY) = ColorMathHelper.argbToSpectrumCoordinates(argb)
            assertTrue("Expected monotonic Hue X at step=$step ($roundTripX > $prevX)", roundTripX > prevX)
            assertEquals(x, roundTripX, 0.01f)
            assertEquals(0.5f, roundTripY, 0.01f)
            prevX = roundTripX
        }
    }

    @Test
    fun `argbToSpectrumCoordinates handles achromatic monochrome seeds without NaN`() {
        val achromatic = listOf(
            0xFF000000.toInt(), // Pitch black
            0xFF808080.toInt(), // Mid gray (monochrome Monet seed)
            0xFFFFFFFF.toInt()  // Pure white
        )

        for (color in achromatic) {
            val (nx, ny) = ColorMathHelper.argbToSpectrumCoordinates(color)
            assertFalse("nx must not be NaN for $color", nx.isNaN())
            assertFalse("ny must not be NaN for $color", ny.isNaN())
            assertTrue("nx in [0,1] for $color", nx in 0f..1f)
            assertTrue("ny in [0,1] for $color", ny in 0f..1f)
        }
    }
}
