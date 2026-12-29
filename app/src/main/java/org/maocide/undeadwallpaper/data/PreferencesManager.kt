// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.data

import org.maocide.undeadwallpaper.model.PlaybackMode
import org.maocide.undeadwallpaper.model.StartTime
import org.maocide.undeadwallpaper.model.StatusBarColor
import org.maocide.undeadwallpaper.model.KineticEffectType

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import androidx.core.content.edit
import org.maocide.undeadwallpaper.model.VideoSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import android.net.Uri
import org.maocide.undeadwallpaper.utils.FileLogger
import java.io.File

/**
 * Manages SharedPreferences for the application.
 * This class encapsulates the logic for storing and retrieving user preferences.
 *
 * @param context The application context.
 */
class PreferencesManager(private val context: Context, prefsName: String = PREFS_NAME) {

    private val sharedPrefs: SharedPreferences =
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private val jsonParser = Json { ignoreUnknownKeys = true }

    private var cachedPlaylistSettingsString: String? = null
    private var cachedPlaylistSettings: List<VideoSettings>? = null

    private val checksumHelper = ConfigChecksumHelper()

    companion object {
        private const val TAG = "PreferencesManager"
        private const val PREFS_NAME = "DEFAULT"
        private const val KEY_VIDEO_URI = "video_uri"
        private const val KEY_ANCHOR_VIDEO_URI = "anchor_video_uri"
        private const val KEY_LOGGING_ENABLED = "logging_enabled"
        private const val KEY_PLAYBACK_MODE = "playback_mode"

        private const val KEY_STATUSBAR_COLOR = "statusbar_color"

        private const val KEY_START_TIME = "start_time"

        private const val KEY_PLAYLIST_SETTINGS = "playlist_settings"
        private const val KEY_ACTIVE_PAGE = "active_page"

        private const val KEY_PARALLAX_ENABLED = "parallax_enabled"
        private const val KEY_PARALLAX_STRENGTH = "parallax_strength"
        private const val KEY_FLOATING_PREVIEW_ENABLED = "floating_preview_enabled"

        private const val KEY_KINETIC_EFFECT_TYPE = "kinetic_effect_type"
        private const val KEY_KINETIC_INTENSITY = "kinetic_intensity"
        private const val KEY_KINETIC_HAPTICS_ENABLED = "kinetic_haptics_enabled"

        const val KEY_TOMBSTONE_LEAN_ANGLE = "tombstone_lean_angle"
        const val KEY_TOMBSTONE_IS_BROKEN = "tombstone_is_broken"
        const val KEY_TOMBSTONE_MANUAL_TAP_COUNT = "tombstone_manual_tap_count"

        const val KEY_RAW_SCREEN_LONG_SIDE = "raw_screen_long_side"
        const val KEY_RAW_SCREEN_SHORT_SIDE = "raw_screen_short_side"

        /**
         * Extracts the filename from a persisted file:// anchor URI only if it matches an
         * entry in the verified playlist settings. Returns null for missing, malformed,
         * non-file, or unlisted URIs.
         */
        internal fun resolveVerifiedAnchorFileName(
            anchorUri: String?,
            verifiedPlaylist: List<VideoSettings>
        ): String? {
            if (anchorUri.isNullOrBlank() || anchorUri == "null") return null
            if (!anchorUri.startsWith("file://")) return null
            val parsed = try {
                java.net.URI(anchorUri)
            } catch (_: Exception) {
                return null
            }
            if (parsed.scheme != "file" || !parsed.authority.isNullOrEmpty()) return null
            val rawPath = parsed.path ?: return null
            val fileName = rawPath.substringAfterLast('/')
            if (fileName.isBlank() || fileName == "." || fileName == ".." || fileName.contains('\\')) {
                return null
            }
            return fileName.takeIf { name -> verifiedPlaylist.any { it.fileName == name } }
        }

        const val KEY_SEEN_EPOCH_VIDEO_THEME = "seen_epoch_video_theme"
        const val FEATURE_EPOCH_VIDEO_THEME = 1
        const val KEY_SEEN_EPOCH_VIDEO_COLOR = "seen_epoch_video_color"
        const val FEATURE_EPOCH_VIDEO_COLOR = 1
        const val KEY_LAST_VIDEO_SETTINGS_TAB = "last_video_settings_tab"
        const val VIDEO_SETTINGS_TAB_POSITIONING = 0
        const val VIDEO_SETTINGS_TAB_COLOR = 1
        const val VIDEO_SETTINGS_TAB_THEME = 2

        // Transient State for ConfigCRC
        private var transientIsUndead = false

        /**
         * Guards every operation on the checksum keys.
         *
         * Reading or writing them has to be one step. It is process-wide because the engine, the
         * UI and the file manager each hold their own instance over the same preferences file.
         */
        private val sealLock = Any()
    }

    init {
        migrateParallaxSettings()
        migrateIntegritySeal()
    }

    private fun migrateIntegritySeal() {
        synchronized(sealLock) {
            val hasHardwareKey = checksumHelper.hasHardwareKey()
            val storedChecksum = sharedPrefs.getString(ConfigChecksumHelper.KEY_CONFIG_CRC, null)
            val hasChecksum = storedChecksum != null

            when (hasHardwareKey to hasChecksum) {
                false to false -> {
                    // Clean install OR stripped key+seal: never adopt unverified XML keys.
                    // Wipe any unsealed config keys, generate a fresh hardware key, and seal a clean slate.
                    resetCorruptedPrefs()
                }

                true to true -> {
                    // Normal Steady State
                    val playlistJson = sharedPrefs.getString(KEY_PLAYLIST_SETTINGS, null)
                    val activeUri = sharedPrefs.getString(KEY_VIDEO_URI, null)
                    if (!checksumHelper.verifyChecksum(playlistJson, activeUri, storedChecksum)) {
                        FileLogger.e(TAG, "Config checksum mismatch on boot, restoring defaults.")
                        resetCorruptedPrefs()
                    }
                }

                true to false -> {
                    // Unverified migration state
                    FileLogger.e(TAG, "Config checksum missing on migration, resetting state.")
                    resetCorruptedPrefs()
                }

                false to true -> {
                    // Orphaned configuration state
                    FileLogger.e(TAG, "Unrecognized configuration state, restoring defaults.")
                    resetCorruptedPrefs()
                }
            }
        }
    }

    private fun updateSeal() {
        synchronized(sealLock) {
            val playlistJson = sharedPrefs.getString(KEY_PLAYLIST_SETTINGS, null)
            val activeUri = sharedPrefs.getString(KEY_VIDEO_URI, null)
            val checksum = checksumHelper.computeChecksum(playlistJson, activeUri)
            sharedPrefs.edit(commit = true) {
                putString(ConfigChecksumHelper.KEY_CONFIG_CRC, checksum)
            }
        }
    }

    private fun resetCorruptedPrefs() {
        synchronized(sealLock) {
            sharedPrefs.edit(commit = true) {
                remove(KEY_PLAYLIST_SETTINGS)
                remove(KEY_VIDEO_URI)
                remove(KEY_ANCHOR_VIDEO_URI)
                remove(KEY_ACTIVE_PAGE)
                remove(ConfigChecksumHelper.KEY_CONFIG_CRC)
            }
            cachedPlaylistSettingsString = null
            cachedPlaylistSettings = null

            checksumHelper.generateHardwareKey()
            updateSeal()
        }
    }

    private fun migrateParallaxSettings() {
        if (sharedPrefs.contains(KEY_PARALLAX_STRENGTH)) {
            val current = sharedPrefs.getFloat(KEY_PARALLAX_STRENGTH, 0.4f)
            if (current > 1.5f) {
                sharedPrefs.edit { putFloat(KEY_PARALLAX_STRENGTH, 0.4f) }
            }
        }
    }

    /**
     * Getter for playlist video settings implementing a caching to avoid json decoding each call.
     * the cache is updated/invalidated by the save method.
     */
    fun getPlaylistSettings(): List<VideoSettings> {
        synchronized(sealLock) {
            val jsonString = sharedPrefs.getString(KEY_PLAYLIST_SETTINGS, null)
            val activeUri = sharedPrefs.getString(KEY_VIDEO_URI, null)
            val storedChecksum = sharedPrefs.getString(ConfigChecksumHelper.KEY_CONFIG_CRC, null)

            if (!checksumHelper.verifyChecksum(jsonString, activeUri, storedChecksum)) {
                FileLogger.e(TAG, "Playlist checksum mismatch, restoring defaults.")
                resetCorruptedPrefs()
                return emptyList()
            }

            if (jsonString.isNullOrBlank()) {
                cachedPlaylistSettingsString = null
                cachedPlaylistSettings = null
                return emptyList()
            }
            val cachedSettings = cachedPlaylistSettings
            if (jsonString == cachedPlaylistSettingsString && cachedSettings != null) {
                return cachedSettings
            }
            return try {
                val decoded = jsonParser.decodeFromString<List<VideoSettings>>(jsonString)
                cachedPlaylistSettingsString = jsonString
                cachedPlaylistSettings = decoded
                decoded
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    fun savePlaylistSettings(playlist: List<VideoSettings>) {
        synchronized(sealLock) {
            val jsonString = jsonParser.encodeToString(playlist)
            cachedPlaylistSettingsString = jsonString
            cachedPlaylistSettings = playlist
            val activeUri = sharedPrefs.getString(KEY_VIDEO_URI, null)
            val checksum = checksumHelper.computeChecksum(jsonString, activeUri)
            sharedPrefs.edit(commit = true) {
                putString(KEY_PLAYLIST_SETTINGS, jsonString)
                putString(ConfigChecksumHelper.KEY_CONFIG_CRC, checksum)
            }
        }
    }

    fun getActivePage(): Int {
        return sharedPrefs.getInt(KEY_ACTIVE_PAGE, 0)
    }

    fun saveActivePage(page: Int) {
        sharedPrefs.edit { putInt(KEY_ACTIVE_PAGE, page) }
    }

    fun updateVideoSettings(fileName: String, updater: (VideoSettings) -> VideoSettings) {
        synchronized(sealLock) {
            val currentList = getPlaylistSettings().toMutableList()
            val index = currentList.indexOfFirst { it.fileName == fileName }
            if (index != -1) {
                currentList[index] = updater(currentList[index])
            } else {
                currentList.add(updater(VideoSettings(fileName)))
            }
            savePlaylistSettings(currentList)
        }
    }

    fun getVideoSettings(fileName: String): VideoSettings {
        return getPlaylistSettings().find { it.fileName == fileName } ?: VideoSettings(fileName)
    }

    /**
     * Saves the active video URI to SharedPreferences synchronously.
     * Synchronous save ensures that any broadcast listeners fired immediately after
     * will read the correct updated URI rather than racing the async disk write.
     *
     * @param uri The URI of the video to save.
     */
    fun saveActiveVideoUri(uri: String) {
        synchronized(sealLock) {
            if (uri.isBlank() || uri == "null") {
                FileLogger.w(TAG, "Attempted to save invalid URI string: '$uri', ignoring.")
                return
            }
            val playlistJson = sharedPrefs.getString(KEY_PLAYLIST_SETTINGS, null)
            val checksum = checksumHelper.computeChecksum(playlistJson, uri)
            sharedPrefs.edit(commit = true) {
                putString(KEY_VIDEO_URI, uri)
                putString(ConfigChecksumHelper.KEY_CONFIG_CRC, checksum)
            }
        }
    }

    /**
     * Explicitly clears the active and anchor video URIs from SharedPreferences
     * and updates the configuration checksum synchronously.
     */
    fun clearActiveVideoUri() {
        synchronized(sealLock) {
            val playlistJson = sharedPrefs.getString(KEY_PLAYLIST_SETTINGS, null)
            val checksum = checksumHelper.computeChecksum(playlistJson, null)
            sharedPrefs.edit(commit = true) {
                remove(KEY_VIDEO_URI)
                remove(KEY_ANCHOR_VIDEO_URI)
                putString(ConfigChecksumHelper.KEY_CONFIG_CRC, checksum)
            }
        }
    }

    /**
     * Retrieves the active video URI from SharedPreferences.
     *
     * @return The saved video URI, or null if not found.
     */
    fun getActiveVideoUri(): String? {
        synchronized(sealLock) {
            val jsonString = sharedPrefs.getString(KEY_PLAYLIST_SETTINGS, null)
            val activeUri = sharedPrefs.getString(KEY_VIDEO_URI, null)
            val storedChecksum = sharedPrefs.getString(ConfigChecksumHelper.KEY_CONFIG_CRC, null)

            if (!checksumHelper.verifyChecksum(jsonString, activeUri, storedChecksum)) {
                FileLogger.e(TAG, "Active URI checksum mismatch, restoring defaults.")
                resetCorruptedPrefs()
                return sharedPrefs.getString(KEY_VIDEO_URI, null)
            }
            return activeUri?.takeIf { it.isNotBlank() && it != "null" }
        }
    }

    /**
     * Saves the anchor video URI to SharedPreferences.
     * This represents the user-selected video anchor for Material You dynamic theming.
     * Unlike [saveActiveVideoUri], this is NOT modified by automatic playlist advancement.
     */
    fun saveAnchorVideoUri(uri: String) {
        if (uri.isBlank() || uri == "null") {
            FileLogger.w(TAG, "Attempted to save invalid anchor URI string: '$uri', ignoring.")
            return
        }
        sharedPrefs.edit {
            putString(KEY_ANCHOR_VIDEO_URI, uri)
        }
    }

    /**
     * Retrieves the anchor video URI from SharedPreferences, constrained to filenames
     * present in the verified playlist settings and rebuilt under the app's videos
     * directory. Falls back to [getActiveVideoUri] if uninitialized, invalid, or unlisted.
     */
    fun getAnchorVideoUri(): String? {
        val anchorUri = sharedPrefs.getString(KEY_ANCHOR_VIDEO_URI, null)
        val verifiedFileName = resolveVerifiedAnchorFileName(anchorUri, getPlaylistSettings())
        if (verifiedFileName != null) {
            val videosDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "videos")
            return Uri.fromFile(File(videosDir, verifiedFileName)).toString()
        }
        return getActiveVideoUri()
    }

    /**
     * Returns true if [fileName] is the currently pinned UI/theme anchor video
     * (falling back to the active video if no explicit anchor has been stored yet).
     */
    fun isAnchorVideo(fileName: String): Boolean {
        val anchorUri = getAnchorVideoUri() ?: return false
        return Uri.parse(anchorUri).lastPathSegment == fileName
    }

    /**
     * Resolves the authoritative [VideoSettings] source for Material You dynamic theming
     * in a single pass.
     *
     * Prefers the user-pinned anchor video if it carries either a custom accent override
     * or extracted video colors; otherwise falls back to the active playing video.
     */
    fun resolveColorSourceSettings(): VideoSettings? {
        synchronized(sealLock) {
            val playlist = getPlaylistSettings()
            if (playlist.isEmpty()) return null

            val rawAnchor = sharedPrefs.getString(KEY_ANCHOR_VIDEO_URI, null)
                ?.takeIf { it.isNotBlank() && it != "null" }
            val rawActive = sharedPrefs.getString(KEY_VIDEO_URI, null)
                ?.takeIf { it.isNotBlank() && it != "null" }

            val anchorFileName = (rawAnchor ?: rawActive)?.let { Uri.parse(it).lastPathSegment }
            val activeFileName = rawActive?.let { Uri.parse(it).lastPathSegment }

            val anchorSettings = anchorFileName?.let { name -> playlist.find { it.fileName == name } }
            if (anchorSettings != null && (anchorSettings.customAccentColor != null || anchorSettings.primaryColor != null)) {
                return anchorSettings
            }
            return activeFileName?.let { name -> playlist.find { it.fileName == name } }
        }
    }


    /**
     * Gets the current playback mode from SharedPreferences.
     * @return The current playback mode.
     */
    fun getPlaybackMode(): PlaybackMode {
        val storedOrdinal = sharedPrefs.getInt(KEY_PLAYBACK_MODE, PlaybackMode.LOOP.ordinal)
        return PlaybackMode.entries.getOrElse(storedOrdinal) { PlaybackMode.LOOP }
    }

    /**
     * Sets the playback mode in SharedPreferences.
     * @param mode The new playback mode.
     */
    fun setPlaybackMode(mode: PlaybackMode) {
        sharedPrefs.edit {
            putInt(KEY_PLAYBACK_MODE, mode.ordinal)
        }
    }

    /**
     * Saves the start time preference.
     * Default is 0 (Resume), Start is 1 (Restart).
     * Legacy ordinal 2 (Random) falls back automatically to [StartTime.RESUME] in [getStartTime].
     */
    fun saveStartTime(startTime: StartTime) {
        sharedPrefs.edit { putInt(KEY_START_TIME, startTime.ordinal) }
    }

    fun getStartTime(): StartTime {
        val storedOrdinal = sharedPrefs.getInt(KEY_START_TIME, StartTime.RESUME.ordinal)
        return StartTime.entries.getOrElse(storedOrdinal) { StartTime.RESUME }
    }

    /**
     * Saves the status bar color.
     * Default is 0, Light is 1, Dark is 2
     */
    fun saveStatusBarColor(color: StatusBarColor) {
        sharedPrefs.edit { putInt(KEY_STATUSBAR_COLOR, color.ordinal) }
    }

    fun getStatusBarColor(): StatusBarColor {
        val storedOrdinal = sharedPrefs.getInt(KEY_STATUSBAR_COLOR, StatusBarColor.AUTO.ordinal)
        return StatusBarColor.entries.getOrElse(storedOrdinal) { StatusBarColor.AUTO }
    }

    fun saveLoggingEnabled(enabled: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_LOGGING_ENABLED, enabled) }
    }

    fun isLoggingEnabled(): Boolean {
        return sharedPrefs.getBoolean(KEY_LOGGING_ENABLED, false)
    }

    fun setParallaxEnabled(enabled: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_PARALLAX_ENABLED, enabled) }
    }

    fun isParallaxEnabled(): Boolean {
        return sharedPrefs.getBoolean(KEY_PARALLAX_ENABLED, false)
    }

    fun setParallaxStrength(strength: Float) {
        sharedPrefs.edit { putFloat(KEY_PARALLAX_STRENGTH, strength) }
    }

    fun getParallaxStrength(): Float {
        return sharedPrefs.getFloat(KEY_PARALLAX_STRENGTH, 0.4f).coerceIn(0.1f, 1.5f)
    }

    fun setFloatingPreviewEnabled(enabled: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_FLOATING_PREVIEW_ENABLED, enabled) }
    }

    fun isFloatingPreviewEnabled(): Boolean {
        return sharedPrefs.getBoolean(KEY_FLOATING_PREVIEW_ENABLED, true)
    }

    fun setKineticEffectType(type: KineticEffectType) {
        sharedPrefs.edit { putString(KEY_KINETIC_EFFECT_TYPE, type.id) }
    }

    fun getKineticEffectType(): KineticEffectType {
        val raw = sharedPrefs.getString(KEY_KINETIC_EFFECT_TYPE, KineticEffectType.NONE.id)
        return KineticEffectType.fromId(raw)
    }

    fun setKineticIntensity(intensity: Float) {
        sharedPrefs.edit { putFloat(KEY_KINETIC_INTENSITY, intensity.coerceIn(0.5f, 2.0f)) }
    }

    fun getKineticIntensity(): Float {
        return sharedPrefs.getFloat(KEY_KINETIC_INTENSITY, 1.0f).coerceIn(0.5f, 2.0f)
    }

    fun setKineticHapticsEnabled(enabled: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_KINETIC_HAPTICS_ENABLED, enabled) }
    }

    fun isKineticHapticsEnabled(): Boolean {
        return sharedPrefs.getBoolean(KEY_KINETIC_HAPTICS_ENABLED, false)
    }

    fun setUndead(isUndead: Boolean) {
        transientIsUndead = isUndead
    }

    fun isUndead(): Boolean {
        return transientIsUndead
    }

    fun getTombstoneLeanAngle(): Float {
        return sharedPrefs.getFloat(KEY_TOMBSTONE_LEAN_ANGLE, 0f)
    }

    fun isTombstoneBroken(): Boolean {
        return sharedPrefs.getBoolean(KEY_TOMBSTONE_IS_BROKEN, false)
    }

    fun getTombstoneTapCount(): Int {
        return sharedPrefs.getInt(KEY_TOMBSTONE_MANUAL_TAP_COUNT, 0)
    }

    fun saveTombstoneState(angle: Float, isBroken: Boolean, tapCount: Int) {
        sharedPrefs.edit {
            putFloat(KEY_TOMBSTONE_LEAN_ANGLE, angle)
            putBoolean(KEY_TOMBSTONE_IS_BROKEN, isBroken)
            putInt(KEY_TOMBSTONE_MANUAL_TAP_COUNT, tapCount)
        }
    }

    fun saveTombstoneTapCount(tapCount: Int) {
        sharedPrefs.edit { putInt(KEY_TOMBSTONE_MANUAL_TAP_COUNT, tapCount) }
    }

    fun saveRawScreenDimensions(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val longSide = maxOf(width, height)
        val shortSide = minOf(width, height)
        if (getRawScreenLongSide() != longSide || getRawScreenShortSide() != shortSide) {
            sharedPrefs.edit {
                putInt(KEY_RAW_SCREEN_LONG_SIDE, longSide)
                putInt(KEY_RAW_SCREEN_SHORT_SIDE, shortSide)
            }
        }
    }

    fun getRawScreenLongSide(): Int = sharedPrefs.getInt(KEY_RAW_SCREEN_LONG_SIDE, 0)

    fun getRawScreenShortSide(): Int = sharedPrefs.getInt(KEY_RAW_SCREEN_SHORT_SIDE, 0)

    fun getAccordionSeenEpoch(key: String): Int = sharedPrefs.getInt(key, 0)

    fun setAccordionSeenEpoch(key: String, epoch: Int) {
        sharedPrefs.edit { putInt(key, epoch) }
    }

    fun getLastVideoSettingsTab(): Int =
        sharedPrefs.getInt(KEY_LAST_VIDEO_SETTINGS_TAB, VIDEO_SETTINGS_TAB_POSITIONING)

    fun setLastVideoSettingsTab(tabIndex: Int) {
        sharedPrefs.edit { putInt(KEY_LAST_VIDEO_SETTINGS_TAB, tabIndex) }
    }
}

