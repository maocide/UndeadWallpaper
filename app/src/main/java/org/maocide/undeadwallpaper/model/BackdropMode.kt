// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.model

import kotlinx.serialization.Serializable

/**
 * Defines how the letterbox/pillarbox canvas behind a video is rendered.
 */
@Serializable
enum class BackdropMode {
    /** Renders the JIT-generated 2-pass Gaussian blurred video frame behind the video quad. */
    AMBIENT_BLUR,

    /** Clears the OpenGL canvas to a user-selected solid RGB color and skips the ambient quad draw. */
    SOLID_COLOR
}
