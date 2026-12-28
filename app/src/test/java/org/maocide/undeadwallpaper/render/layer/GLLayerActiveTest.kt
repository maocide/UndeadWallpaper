// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render.layer

import org.junit.Assert.assertEquals
import org.junit.Test
import org.maocide.undeadwallpaper.model.BackdropMode

/** When each layer draws, as decided from [FrameContext] alone (no GL touched by isActive). */
class GLLayerActiveTest {

    private class FakeContext : android.content.ContextWrapper(null)

    private fun frame(
        backdropMode: BackdropMode,
        isViewportOccluded: Boolean,
        isZeroDecoder: Boolean,
        isPreview: Boolean
    ) = FrameContext().apply {
        this.backdropMode = backdropMode
        this.isViewportOccluded = isViewportOccluded
        this.isZeroDecoder = isZeroDecoder
        this.isPreview = isPreview
    }

    private val modes = BackdropMode.entries
    private val flags = listOf(false, true)

    @Test
    fun ambientBackdrop_drawsOnlyForVisibleAmbientBlur_andNeverUnderTypeB() {
        val layer = AmbientBackdropLayer()
        for (mode in modes) for (occluded in flags) for (zero in flags) for (preview in flags) {
            val expected = mode == BackdropMode.AMBIENT_BLUR && !occluded && !zero
            assertEquals(
                "mode=$mode occluded=$occluded zero=$zero preview=$preview",
                expected,
                layer.isActive(frame(mode, occluded, zero, preview))
            )
        }
    }

    @Test
    fun thanatosisOverlay_drawsExactlyInTypeB() {
        val layer = ThanatosisOverlay(FakeContext())
        for (mode in modes) for (occluded in flags) for (zero in flags) for (preview in flags) {
            assertEquals(zero, layer.isActive(frame(mode, occluded, zero, preview)))
        }
    }

    @Test
    fun previewBadge_drawsExactlyInPreview_includingTypeB() {
        val layer = PreviewBadgeOverlay(FakeContext())
        for (mode in modes) for (occluded in flags) for (zero in flags) for (preview in flags) {
            assertEquals(preview, layer.isActive(frame(mode, occluded, zero, preview)))
        }
    }
}
