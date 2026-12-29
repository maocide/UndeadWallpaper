// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RenderShadersTest {

    @Test
    fun testCreateColorFilter_identityReturnsNull() {
        // Identity values (1.0, 1.0, 1.0) must bypass allocations and return null
        val filter = RenderShaders.createColorFilter(
            brightness = 1.0f,
            contrast = 1.0f,
            saturation = 1.0f,
            temperature = 0.0f,
            tint = 0.0f,
            hue = 0.0f
        )
        assertNull(filter)
    }

    @Test
    fun testCreateColorFilter_withinToleranceReturnsNull() {
        // Values within ColorMathHelper.hasColorGrading's tolerance (1e-4, hue 1e-3 deg) must also return null
        val filter = RenderShaders.createColorFilter(
            brightness = 1.00005f,
            contrast = 0.99995f,
            saturation = 1.0f,
            temperature = 0.00005f,
            tint = -0.00005f,
            hue = 0.0005f
        )
        assertNull(filter)
    }

    @Test
    fun testShaders_useUnifiedColorMatrixAndOffsetParity() {
        val shaderOes = RenderShaders.FRAGMENT_SHADER_OES
        org.junit.Assert.assertTrue(shaderOes.contains("uniform samplerExternalOES sTexture;"))
        org.junit.Assert.assertTrue(shaderOes.contains("uniform mat3 uColorMatrix;"))
        org.junit.Assert.assertTrue(shaderOes.contains("uniform vec3 uColorOffset;"))
        org.junit.Assert.assertTrue(shaderOes.contains("uColorMatrix * color.rgb + uColorOffset"))

        val shader2D = RenderShaders.FRAGMENT_SHADER_2D_GRADED
        org.junit.Assert.assertTrue(shader2D.contains("uniform sampler2D uTexture;"))
        org.junit.Assert.assertFalse(shader2D.contains("samplerExternalOES"))
        org.junit.Assert.assertTrue(shader2D.contains("uniform mat3 uColorMatrix;"))
        org.junit.Assert.assertTrue(shader2D.contains("uniform vec3 uColorOffset;"))
        org.junit.Assert.assertTrue(shader2D.contains("uColorMatrix * color.rgb + uColorOffset"))
    }
}

