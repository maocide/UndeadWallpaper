// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.utils

import android.app.WallpaperColors
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import org.maocide.undeadwallpaper.BuildConfig
import kotlin.math.roundToInt

data class VideoMetadata(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Int
)

data class WallpaperColorsData(
    val primaryColor: Int,
    val secondaryColor: Int?,
    val tertiaryColor: Int?,
    val colorHints: Int
)

object MediaAnalyzer {
    private const val TAG = "MediaAnalyzer"

    sealed class VideoValidationResult {
        object Valid : VideoValidationResult()
        object DimensionsExceeded : VideoValidationResult()
        object UnsupportedHardwareFormat : VideoValidationResult()
        object NotAVideo : VideoValidationResult()
    }

    internal data class ProfileLevelEntry(
        val profile: Int,
        val level: Int
    )

    internal data class DecoderCapabilitySnapshot(
        val name: String,
        val isHardwareAccelerated: Boolean,
        val supportsSize: Boolean,
        val supportsSizeAndRate: Boolean,
        val supportsProfileLevel: Boolean
    )

    // Upper budget for software-only fallback decoders (1080p @ 30fps).
    // Allows small odd-dimension alignment fallbacks and modest SW-only codecs (e.g. small AV1/VP8)
    // while blocking heavy HD+/upscaled clips that would stall or drop frames on CPU decode.
    private const val SOFTWARE_DECODER_MAX_PIXELS = 1920L * 1080L
    private const val SOFTWARE_DECODER_MAX_PIXELS_PER_SEC = 1920L * 1080L * 30L
    private const val MAX_PLAUSIBLE_FPS = 240.0
    private const val HEVC_HIGH_TIER_MASK = 0x2AAAAAAA

    // Dedicated isolated thread to prevent deadlocked decoders from exhausting the IO pool
    private var executorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "MediaAnalyzerThread")
    }
    private var isolatedDispatcher = executorService.asCoroutineDispatcher()

    @Synchronized
    private fun getSafeDispatcher() = isolatedDispatcher

    @Synchronized
    private fun resetDispatcher() {
        try {
            executorService.shutdownNow()
        } catch (_: Exception) {
            // Ignore shutdown errors
        }
        FileLogger.w(TAG, "Spinning up new isolated thread executor.")
        executorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MediaAnalyzerThread")
        }
        isolatedDispatcher = executorService.asCoroutineDispatcher()
    }

    /**
     * Determines whether the given byte array begins with unambiguous magic bytes
     * characteristic of static image formats (JPEG, PNG, GIF, BMP, TIFF, WebP).
     *
     * @param bytes Initial bytes of the file (recommended at least 16 bytes).
     * @return True if identified as a static image format, false otherwise.
     */
    fun isStaticImageHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 3) return false

        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return true
        }

        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() && bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) {
            return true
        }

        // GIF: GIF87a or GIF89a
        if (bytes.size >= 6 &&
            bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() &&
            bytes[3] == 0x38.toByte() && (bytes[4] == 0x37.toByte() || bytes[4] == 0x39.toByte()) &&
            bytes[5] == 0x61.toByte()
        ) {
            return true
        }

        // BMP: 42 4D ('BM') with 4 zero bytes in reserved field at offset 6..9
        if (bytes.size >= 10 &&
            bytes[0] == 0x42.toByte() && bytes[1] == 0x4D.toByte() &&
            bytes[6] == 0.toByte() && bytes[7] == 0.toByte() &&
            bytes[8] == 0.toByte() && bytes[9] == 0.toByte()
        ) {
            return true
        }

        // TIFF: 49 49 2A 00 (Little-endian) or 4D 4D 00 2A (Big-endian)
        if (bytes.size >= 4) {
            if (bytes[0] == 0x49.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x2A.toByte() && bytes[3] == 0x00.toByte()) return true
            if (bytes[0] == 0x4D.toByte() && bytes[1] == 0x4D.toByte() && bytes[2] == 0x00.toByte() && bytes[3] == 0x2A.toByte()) return true
        }

        // WebP: RIFF....WEBP (bytes 0..3 = 'RIFF', bytes 8..11 = 'WEBP')
        if (bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() && bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        ) {
            return true
        }

        return false
    }

    /**
     * Normalizes strict subset profiles to their parent profile so compliant streams are never
     * falsely rejected when a codec advertises only the parent profile.
     */
    private fun normalizeProfile(mime: String, profile: Int): Int {
        return when {
            mime.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) -> when (profile) {
                MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline ->
                    MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline
                MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh ->
                    MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                else -> profile
            }
            mime.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) -> when (profile) {
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMainStill ->
                    MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
                else -> profile
            }
            else -> profile
        }
    }

    /**
     * Checks whether a single decoder's advertised [profileLevels] supports the stream's
     * [streamProfile] and optional [streamLevel].
     *
     * Intentionally fail-open when container or codec profile metadata is missing/undeterminable
     * (null or <= 0 profile, or empty codec profileLevels) to prevent false rejections on quirky muxers.
     */
    internal fun isProfileLevelSupported(
        mime: String,
        streamProfile: Int?,
        streamLevel: Int?,
        profileLevels: List<ProfileLevelEntry>
    ): Boolean {
        if (streamProfile == null || streamProfile <= 0 || profileLevels.isEmpty()) return true

        val normalizedStreamProfile = normalizeProfile(mime, streamProfile)
        val isVp8 = mime.equals(MediaFormat.MIMETYPE_VIDEO_VP8, ignoreCase = true)
        val isHevc = mime.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)
        val checkLevel = !isVp8 && streamLevel != null && streamLevel > 0
        val streamIsHevcHighTier = isHevc && checkLevel && (streamLevel!! and HEVC_HIGH_TIER_MASK) != 0

        return profileLevels.any { entry ->
            if (normalizeProfile(mime, entry.profile) != normalizedStreamProfile) return@any false
            if (!checkLevel || entry.level <= 0) return@any true

            if (streamIsHevcHighTier) {
                (entry.level and HEVC_HIGH_TIER_MASK) != 0 && entry.level >= streamLevel!!
            } else {
                entry.level >= streamLevel!!
            }
        }
    }

    /**
     * Evaluates whether a video stream with the given coded dimensions and optional frame rate
     * can be decoded reliably by the device's available non-secure decoders.
     *
     * Rules:
     * 1. If any hardware-accelerated decoder supports both size/rate and profile/level -> supported.
     * 2. Otherwise, if a software decoder supports both size/rate and profile/level AND the stream
     *    stays within the software decode budget (<= 1080p @ 30fps) -> supported (preserves
     *    fallback for small odd-dimension clips and lightweight SW-only codecs).
     * 3. Otherwise -> unsupported.
     */
    internal fun isStreamSupportedByDecoders(
        codedWidth: Int,
        codedHeight: Int,
        frameRate: Double?,
        decoders: List<DecoderCapabilitySnapshot>
    ): Boolean {
        if (codedWidth <= 0 || codedHeight <= 0 || decoders.isEmpty()) return false

        val hasSupportedHardwareDecoder = decoders.any {
            it.isHardwareAccelerated && it.supportsSizeAndRate && it.supportsProfileLevel
        }
        if (hasSupportedHardwareDecoder) return true

        val hasSupportedSoftwareDecoder = decoders.any {
            !it.isHardwareAccelerated && it.supportsSizeAndRate && it.supportsProfileLevel
        }
        if (!hasSupportedSoftwareDecoder) return false

        val pixelCount = codedWidth.toLong() * codedHeight.toLong()
        return if (frameRate != null && frameRate > 0.0) {
            (pixelCount.toDouble() * frameRate) <= SOFTWARE_DECODER_MAX_PIXELS_PER_SEC.toDouble()
        } else {
            pixelCount <= SOFTWARE_DECODER_MAX_PIXELS
        }
    }

    /**
     * Safely reads an integer metadata key from [MediaFormat], returning null if absent or non-positive.
     */
    private fun readPositiveInt(format: MediaFormat, key: String): Int? {
        if (!format.containsKey(key)) return null
        if (format.getValueTypeForKey(key) != MediaFormat.TYPE_INTEGER) return null
        return format.getInteger(key).takeIf { it > 0 }
    }

    /**
     * Safely reads [MediaFormat.KEY_FRAME_RATE] whether stored as an integer or float.
     */
    private fun readFrameRate(format: MediaFormat): Double? {
        if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) return null
        val raw = when (format.getValueTypeForKey(MediaFormat.KEY_FRAME_RATE)) {
            MediaFormat.TYPE_INTEGER -> format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble()
            MediaFormat.TYPE_FLOAT -> format.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble()
            else -> null
        }
        return raw?.takeIf { it in 1.0..MAX_PLAUSIBLE_FPS }
    }

    /**
     * Queries Android's [MediaCodecList] for all regular, non-secure video decoders matching [mime]
     * and checks coded size, frame rate, and profile/level against each decoder's capabilities.
     */
    private fun queryDeviceDecoders(
        mime: String,
        codedWidth: Int,
        codedHeight: Int,
        frameRate: Double?,
        profile: Int?,
        level: Int?
    ): List<DecoderCapabilitySnapshot> {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val snapshots = mutableListOf<DecoderCapabilitySnapshot>()

        for (codecInfo in codecList.codecInfos) {
            if (codecInfo.isEncoder) continue
            if (codecInfo.name.endsWith(".secure", ignoreCase = true)) continue
            if (!codecInfo.supportedTypes.any { it.equals(mime, ignoreCase = true) }) continue

            val caps = codecInfo.getCapabilitiesForType(mime)
            if (caps.isFeatureRequired(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)) continue
            val videoCaps = caps.videoCapabilities ?: continue

            val supportsSize = videoCaps.isSizeSupported(codedWidth, codedHeight)
            val supportsSizeAndRate = if (frameRate != null && frameRate > 0.0) {
                videoCaps.areSizeAndRateSupported(codedWidth, codedHeight, frameRate)
            } else {
                supportsSize
            }
            val profileLevels = caps.profileLevels?.map {
                ProfileLevelEntry(profile = it.profile, level = it.level)
            } ?: emptyList()
            val supportsProfileLevel = isProfileLevelSupported(mime, profile, level, profileLevels)

            snapshots.add(
                DecoderCapabilitySnapshot(
                    name = codecInfo.name,
                    isHardwareAccelerated = codecInfo.isHardwareAccelerated,
                    supportsSize = supportsSize,
                    supportsSizeAndRate = supportsSizeAndRate,
                    supportsProfileLevel = supportsProfileLevel
                )
            )
        }
        return snapshots
    }

    /**
     * Validates that the media URI corresponds to a playable video stream, conforms to pixel limits,
     * and is supported by this device's video decoders.
     * Rejects static images, non-video audio, containers missing visual tracks, and streams whose
     * coded dimensions/frame rate exceed local decoder capabilities.
     *
     * @param maxPixels The maximum allowed pixel count (default 12M pixels, ~4K UHD).
     * @return [VideoValidationResult] indicating Valid, DimensionsExceeded, UnsupportedHardwareFormat, or NotAVideo.
     */
    suspend fun validateVideoMedia(
        context: Context,
        uri: Uri,
        maxPixels: Int = 12_000_000
    ): VideoValidationResult {
        val result = withTimeoutOrNull(5000L) {
            withContext(getSafeDispatcher()) {
                var videoMime: String? = null
                var codedWidth = 0
                var codedHeight = 0
                var frameRate: Double? = null
                var videoProfile: Int? = null
                var videoLevel: Int? = null
                var durationMs = 0L
                var hasVideoTrack = false

                // Pass 1: Extract raw coded track parameters via MediaExtractor (header-only, no decode)
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(context, uri, null)
                    for (i in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(i)
                        val mime = format.getString(MediaFormat.KEY_MIME)
                        if (mime?.startsWith("video/") == true) {
                            hasVideoTrack = true
                            videoMime = mime
                            if (format.containsKey(MediaFormat.KEY_WIDTH)) {
                                codedWidth = format.getInteger(MediaFormat.KEY_WIDTH)
                            }
                            if (format.containsKey(MediaFormat.KEY_HEIGHT)) {
                                codedHeight = format.getInteger(MediaFormat.KEY_HEIGHT)
                            }
                            frameRate = readFrameRate(format)
                            videoProfile = readPositiveInt(format, MediaFormat.KEY_PROFILE)
                            videoLevel = readPositiveInt(format, MediaFormat.KEY_LEVEL)
                            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                                durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                            }
                            break
                        }
                    }
                } catch (e: Exception) {
                    if (BuildConfig.DEBUG) {
                        FileLogger.w(TAG, "MediaExtractor probe failed for $uri, trying MediaMetadataRetriever", e)
                    }
                } finally {
                    try {
                        extractor.release()
                    } catch (_: Exception) {}
                }

                // Pass 2: Complement missing dimensions, duration, or FPS via MediaMetadataRetriever
                if (!hasVideoTrack || codedWidth <= 0 || codedHeight <= 0 || frameRate == null) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)

                        val hasVideoStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                        val rWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                            ?.toIntOrNull() ?: 0
                        val rHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                            ?.toIntOrNull() ?: 0
                        val rDurationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L

                        if (hasVideoStr == "yes" || (rWidth > 0 && rHeight > 0)) {
                            hasVideoTrack = true
                        }
                        if (codedWidth <= 0 && rWidth > 0) codedWidth = rWidth
                        if (codedHeight <= 0 && rHeight > 0) codedHeight = rHeight
                        if (durationMs <= 0L && rDurationMs > 0L) durationMs = rDurationMs

                        if (frameRate == null) {
                            val captureFps = retriever
                                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                                ?.toDoubleOrNull()
                                ?.takeIf { it in 1.0..MAX_PLAUSIBLE_FPS }
                            val derivedFps = if (captureFps == null && durationMs > 0L) {
                                val frameCount = retriever
                                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                                    ?.toLongOrNull() ?: 0L
                                if (frameCount > 0L) {
                                    (frameCount.toDouble() / (durationMs.toDouble() / 1000.0))
                                        .takeIf { it in 1.0..MAX_PLAUSIBLE_FPS }
                                } else {
                                    null
                                }
                            } else {
                                null
                            }
                            frameRate = captureFps ?: derivedFps
                        }
                    } catch (e: Exception) {
                        if (BuildConfig.DEBUG) {
                            FileLogger.w(TAG, "MediaMetadataRetriever probe failed for $uri", e)
                        }
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {}
                    }
                }

                if (!hasVideoTrack || codedWidth <= 0 || codedHeight <= 0) {
                    FileLogger.w(TAG, "Media validation failed: No valid video track found.")
                    return@withContext VideoValidationResult.NotAVideo
                }

                val pixelCount = codedWidth.toLong() * codedHeight.toLong()
                FileLogger.i(
                    TAG,
                    "Video Analysis: ${codedWidth}x${codedHeight} @ ${frameRate?.let { "%.1f".format(it) } ?: "?"}fps " +
                        "(mime=${videoMime ?: "unknown"}, profile=${videoProfile ?: "?"}, level=${videoLevel ?: "?"}, " +
                        "$pixelCount pixels, duration=${durationMs}ms). Max pixels: $maxPixels"
                )

                if (pixelCount >= maxPixels.toLong()) {
                    return@withContext VideoValidationResult.DimensionsExceeded
                }

                // Pass 3: Per-device MediaCodecList capability check (size/rate + profile/level)
                val mime = videoMime
                if (mime != null) {
                    val decoders = queryDeviceDecoders(
                        mime = mime,
                        codedWidth = codedWidth,
                        codedHeight = codedHeight,
                        frameRate = frameRate,
                        profile = videoProfile,
                        level = videoLevel
                    )
                    if (!isStreamSupportedByDecoders(codedWidth, codedHeight, frameRate, decoders)) {
                        FileLogger.w(
                            TAG,
                            "Hardware capability gate rejected stream: mime=$mime ${codedWidth}x${codedHeight} " +
                                "@ ${frameRate?.let { "%.1f".format(it) } ?: "?"}fps " +
                                "(profile=${videoProfile ?: "?"}, level=${videoLevel ?: "?"}, evaluated ${decoders.size} decoders)"
                        )
                        return@withContext VideoValidationResult.UnsupportedHardwareFormat
                    }
                }

                VideoValidationResult.Valid
            }
        }

        if (result == null) {
            FileLogger.e(
                TAG,
                "validateVideoMedia timed out! Deadlocked native thread detected. Resetting dispatcher."
            )
            resetDispatcher()
        }

        return result ?: VideoValidationResult.NotAVideo // strictly fail on timeout
    }

    /**
     * Checks if the video dimensions fall under the specified pixel cap limit.
     * This protects the hardware decoder from extremely large resolutions (like 5K/8K).
     *
     * @param maxPixels The maximum allowed pixel count (default 12M pixels).
     * @return True if valid, False if it strictly exceeds the cap.
     */
    suspend fun validateVideoDimensions(
        context: Context,
        uri: Uri,
        maxPixels: Int = 12_000_000
    ): Boolean = validateVideoMedia(context, uri, maxPixels) is VideoValidationResult.Valid

    /**
     * Retrieves the duration of a video from its URI.
     * @return The duration in milliseconds, or 0L if it cannot be determined.
     */
    suspend fun getVideoDuration(context: Context, uri: Uri): Long {
        val result = withTimeoutOrNull(5000L) {
            withContext(getSafeDispatcher()) {
                var durationMs = 0L
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    val durationString = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    durationMs = durationString?.toLongOrNull() ?: 0L
                } catch (e: Exception) {
                    FileLogger.e(TAG, "Failed to get video duration", e)
                } finally {
                    try {
                        retriever.release()
                    } catch (e: Exception) {}
                }

                if (durationMs == 0L) {
                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(context, uri, null)
                        for (i in 0 until extractor.trackCount) {
                            val format = extractor.getTrackFormat(i)
                            val mime = format.getString(MediaFormat.KEY_MIME)
                            if (mime?.startsWith("video/") == true) {
                                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                                    durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                                }
                                break
                            }
                        }
                    } catch (e: Exception) {
                        FileLogger.e(TAG, "Failed to get video duration via Extractor", e)
                    } finally {
                        try {
                            extractor.release()
                        } catch (e: Exception) {
                            // Ignore release exceptions
                        }
                    }
                }
                durationMs
            }
        }

        if (result == null) {
            FileLogger.e(TAG, "getVideoDuration timed out! Deadlocked native thread detected. Resetting dispatcher.")
            resetDispatcher()
        }

        return result ?: 0L
    }

    /**
     * Extracts duration, width, height, and FPS from a physical file path.
     */
    suspend fun extractVideoMetadata(filePath: String): VideoMetadata {
        val result = withTimeoutOrNull(5000L) {
            withContext(getSafeDispatcher()) {
                var durationMs = 0L
                var width = 0
                var height = 0
                var fps = 0

                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(filePath)
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                    width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: 0
                    height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: 0
                } catch (e: Exception) {
                    FileLogger.e(TAG, "Failed to extract basic metadata via Retriever for $filePath", e)
                } finally {
                    retriever.release()
                }

                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(filePath)
                    for (i in 0 until extractor.trackCount) {
                        val format = extractor.getTrackFormat(i)
                        val mime = format.getString(MediaFormat.KEY_MIME)

                        if (mime?.startsWith("video/") == true) {
                            readFrameRate(format)?.let { fps = it.roundToInt() }
                            if (durationMs == 0L && format.containsKey(MediaFormat.KEY_DURATION)) {
                                durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                            }
                            break
                        }
                    }
                } catch (e: Exception) {
                    FileLogger.e(TAG, "Failed to extract FPS via Extractor for $filePath", e)
                } finally {
                    try {
                        extractor.release()
                    } catch (e: Exception) {
                        // Ignore release exceptions
                    }
                }

                VideoMetadata(durationMs, width, height, fps)
            }
        }

        if (result == null) {
            FileLogger.e(
                TAG,
                "extractVideoMetadata timed out! Deadlocked native thread detected. Resetting dispatcher."
            )
            resetDispatcher()
        }

        return result ?: VideoMetadata(0L, 0, 0, 0)
    }

    /**
     * Extracts Material You WallpaperColors from a full-sized thumbnail.
     * This method safely downscales the thumbnail first for performance.
     */
    fun extractWallpaperColors(thumbnail: Bitmap): WallpaperColorsData? {
        return try {
            // Downscale for performance
            val scaledThumb = Bitmap.createScaledBitmap(thumbnail, 112, 112, true)
            val colors = WallpaperColors.fromBitmap(scaledThumb)

            WallpaperColorsData(
                primaryColor = colors.primaryColor.toArgb(),
                secondaryColor = colors.secondaryColor?.toArgb(),
                tertiaryColor = colors.tertiaryColor?.toArgb(),
                colorHints = colors.colorHints
            )
        } catch (e: Exception) {
            FileLogger.e(TAG, "Failed to extract wallpaper colors from thumbnail", e)
            null
        }
    }
}
