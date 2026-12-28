// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import java.lang.reflect.Modifier

class VideoSettingsTest {

    companion object {
        /**
         * Exhaustive partition of every field on [VideoSettings].
         * If you add a new property to [VideoSettings], the schema audit test below
         * will fail loudly until you explicitly classify it here and wire
         * [VideoSettings.resetUserCustomizations] accordingly.
         */
        private val PRESERVED_METADATA_FIELDS = setOf(
            "fileName",
            "primaryColor",
            "secondaryColor",
            "tertiaryColor",
            "colorHints",
            "expectedFileSize",
            "displayName",
            "durationMs",
            "width",
            "height",
            "fps",
            "page"
        )

        private val RESETTABLE_USER_FIELDS = setOf(
            "scalingMode",
            "positionX",
            "positionY",
            "zoom",
            "rotation",
            "brightness",
            "contrast",
            "saturation",
            "temperature",
            "tint",
            "hue",
            "flipHorizontal",
            "flipVertical",
            "backdropMode",
            "backdropColor",
            "customAccentColor"
        )
    }

    @Test
    fun `hasSameVisualTransformsAs returns true for same aspect ratio and matching transforms`() {
        val abby = VideoSettings(
            fileName = "abby.mp4",
            width = 768,
            height = 1152,
            zoom = 1.0f,
            scalingMode = ScalingMode.FILL
        )
        val sybil = VideoSettings(
            fileName = "sybil.mp4",
            width = 1600,
            height = 2400,
            zoom = 1.0f,
            scalingMode = ScalingMode.FILL
        )

        assertTrue(abby.hasSameVisualTransformsAs(sybil, isBackdropVisible = true))
    }

    @Test
    fun `hasSameVisualTransformsAs returns false when aspect ratios differ`() {
        val abby = VideoSettings(
            fileName = "abby.mp4",
            width = 768,
            height = 1152,
            zoom = 1.0f,
            scalingMode = ScalingMode.FILL
        )
        val tracer = VideoSettings(
            fileName = "tracer.mp4",
            width = 1332,
            height = 2400,
            zoom = 1.0f,
            scalingMode = ScalingMode.FILL
        )

        assertFalse(abby.hasSameVisualTransformsAs(tracer, isBackdropVisible = true))
    }

    @Test
    fun `hasSameVisualTransformsAs returns false across landscape and portrait orientations`() {
        val portrait = VideoSettings(
            fileName = "portrait.mp4",
            width = 1080,
            height = 1920,
            zoom = 1.0f,
            scalingMode = ScalingMode.FILL
        )
        val landscape = VideoSettings(
            fileName = "landscape.mp4",
            width = 1920,
            height = 1080,
            zoom = 1.0f,
            scalingMode = ScalingMode.FILL
        )

        assertFalse(portrait.hasSameVisualTransformsAs(landscape, isBackdropVisible = true))
    }

    @Test
    fun `hasSameVisualTransformsAs returns false when visual sliders differ`() {
        val base = VideoSettings(
            fileName = "base.mp4",
            width = 1080,
            height = 1920,
            zoom = 1.0f
        )
        val zoomed = base.copy(zoom = 1.4f)
        val rotated = base.copy(rotation = 90f)
        val pannedX = base.copy(positionX = 0.5f)
        val pannedY = base.copy(positionY = -0.2f)
        val flippedH = base.copy(flipHorizontal = true)
        val flippedV = base.copy(flipVertical = true)
        val dimmed = base.copy(brightness = 0.8f)
        val contrasted = base.copy(contrast = 1.25f)
        val desaturated = base.copy(saturation = 0.0f)
        val warmed = base.copy(temperature = 0.5f)
        val tinted = base.copy(tint = -0.4f)
        val hueShifted = base.copy(hue = 90f)
        val fitMode = base.copy(scalingMode = ScalingMode.FIT)

        assertFalse(base.hasSameVisualTransformsAs(zoomed, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(rotated, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(pannedX, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(pannedY, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(flippedH, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(flippedV, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(dimmed, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(contrasted, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(desaturated, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(warmed, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(tinted, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(hueShifted, isBackdropVisible = true))
        assertFalse(base.hasSameVisualTransformsAs(fitMode, isBackdropVisible = true))
    }

    @Test
    fun `VideoSettings schema is exhaustively partitioned between preserved metadata and resettable user fields`() {
        val actualFields = VideoSettings::class.java.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
            .map { it.name }
            .toSet()

        val overlap = PRESERVED_METADATA_FIELDS intersect RESETTABLE_USER_FIELDS
        assertTrue("Fields cannot be both preserved and resettable: $overlap", overlap.isEmpty())

        val classified = PRESERVED_METADATA_FIELDS union RESETTABLE_USER_FIELDS
        val unclassified = actualFields - classified
        val stale = classified - actualFields

        assertTrue(
            "Unclassified VideoSettings fields detected: $unclassified. " +
                "Classify them in VideoSettingsTest and update VideoSettings.resetUserCustomizations()!",
            unclassified.isEmpty()
        )
        assertTrue(
            "Stale fields in VideoSettingsTest partition no longer exist on VideoSettings: $stale",
            stale.isEmpty()
        )
    }

    @Test
    fun `resetUserCustomizations resets all user fields while strictly preserving all metadata`() {
        val customized = VideoSettings(
            fileName = "zombillie.mp4",
            scalingMode = ScalingMode.FIT,
            positionX = 0.75f,
            positionY = -0.45f,
            zoom = 1.6f,
            rotation = 135f,
            brightness = 1.4f,
            contrast = 0.75f,
            saturation = 1.8f,
            temperature = 0.6f,
            tint = -0.35f,
            hue = -120f,
            flipHorizontal = true,
            flipVertical = true,
            backdropMode = BackdropMode.SOLID_COLOR,
            backdropColor = 0xFFFF00FF.toInt(),
            customAccentColor = 0xFF00FFAA.toInt(),
            primaryColor = 0xFF112233.toInt(),
            secondaryColor = 0xFF445566.toInt(),
            tertiaryColor = 0xFF778899.toInt(),
            colorHints = 3,
            expectedFileSize = 9_876_543L,
            displayName = "Zombillie Hero",
            durationMs = 15_200L,
            width = 1080,
            height = 1920,
            fps = 60,
            page = 2
        )

        assertTrue(customized.hasUserCustomizations())

        val reset = customized.resetUserCustomizations()
        val canonicalDefaults = VideoSettings("zombillie.mp4")

        // Every resettable user field must match canonical defaults
        for (fieldName in RESETTABLE_USER_FIELDS) {
            val field = VideoSettings::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
            assertEquals(
                "Resettable field '$fieldName' was not reset to canonical default",
                field.get(canonicalDefaults),
                field.get(reset)
            )
        }

        // Every metadata/identity field must remain bit-for-bit identical
        for (fieldName in PRESERVED_METADATA_FIELDS) {
            val field = VideoSettings::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
            assertEquals(
                "Metadata field '$fieldName' was silently wiped or altered by resetUserCustomizations()",
                field.get(customized),
                field.get(reset)
            )
        }

        assertFalse(reset.hasUserCustomizations())
    }

    @Test
    fun `hasUserCustomizations ignores metadata-only differences`() {
        val metadataOnly = VideoSettings(
            fileName = "clip.mp4",
            primaryColor = 0xFFABCDEF.toInt(),
            secondaryColor = 0xFF123456.toInt(),
            tertiaryColor = 0xFF654321.toInt(),
            colorHints = 1,
            expectedFileSize = 123_456L,
            displayName = "Clip",
            durationMs = 5_000L,
            width = 720,
            height = 1280,
            fps = 30,
            page = 1
        )

        assertFalse(metadataOnly.hasUserCustomizations())
        assertTrue(metadataOnly.copy(zoom = 1.25f).hasUserCustomizations())
        assertTrue(metadataOnly.copy(flipHorizontal = true).hasUserCustomizations())
        assertTrue(metadataOnly.copy(scalingMode = ScalingMode.FIT).hasUserCustomizations())
        assertTrue(metadataOnly.copy(backdropMode = BackdropMode.SOLID_COLOR).hasUserCustomizations())
        assertTrue(metadataOnly.copy(backdropColor = 0xFF123456.toInt()).hasUserCustomizations())
        assertTrue(metadataOnly.copy(customAccentColor = 0xFF654321.toInt()).hasUserCustomizations())
    }

    @Test
    fun `hasSameVisualTransformsAs breaks gapless chunking on backdropMode or solid color mismatch`() {
        val ambientA = VideoSettings(
            fileName = "a.mp4",
            width = 1080,
            height = 1920,
            scalingMode = ScalingMode.FIT,
            backdropMode = BackdropMode.AMBIENT_BLUR,
            backdropColor = 0xFF111111.toInt()
        )
        // Consecutive AMBIENT_BLUR clips remain gapless even if dormant backdropColor differs
        val ambientB = ambientA.copy(
            fileName = "b.mp4",
            backdropColor = 0xFF999999.toInt()
        )
        assertTrue(ambientA.hasSameVisualTransformsAs(ambientB, isBackdropVisible = true))

        // AMBIENT_BLUR vs SOLID_COLOR breaks gapless chunking when backdrop is visible
        val solidBlack = ambientA.copy(
            fileName = "c.mp4",
            backdropMode = BackdropMode.SOLID_COLOR,
            backdropColor = ColorMathHelper.DEFAULT_BACKDROP_COLOR
        )
        assertFalse(ambientA.hasSameVisualTransformsAs(solidBlack, isBackdropVisible = true))
        // ...but stays gapless when viewport is fully occluded (backdrop invisible)!
        assertTrue(ambientA.hasSameVisualTransformsAs(solidBlack, isBackdropVisible = false))

        // Consecutive SOLID_COLOR clips with identical RGB remain gapless
        val solidBlack2 = solidBlack.copy(fileName = "d.mp4")
        assertTrue(solidBlack.hasSameVisualTransformsAs(solidBlack2, isBackdropVisible = true))

        // Consecutive SOLID_COLOR clips with different RGB break gapless chunking when backdrop is visible
        val solidPurple = solidBlack.copy(
            fileName = "e.mp4",
            backdropColor = 0xFF6750A4.toInt()
        )
        assertFalse(solidBlack.hasSameVisualTransformsAs(solidPurple, isBackdropVisible = true))
        // ...but stay gapless when viewport is fully occluded!
        assertTrue(solidBlack.hasSameVisualTransformsAs(solidPurple, isBackdropVisible = false))

        // Material You customAccentColor never affects OpenGL geometry/chunking
        val customAccentClip = solidBlack.copy(
            fileName = "f.mp4",
            customAccentColor = 0xFFFF3366.toInt()
        )
        assertTrue(solidBlack.hasSameVisualTransformsAs(customAccentClip, isBackdropVisible = true))
    }

    @Test
    fun `legacy JSON without Phase 2 theme fields deserializes cleanly to canonical defaults`() {
        val jsonParser = Json { ignoreUnknownKeys = true }
        val legacyJson = """{"fileName":"legacy.mp4","scalingMode":"FIT","zoom":1.2}"""

        val decoded = jsonParser.decodeFromString<VideoSettings>(legacyJson)
        assertEquals("legacy.mp4", decoded.fileName)
        assertEquals(ScalingMode.FIT, decoded.scalingMode)
        assertEquals(1.2f, decoded.zoom, 0.001f)
        assertEquals(BackdropMode.AMBIENT_BLUR, decoded.backdropMode)
        assertEquals(ColorMathHelper.DEFAULT_BACKDROP_COLOR, decoded.backdropColor)
        assertNull(decoded.customAccentColor)
    }
}
