// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import android.graphics.Bitmap
import org.maocide.undeadwallpaper.model.VideoSettings

/** Display size of a clip, already swapped for 90/270 degree rotation. */
class ClipSize(val width: Int, val height: Int)

/**
 * Everything GL needs to draw one clip. One instance is attached to each ExoPlayer media item, and
 * every decoded frame is recorded with the instance it came from (see [FrameClipRing]).
 *
 * Each field holds an immutable value and is replaced as a whole, so GL can compare by reference
 * and never sees a half-written update.
 */
class ClipSpec(
    val uri: String,
    settings: VideoSettings
) {
    /** Replaced by live edits from the settings screen. */
    @Volatile
    var settings: VideoSettings = settings

    /** Size from the stream itself. Null until the decoder opens it; GL uses the saved metadata until then. */
    @Volatile
    var streamSize: ClipSize? = null

    /** Blurred backdrop (~96x96). Null until loaded, or when this clip doesn't need one. */
    @Volatile
    var backdrop: Bitmap? = null
}
