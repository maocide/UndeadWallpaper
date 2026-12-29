// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.utils

import android.media.MediaCodecInfo
import android.media.MediaFormat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaAnalyzerTest {

    @Test
    fun `isStaticImageHeader detects JPEG magic bytes`() {
        val jpegApp0 = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01
        )
        assertTrue("JPEG APP0 should be recognized as static image", MediaAnalyzer.isStaticImageHeader(jpegApp0))

        val jpegApp1 = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(),
            0x00, 0x18, 0x45, 0x78, 0x69, 0x66, 0x00, 0x00
        )
        assertTrue("JPEG APP1 (EXIF) should be recognized as static image", MediaAnalyzer.isStaticImageHeader(jpegApp1))
    }

    @Test
    fun `isStaticImageHeader detects PNG magic bytes`() {
        val png = byteArrayOf(
            0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte(),
            0x0D.toByte(), 0x0A.toByte(), 0x1A.toByte(), 0x0A.toByte(),
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
        )
        assertTrue("PNG header should be recognized as static image", MediaAnalyzer.isStaticImageHeader(png))
    }

    @Test
    fun `isStaticImageHeader detects GIF magic bytes`() {
        val gif87 = byteArrayOf(
            'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(),
            '8'.code.toByte(), '7'.code.toByte(), 'a'.code.toByte(),
            0x64, 0x00, 0x64, 0x00
        )
        assertTrue("GIF87a header should be recognized as static image", MediaAnalyzer.isStaticImageHeader(gif87))

        val gif89 = byteArrayOf(
            'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(),
            '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte(),
            0x64, 0x00, 0x64, 0x00
        )
        assertTrue("GIF89a header should be recognized as static image", MediaAnalyzer.isStaticImageHeader(gif89))
    }

    @Test
    fun `isStaticImageHeader detects BMP magic bytes`() {
        val bmp = byteArrayOf(
            0x42.toByte(), 0x4D.toByte(), 0x36, 0x00, 0x0C, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x36, 0x00, 0x00, 0x00
        )
        assertTrue("BMP header should be recognized as static image", MediaAnalyzer.isStaticImageHeader(bmp))
    }

    @Test
    fun `isStaticImageHeader detects TIFF magic bytes`() {
        val tiffLittleEndian = byteArrayOf(0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00)
        assertTrue("TIFF (II) should be recognized as static image", MediaAnalyzer.isStaticImageHeader(tiffLittleEndian))

        val tiffBigEndian = byteArrayOf(0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08)
        assertTrue("TIFF (MM) should be recognized as static image", MediaAnalyzer.isStaticImageHeader(tiffBigEndian))
    }

    @Test
    fun `isStaticImageHeader detects WebP image RIFF chunks`() {
        // RIFF .... WEBP
        val webp = byteArrayOf(
            'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
            0x20, 0x00, 0x00, 0x00,
            'W'.code.toByte(), 'E'.code.toByte(), 'B'.code.toByte(), 'P'.code.toByte(),
            'V'.code.toByte(), 'P'.code.toByte(), '8'.code.toByte(), ' '.code.toByte()
        )
        assertTrue("WebP RIFF chunk should be recognized as static image", MediaAnalyzer.isStaticImageHeader(webp))
    }

    @Test
    fun `isStaticImageHeader NEVER rejects legitimate video containers (Anti-False-Positive Guarantee)`() {
        // MP4 with ftyp box
        val mp4Ftyp = byteArrayOf(
            0x00, 0x00, 0x00, 0x1C,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0x00, 0x00, 0x02, 0x00
        )
        assertFalse("MP4 ftyp container must NEVER be classified as static image", MediaAnalyzer.isStaticImageHeader(mp4Ftyp))

        // MP4 with moov first box (fast-start)
        val mp4Moov = byteArrayOf(
            0x00, 0x00, 0x00, 0x20,
            'm'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 'v'.code.toByte(),
            0x00, 0x00, 0x00, 0x6C,
            'm'.code.toByte(), 'v'.code.toByte(), 'h'.code.toByte(), 'd'.code.toByte()
        )
        assertFalse("MP4 moov container must NEVER be classified as static image", MediaAnalyzer.isStaticImageHeader(mp4Moov))

        // Matroska / WebM video container (EBML ID: 1A 45 DF A3)
        val mkvEbml = byteArrayOf(
            0x1A.toByte(), 0x45.toByte(), 0xDF.toByte(), 0xA3.toByte(),
            0x93.toByte(), 0x42.toByte(), 0x82.toByte(), 0x88.toByte(),
            'm'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 'r'.code.toByte()
        )
        assertFalse("MKV/WebM EBML video container must NEVER be classified as static image", MediaAnalyzer.isStaticImageHeader(mkvEbml))

        // AVI video container (RIFF .... AVI )
        val avi = byteArrayOf(
            'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
            0x00, 0x10, 0x00, 0x00,
            'A'.code.toByte(), 'V'.code.toByte(), 'I'.code.toByte(), ' '.code.toByte(),
            'L'.code.toByte(), 'I'.code.toByte(), 'S'.code.toByte(), 'T'.code.toByte()
        )
        assertFalse("AVI video container (RIFF ... AVI ) must NEVER be classified as static image", MediaAnalyzer.isStaticImageHeader(avi))

        // MPEG-TS container (Sync byte 0x47)
        val mpegTs = byteArrayOf(
            0x47.toByte(), 0x40.toByte(), 0x00.toByte(), 0x10.toByte(),
            0x00, 0x00, 0x01, 0xE0.toByte(),
            0x00, 0x00, 0x80.toByte(), 0x80.toByte(), 0x05
        )
        assertFalse("MPEG-TS video container must NEVER be classified as static image", MediaAnalyzer.isStaticImageHeader(mpegTs))

        // Ogg Theora container (OggS)
        val ogg = byteArrayOf(
            'O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(),
            0x00, 0x02, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
        )
        assertFalse("Ogg container must NEVER be classified as static image", MediaAnalyzer.isStaticImageHeader(ogg))
    }

    @Test
    fun `isStaticImageHeader handles truncated, empty, and arbitrary byte sequences safely`() {
        assertFalse("Empty array should return false", MediaAnalyzer.isStaticImageHeader(ByteArray(0)))
        assertFalse("Single byte should return false", MediaAnalyzer.isStaticImageHeader(byteArrayOf(0xFF.toByte())))
        assertFalse("Two bytes should return false", MediaAnalyzer.isStaticImageHeader(byteArrayOf(0xFF.toByte(), 0xD8.toByte())))

        val randomBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)
        assertFalse("Arbitrary bytes should return false", MediaAnalyzer.isStaticImageHeader(randomBytes))
    }

    @Test
    fun `isStreamSupportedByDecoders rejects upscaled portrait 1600x2400@48 when HW and SW decoders reject it`() {
        val pixel3aDecoders = listOf(
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.qti.avc.decoder",
                isHardwareAccelerated = true,
                supportsSize = false,
                supportsSizeAndRate = false,
                supportsProfileLevel = false
            ),
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.android.avc.decoder",
                isHardwareAccelerated = false,
                supportsSize = false,
                supportsSizeAndRate = false,
                supportsProfileLevel = true
            )
        )
        assertFalse(
            "1600x2400@48 must be rejected when no decoder supports size and rate",
            MediaAnalyzer.isStreamSupportedByDecoders(1600, 2400, 48.0, pixel3aDecoders)
        )
    }

    @Test
    fun `isStreamSupportedByDecoders accepts 1600x2400@48 when a flagship hardware decoder supports it`() {
        val flagshipDecoders = listOf(
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.exynos.h264.decoder",
                isHardwareAccelerated = true,
                supportsSize = true,
                supportsSizeAndRate = true,
                supportsProfileLevel = true
            ),
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.android.avc.decoder",
                isHardwareAccelerated = false,
                supportsSize = false,
                supportsSizeAndRate = false,
                supportsProfileLevel = true
            )
        )
        assertTrue(
            "1600x2400@48 must be allowed on devices whose hardware VPU supports it",
            MediaAnalyzer.isStreamSupportedByDecoders(1600, 2400, 48.0, flagshipDecoders)
        )
    }

    @Test
    fun `isStreamSupportedByDecoders rejects 4K30 High 5_1 when HW size passes but profileLevel fails`() {
        val pixel3a4k30 = listOf(
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.qti.avc.decoder",
                isHardwareAccelerated = true,
                supportsSize = true,
                supportsSizeAndRate = true,
                supportsProfileLevel = false
            ),
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.android.avc.decoder",
                isHardwareAccelerated = false,
                supportsSize = false,
                supportsSizeAndRate = false,
                supportsProfileLevel = true
            )
        )
        assertFalse(
            "4K30 High 5.1 must be rejected when HW fails profile/level and SW fails size/rate",
            MediaAnalyzer.isStreamSupportedByDecoders(3840, 2160, 30.0, pixel3a4k30)
        )
    }

    @Test
    fun `isStreamSupportedByDecoders rejects heavy SW-only fallback exceeding 1080p30 budget`() {
        val permissiveSwOnly = listOf(
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.qti.avc.decoder",
                isHardwareAccelerated = true,
                supportsSize = false,
                supportsSizeAndRate = false,
                supportsProfileLevel = true
            ),
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.android.avc.decoder",
                isHardwareAccelerated = false,
                supportsSize = true,
                supportsSizeAndRate = true,
                supportsProfileLevel = true
            )
        )
        assertFalse(
            "Heavy 1600x2400@48 stream must not fall back to CPU software decode",
            MediaAnalyzer.isStreamSupportedByDecoders(1600, 2400, 48.0, permissiveSwOnly)
        )
        assertFalse(
            "4K60 SW-only stream without HW decoder must be rejected",
            MediaAnalyzer.isStreamSupportedByDecoders(
                3840,
                2160,
                60.0,
                listOf(
                    MediaAnalyzer.DecoderCapabilitySnapshot(
                        name = "c2.android.av1.decoder",
                        isHardwareAccelerated = false,
                        supportsSize = true,
                        supportsSizeAndRate = true,
                        supportsProfileLevel = true
                    )
                )
            )
        )
    }

    @Test
    fun `isStreamSupportedByDecoders allows small odd-dimension alignment fallback and lightweight SW-only clips`() {
        val alignmentFallbackDecoders = listOf(
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.qti.avc.decoder",
                isHardwareAccelerated = true,
                supportsSize = false,
                supportsSizeAndRate = false,
                supportsProfileLevel = true
            ),
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.android.avc.decoder",
                isHardwareAccelerated = false,
                supportsSize = true,
                supportsSizeAndRate = true,
                supportsProfileLevel = true
            )
        )
        assertTrue(
            "Small non-aligned 735x1023@30 clip should still be allowed via SW fallback",
            MediaAnalyzer.isStreamSupportedByDecoders(735, 1023, 30.0, alignmentFallbackDecoders)
        )

        val swOnlyAv1 = listOf(
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.android.av1.decoder",
                isHardwareAccelerated = false,
                supportsSize = true,
                supportsSizeAndRate = true,
                supportsProfileLevel = true
            )
        )
        assertTrue(
            "Lightweight 720x1280@30 AV1 clip should be allowed on SW decoder",
            MediaAnalyzer.isStreamSupportedByDecoders(720, 1280, 30.0, swOnlyAv1)
        )
    }

    @Test
    fun `isStreamSupportedByDecoders handles missing frame rate and empty decoder lists`() {
        val swOnly = listOf(
            MediaAnalyzer.DecoderCapabilitySnapshot(
                name = "c2.android.vp8.decoder",
                isHardwareAccelerated = false,
                supportsSize = true,
                supportsSizeAndRate = true,
                supportsProfileLevel = true
            )
        )
        assertTrue(
            "1080p clip with unknown fps should pass SW pixel budget",
            MediaAnalyzer.isStreamSupportedByDecoders(1080, 1920, null, swOnly)
        )
        assertFalse(
            "Oversized 1600x2400 clip with unknown fps should fail SW pixel budget",
            MediaAnalyzer.isStreamSupportedByDecoders(1600, 2400, null, swOnly)
        )
        assertFalse(
            "Unknown codec with zero matching decoders must be rejected",
            MediaAnalyzer.isStreamSupportedByDecoders(720, 1280, 30.0, emptyList())
        )
    }

    @Test
    fun `isProfileLevelSupported fails open on missing metadata and enforces AVC levels`() {
        val pixel3aAvcLevels = listOf(
            MediaAnalyzer.ProfileLevelEntry(
                MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                MediaCodecInfo.CodecProfileLevel.AVCLevel5
            ),
            MediaAnalyzer.ProfileLevelEntry(
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                MediaCodecInfo.CodecProfileLevel.AVCLevel5
            )
        )

        // Missing profile or empty decoder profileLevels -> fail open
        assertTrue(
            MediaAnalyzer.isProfileLevelSupported(MediaFormat.MIMETYPE_VIDEO_AVC, null, null, pixel3aAvcLevels)
        )
        assertTrue(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                MediaCodecInfo.CodecProfileLevel.AVCLevel51,
                emptyList()
            )
        )

        // 1080p60 High 4.2 -> PASS; 4K30 High 5.1 -> REJECT
        assertTrue(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                MediaCodecInfo.CodecProfileLevel.AVCLevel42,
                pixel3aAvcLevels
            )
        )
        assertFalse(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                MediaCodecInfo.CodecProfileLevel.AVCLevel51,
                pixel3aAvcLevels
            )
        )

        // Subset profile normalization (ConstrainedHigh -> High, ConstrainedBaseline -> Baseline)
        assertTrue(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh,
                MediaCodecInfo.CodecProfileLevel.AVCLevel42,
                pixel3aAvcLevels
            )
        )
        assertTrue(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline,
                null,
                pixel3aAvcLevels
            )
        )

        // High10 / High444 must NOT be normalized to 8-bit High
        assertFalse(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10,
                MediaCodecInfo.CodecProfileLevel.AVCLevel4,
                pixel3aAvcLevels
            )
        )
    }

    @Test
    fun `isProfileLevelSupported handles HEVC Main vs High tiers and VP8 safely`() {
        val hevcMainOnly = listOf(
            MediaAnalyzer.ProfileLevelEntry(
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain,
                MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel5
            )
        )

        // Main Tier 4.1 passes on Main Tier 5.0 decoder
        assertTrue(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_HEVC,
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain,
                MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel41,
                hevcMainOnly
            )
        )
        // MainStill normalizes to Main
        assertTrue(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_HEVC,
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMainStill,
                MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel4,
                hevcMainOnly
            )
        )
        // High Tier 4.1 must NOT pass on a Main-Tier-only 5.0 decoder
        assertFalse(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_HEVC,
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain,
                MediaCodecInfo.CodecProfileLevel.HEVCHighTierLevel41,
                hevcMainOnly
            )
        )
        // VP8 filter versions are not hierarchical levels
        assertTrue(
            MediaAnalyzer.isProfileLevelSupported(
                MediaFormat.MIMETYPE_VIDEO_VP8,
                MediaCodecInfo.CodecProfileLevel.VP8ProfileMain,
                MediaCodecInfo.CodecProfileLevel.VP8Level_Version3,
                listOf(
                    MediaAnalyzer.ProfileLevelEntry(
                        MediaCodecInfo.CodecProfileLevel.VP8ProfileMain,
                        MediaCodecInfo.CodecProfileLevel.VP8Level_Version0
                    )
                )
            )
        )
    }
}
