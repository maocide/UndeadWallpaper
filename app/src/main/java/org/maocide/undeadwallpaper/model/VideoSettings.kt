// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.model

import android.content.Context
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.pow

@Serializable
data class VideoSettings(
    val fileName: String,
    val scalingMode: ScalingMode = ScalingMode.FILL,
    val positionX: Float = 0.0f,
    val positionY: Float = 0.0f,
    val zoom: Float = 1.0f,
    val rotation: Float = 0.0f,
    val brightness: Float = 1.0f,
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    val temperature: Float = 0.0f,
    val tint: Float = 0.0f,
    val hue: Float = 0.0f,
    val primaryColor: Int? = null,
    val secondaryColor: Int? = null,
    val tertiaryColor: Int? = null,
    val colorHints: Int? = null,
    val expectedFileSize: Long? = null,
    val displayName: String? = null,
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val fps: Int? = null,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val page: Int = 0,
    val backdropMode: BackdropMode = BackdropMode.AMBIENT_BLUR,
    val backdropColor: Int = ColorMathHelper.DEFAULT_BACKDROP_COLOR,
    val customAccentColor: Int? = null
) {
    fun getEffectiveDisplayName(): String {
        return displayName ?: fileName
    }

    fun getBreadcrumbText(context: Context): String? {
        val defaultSettings = VideoSettings(fileName)
        val changedLabels = mutableListOf<String>()

        if (scalingMode != defaultSettings.scalingMode) {
            val scalingLabel = when (scalingMode) {
                ScalingMode.FIT -> context.getString(R.string.scaling_mode_fit)
                ScalingMode.STRETCH -> context.getString(R.string.scaling_mode_stretch)
                else -> context.getString(R.string.scaling_mode_fill)
            }
            changedLabels.add(scalingLabel)
        }
        if (zoom != defaultSettings.zoom) {
            changedLabels.add(context.getString(R.string.breadcrumb_zoom))
        }
        if (positionX != defaultSettings.positionX || positionY != defaultSettings.positionY) {
            changedLabels.add(context.getString(R.string.breadcrumb_pan))
        }
        if (rotation != defaultSettings.rotation) {
            changedLabels.add(context.getString(R.string.breadcrumb_rotation))
        }
        if (brightness != defaultSettings.brightness ||
            contrast != defaultSettings.contrast ||
            saturation != defaultSettings.saturation ||
            temperature != defaultSettings.temperature ||
            tint != defaultSettings.tint ||
            hue != defaultSettings.hue
        ) {
            changedLabels.add(context.getString(R.string.breadcrumb_colors))
        }
        if (flipHorizontal != defaultSettings.flipHorizontal || flipVertical != defaultSettings.flipVertical) {
            changedLabels.add("Flipped")
        }
        if (backdropMode != defaultSettings.backdropMode) {
            changedLabels.add(context.getString(R.string.breadcrumb_backdrop))
        }

        if (changedLabels.isEmpty()) {
            return null
        }

        val displayLabels = if (changedLabels.size > 3) {
            val top3 = changedLabels.take(3)
            top3 + context.getString(R.string.breadcrumb_more, changedLabels.size - 3)
        } else {
            changedLabels
        }

        return displayLabels.joinToString(" • ")
    }

    /**
     * Resets all user-editable visual and presentation settings to their canonical defaults
     * while strictly preserving immutable media metadata, extracted Material You colors,
     * display name, expected integrity file size, and playlist page assignment.
     *
     * Using [copy] guarantees that newly added metadata fields are never silently dropped.
     */
    fun resetUserCustomizations(): VideoSettings {
        val defaults = VideoSettings(fileName)
        return copy(
            scalingMode = defaults.scalingMode,
            positionX = defaults.positionX,
            positionY = defaults.positionY,
            zoom = defaults.zoom,
            rotation = defaults.rotation,
            brightness = defaults.brightness,
            contrast = defaults.contrast,
            saturation = defaults.saturation,
            temperature = defaults.temperature,
            tint = defaults.tint,
            hue = defaults.hue,
            flipHorizontal = defaults.flipHorizontal,
            flipVertical = defaults.flipVertical,
            backdropMode = defaults.backdropMode,
            backdropColor = defaults.backdropColor,
            customAccentColor = defaults.customAccentColor
        )
    }

    /**
     * Returns true if at least one user-editable customization differs from canonical defaults.
     * Ignores system-owned metadata, extracted colors, and playlist identity fields.
     */
    fun hasUserCustomizations(): Boolean = this != resetUserCustomizations()

    /**
     * Checks if this video shares the exact same OpenGL visual transforms as another video.
     * This is used to determine if ExoPlayer can gapless-transition between them without
     * a visual snap from the renderer matrix updating.
     *
     * @param isBackdropVisible Explicit occlusion signal from [org.maocide.undeadwallpaper.render.RenderGeometryCalculator.isViewportFullyOccluded].
     *                          When `false` (both clips fully occlude the viewport), differing backdrop modes
     *                          or solid colors are invisible and do not break gapless chunking.
     */
    fun hasSameVisualTransformsAs(other: VideoSettings, isBackdropVisible: Boolean): Boolean {
        val thisW = this.width ?: 0
        val thisH = this.height ?: 0
        val otherW = other.width ?: 0
        val otherH = other.height ?: 0

        // If both videos have valid dimensions, verify their aspect ratios match.
        // Differing aspect ratios require different MVP projection geometry; chunking them
        // gaplessly risks an asynchronous 16ms compositor slip on the transition seam.
        if (thisW > 0 && thisH > 0 && otherW > 0 && otherH > 0) {
            val thisAspect = thisW.toFloat() / thisH.toFloat()
            val otherAspect = otherW.toFloat() / otherH.toFloat()
            if (kotlin.math.abs(thisAspect - otherAspect) > 0.05f) {
                return false
            }
        }

        val sameBackdrop = !isBackdropVisible || (
            this.backdropMode == other.backdropMode &&
                (this.backdropMode != BackdropMode.SOLID_COLOR || this.backdropColor == other.backdropColor)
        )

        return this.scalingMode == other.scalingMode &&
                this.positionX == other.positionX &&
                this.positionY == other.positionY &&
                this.zoom == other.zoom &&
                this.rotation == other.rotation &&
                this.brightness == other.brightness &&
                this.contrast == other.contrast &&
                this.saturation == other.saturation &&
                this.temperature == other.temperature &&
                this.tint == other.tint &&
                this.hue == other.hue &&
                this.flipHorizontal == other.flipHorizontal &&
                this.flipVertical == other.flipVertical &&
                sameBackdrop
    }
}
