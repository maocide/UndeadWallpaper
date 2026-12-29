// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render.layer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maocide.undeadwallpaper.utils.ColorMathHelper

class FrameContextColorGradeTest {

    private fun expected(
        brightness: Float,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        tint: Float,
        hue: Float
    ): Pair<FloatArray, FloatArray> {
        val m = FloatArray(9)
        val o = FloatArray(3)
        ColorMathHelper.computeColorGrade(brightness, contrast, saturation, temperature, tint, hue, m, o)
        return m to o
    }

    @Test
    fun `first update always computes, even at neutral settings`() {
        val frame = FrameContext()
        assertTrue(frame.updateColorGrade(1f, 1f, 1f, 0f, 0f, 0f))
        val (m, o) = expected(1f, 1f, 1f, 0f, 0f, 0f)
        assertArrayEquals(m, frame.colorMatrix, 0f)
        assertArrayEquals(o, frame.colorOffset, 0f)
    }

    @Test
    fun `unchanged inputs report no change and leave the matrix as is`() {
        val frame = FrameContext()
        frame.updateColorGrade(1.2f, 0.8f, 1.5f, 0.4f, -0.3f, 45f)
        val before = frame.colorMatrix.copyOf()
        assertFalse(frame.updateColorGrade(1.2f, 0.8f, 1.5f, 0.4f, -0.3f, 45f))
        assertArrayEquals(before, frame.colorMatrix, 0f)
    }

    @Test
    fun `a change in any single input recomputes the grade`() {
        val inputs = listOf(
            floatArrayOf(1.1f, 1f, 1f, 0f, 0f, 0f),
            floatArrayOf(1f, 1.1f, 1f, 0f, 0f, 0f),
            floatArrayOf(1f, 1f, 1.1f, 0f, 0f, 0f),
            floatArrayOf(1f, 1f, 1f, 0.25f, 0f, 0f),
            floatArrayOf(1f, 1f, 1f, 0f, -0.25f, 0f),
            floatArrayOf(1f, 1f, 1f, 0f, 0f, 30f)
        )
        for (v in inputs) {
            val frame = FrameContext()
            frame.updateColorGrade(1f, 1f, 1f, 0f, 0f, 0f)
            assertTrue("b=${v[0]} c=${v[1]} s=${v[2]} t=${v[3]} tint=${v[4]} h=${v[5]}",
                frame.updateColorGrade(v[0], v[1], v[2], v[3], v[4], v[5]))
            val (m, o) = expected(v[0], v[1], v[2], v[3], v[4], v[5])
            assertArrayEquals(m, frame.colorMatrix, 0f)
            assertArrayEquals(o, frame.colorOffset, 0f)
        }
    }
}
