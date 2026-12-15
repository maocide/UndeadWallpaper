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
            saturation = 1.0f
        )
        assertNull(filter)
    }

    @Test
    fun testCreateColorFilter_withinToleranceReturnsNull() {
        // Values within 0.001f of 1.0f must also return null
        val filter = RenderShaders.createColorFilter(
            brightness = 1.0005f,
            contrast = 0.9995f,
            saturation = 1.0f
        )
        assertNull(filter)
    }

    @Test
    fun test2DGradedShader_maintainsGradingAndLumaWeightsParityWithOES() {
        val shader2D = RenderShaders.FRAGMENT_SHADER_2D_GRADED
        org.junit.Assert.assertTrue(shader2D.contains("uniform sampler2D uTexture;"))
        org.junit.Assert.assertFalse(shader2D.contains("samplerExternalOES"))
        org.junit.Assert.assertTrue(shader2D.contains("uniform float uBrightness;"))
        org.junit.Assert.assertTrue(shader2D.contains("uniform float uContrast;"))
        org.junit.Assert.assertTrue(shader2D.contains("uniform float uSaturation;"))
        org.junit.Assert.assertTrue(shader2D.contains("const vec3 lumaWeights = vec3(0.2126, 0.7152, 0.0722);"))
        org.junit.Assert.assertTrue(shader2D.contains("rgb += (uBrightness - 1.0) * 0.5;"))
    }
}

