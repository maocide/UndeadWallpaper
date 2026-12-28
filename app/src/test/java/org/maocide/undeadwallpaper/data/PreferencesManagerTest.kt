// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.maocide.undeadwallpaper.model.VideoSettings

class PreferencesManagerTest {

    private val verifiedPlaylist = listOf(
        VideoSettings(fileName = "video_1111.mp4"),
        VideoSettings(fileName = "my clip.mp4")
    )

    @Test
    fun `resolveVerifiedAnchorFileName accepts valid file URI present in verified playlist`() {
        val uri = "file:///storage/emulated/0/Android/data/org.maocide.undeadwallpaper/files/Movies/videos/video_1111.mp4"
        assertEquals(
            "video_1111.mp4",
            PreferencesManager.resolveVerifiedAnchorFileName(uri, verifiedPlaylist)
        )
    }

    @Test
    fun `resolveVerifiedAnchorFileName decodes percent-encoded filenames in verified playlist`() {
        val uri = "file:///storage/emulated/0/Android/data/org.maocide.undeadwallpaper/files/Movies/videos/my%20clip.mp4"
        assertEquals(
            "my clip.mp4",
            PreferencesManager.resolveVerifiedAnchorFileName(uri, verifiedPlaylist)
        )
    }

    @Test
    fun `resolveVerifiedAnchorFileName rejects unlisted external file URIs`() {
        val externalUri = "file:///sdcard/Download/injected.mp4"
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName(externalUri, verifiedPlaylist))
    }

    @Test
    fun `resolveVerifiedAnchorFileName strips external directory so caller rebuilds under videosDir`() {
        val spoofedPathUri = "file:///sdcard/Download/video_1111.mp4"
        assertEquals(
            "video_1111.mp4",
            PreferencesManager.resolveVerifiedAnchorFileName(spoofedPathUri, verifiedPlaylist)
        )
    }

    @Test
    fun `resolveVerifiedAnchorFileName rejects non-file schemes, authorities, traversal, and blank inputs`() {
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName(null, verifiedPlaylist))
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName("", verifiedPlaylist))
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName("null", verifiedPlaylist))
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName("content://media/external/video/video_1111.mp4", verifiedPlaylist))
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName("https://example.com/video_1111.mp4", verifiedPlaylist))
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName("file://remote-host/videos/video_1111.mp4", verifiedPlaylist))
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName("file:///videos/..", verifiedPlaylist))
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName("file:///videos/.", verifiedPlaylist))
        assertNull(PreferencesManager.resolveVerifiedAnchorFileName("file:///videos/video_1111.mp4", emptyList()))
    }
}
