// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import org.maocide.undeadwallpaper.kinetic.KineticDeltas
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import org.maocide.undeadwallpaper.model.ScalingMode
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.VideoSettings

/**
 * Consolidated, mutable state snapshot for all visual transforms consumed by GLVideoRenderer.
 * Used with the Triple-Buffer Mailbox pattern to guarantee zero heap allocations in the hot render loop.
 */
class RenderTransforms(
    var scalingMode: ScalingMode = ScalingMode.FILL,
    var translateX: Float = 0.0f,
    var translateY: Float = 0.0f,
    var zoom: Float = 1.0f,
    var rotation: Float = 0.0f,
    var brightness: Float = 1.0f,
    var contrast: Float = 1.0f,
    var saturation: Float = 1.0f,
    var temperature: Float = 0.0f,
    var tint: Float = 0.0f,
    var hue: Float = 0.0f,
    var flipHorizontal: Boolean = false,
    var flipVertical: Boolean = false,
    var parallaxX: Float = 0.0f,
    var backdropMode: BackdropMode = BackdropMode.AMBIENT_BLUR,
    var clearR: Float = 0.0f,
    var clearG: Float = 0.0f,
    var clearB: Float = 0.0f
) {
    /**
     * Synthesizes base video settings, physical kinetic deltas, and display luma scaling
     * directly into this instance without heap allocations.
     */
    fun synthesize(
        settings: VideoSettings,
        deltas: KineticDeltas,
        effectiveLumaScale: Float,
        parallaxX: Float = this.parallaxX
    ): RenderTransforms {
        val lumaOffset = -100.0f * (1.0f - effectiveLumaScale)
        val calculatedBrightness = (settings.brightness * effectiveLumaScale) + lumaOffset
        val finalZoom = (settings.zoom * (1.0f + deltas.deltaZoom)).coerceIn(0.1f, 10.0f)

        val lumaClamped = effectiveLumaScale.coerceIn(0.0f, 1.0f)
        val synthesizedClearR: Float
        val synthesizedClearG: Float
        val synthesizedClearB: Float
        if (settings.backdropMode == BackdropMode.SOLID_COLOR) {
            synthesizedClearR = ColorMathHelper.extractRedFloat(settings.backdropColor) * lumaClamped
            synthesizedClearG = ColorMathHelper.extractGreenFloat(settings.backdropColor) * lumaClamped
            synthesizedClearB = ColorMathHelper.extractBlueFloat(settings.backdropColor) * lumaClamped
        } else {
            synthesizedClearR = 0.0f
            synthesizedClearG = 0.0f
            synthesizedClearB = 0.0f
        }

        return set(
            scalingMode = settings.scalingMode,
            translateX = settings.positionX + deltas.deltaX,
            translateY = settings.positionY + deltas.deltaY,
            zoom = finalZoom,
            rotation = settings.rotation + deltas.deltaRotation,
            brightness = calculatedBrightness + deltas.deltaBrightness,
            contrast = settings.contrast,
            saturation = settings.saturation,
            temperature = settings.temperature,
            tint = settings.tint,
            hue = settings.hue,
            flipHorizontal = settings.flipHorizontal,
            flipVertical = settings.flipVertical,
            parallaxX = parallaxX,
            backdropMode = settings.backdropMode,
            clearR = synthesizedClearR,
            clearG = synthesizedClearG,
            clearB = synthesizedClearB
        )
    }

    /**
     * Synthesizes base geometry and visual attributes directly into this instance without heap allocations.
     */
    fun set(
        scalingMode: ScalingMode,
        translateX: Float,
        translateY: Float,
        zoom: Float,
        rotation: Float,
        brightness: Float,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        tint: Float,
        hue: Float,
        flipHorizontal: Boolean,
        flipVertical: Boolean,
        parallaxX: Float = this.parallaxX,
        backdropMode: BackdropMode,
        clearR: Float,
        clearG: Float,
        clearB: Float
    ): RenderTransforms {
        this.scalingMode = scalingMode
        this.translateX = translateX
        this.translateY = translateY
        this.zoom = zoom
        this.rotation = rotation
        this.brightness = brightness
        this.contrast = contrast
        this.saturation = saturation
        this.temperature = temperature
        this.tint = tint
        this.hue = hue
        this.flipHorizontal = flipHorizontal
        this.flipVertical = flipVertical
        this.parallaxX = parallaxX
        this.backdropMode = backdropMode
        this.clearR = clearR
        this.clearG = clearG
        this.clearB = clearB
        return this
    }

    fun copyFrom(other: RenderTransforms): RenderTransforms {
        this.scalingMode = other.scalingMode
        this.translateX = other.translateX
        this.translateY = other.translateY
        this.zoom = other.zoom
        this.rotation = other.rotation
        this.brightness = other.brightness
        this.contrast = other.contrast
        this.saturation = other.saturation
        this.temperature = other.temperature
        this.tint = other.tint
        this.hue = other.hue
        this.flipHorizontal = other.flipHorizontal
        this.flipVertical = other.flipVertical
        this.parallaxX = other.parallaxX
        this.backdropMode = other.backdropMode
        this.clearR = other.clearR
        this.clearG = other.clearG
        this.clearB = other.clearB
        return this
    }

    fun reset(): RenderTransforms {
        return set(
            scalingMode = ScalingMode.FILL,
            translateX = 0f,
            translateY = 0f,
            zoom = 1f,
            rotation = 0f,
            brightness = 1f,
            contrast = 1f,
            saturation = 1f,
            temperature = 0f,
            tint = 0f,
            hue = 0f,
            flipHorizontal = false,
            flipVertical = false,
            parallaxX = 0f,
            backdropMode = BackdropMode.AMBIENT_BLUR,
            clearR = 0f,
            clearG = 0f,
            clearB = 0f
        )
    }
}
