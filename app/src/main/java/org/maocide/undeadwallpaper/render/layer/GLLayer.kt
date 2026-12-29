// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render.layer

/**
 * One drawn pass of a GL renderer, called on the GL thread with a current context.
 *
 * The renderer draws its underlays, then the video quad (not a layer), then its overlays, in the
 * fixed order of its layer arrays. Inputs every layer shares come through [FrameContext]; inputs
 * only one layer needs stay as that layer's own methods.
 */
interface GLLayer {
    /** Whether this layer draws in [frame]. Must not touch GL. */
    fun isActive(frame: FrameContext): Boolean

    /**
     * Draws this layer. May create its GL objects on first use. Ends with [FrameContext.baseProgramId]
     * in use; other bindings are left changed, so the caller rebinds its own state afterwards.
     */
    fun draw(frame: FrameContext)

    /** Deletes whatever GL objects exist. Safe when [draw] never ran. */
    fun release()
}
