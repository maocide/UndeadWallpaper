// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.utils

import android.content.Context
import android.util.Log
import org.maocide.undeadwallpaper.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A utility class that wraps standard android.util.Log calls and appends them
 * to a local file. This is useful for capturing a sequence of events leading
 * up to a crash.
 */
object FileLogger {

    private const val LOG_FILE_NAME = "undead_wallpaper_log.txt"
    private var logFile: File? = null
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private var isInitialized = false
    private var isLoggingEnabled = false
    private val logExecutor by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "FileLoggerThread")
        }
    }
    private val URI_REGEX = Regex("content://[\\w\\.\\-\\/]+")
    private val STORAGE_REGEX = Regex("/storage/[\\w\\-]+/[\\w\\.\\-\\/]+")

    /**
     * Sets whether file logging should actively write to the file.
     * Strictly no-op in release builds.
     */
    fun setLoggingEnabled(enabled: Boolean) {
        if (!BuildConfig.DEBUG) return
        isLoggingEnabled = enabled
    }

    /**
     * Initializes the logger by setting up the file in the app's internal files directory.
     * Strictly no-op in release builds so zero disk directories or threads are allocated.
     */
    fun init(context: Context) {
        if (!BuildConfig.DEBUG || isInitialized) return

        // Use the filesDir so it's persistent across restarts and not easily cleared by the system
        val logsDir = File(context.filesDir, "logs")
        if (!logsDir.exists()) {
            logsDir.mkdirs()
        }

        logFile = File(logsDir, LOG_FILE_NAME)
        isInitialized = true

        // Log initialization
        i("FileLogger", "Logger initialized at ${logFile?.absolutePath}")
    }

    /**
     * Sanitizes strings to prevent leaking user file structures or sensitive URIs
     * into the log files.
     */
    private fun sanitize(msg: String?): String {
        if (msg == null) return ""
        val truncatedMsg = if (msg.length > 2000) msg.substring(0, 2000) + "... [TRUNCATED]" else msg
        
        if (BuildConfig.DEBUG) {
            return truncatedMsg
        }

        var sanitized = truncatedMsg

        // Example 1: Redact standard content URIs (e.g., content://media/external/video/media/123)
        // Replaces the specific ID/path with [URI_REDACTED]
        sanitized = sanitized.replace(URI_REGEX, "[URI_REDACTED]")

        // Example 2: Redact absolute file paths (e.g., /storage/emulated/0/Movies/my_video.mp4)
        // Keeps the file extension if it exists, so you still know the format failing
        sanitized = sanitized.replace(STORAGE_REGEX) { matchResult ->
            val fullPath = matchResult.value
            val lastDot = fullPath.lastIndexOf('.')
            val lastSlash = fullPath.lastIndexOf('/')
            val extension = if (lastDot > lastSlash && lastDot != -1) fullPath.substring(lastDot) else ""
            "[STORAGE_PATH_REDACTED]$extension"
        }

        return sanitized
    }

    /**
     * Helper method to write a formatted string to the log file.
     */
    private fun writeToFile(level: String, tag: String, cleanMsg: String, cleanTr: String? = null) {
        if (!isInitialized || logFile == null || !isLoggingEnabled) return

        try {
            val timestamp = dateFormat.format(Date())
            val sb = StringBuilder()
            sb.append("[$timestamp] $level/$tag: $cleanMsg\n")

            if (cleanTr != null) {
                sb.append(cleanTr)
                sb.append("\n")
            }

            // Append to the file
            val outputStream = FileOutputStream(logFile, true)
            val writer = OutputStreamWriter(outputStream)
            writer.append(sb.toString())
            writer.close()
        } catch (e: Exception) {
            // Fallback to standard log if file writing fails
            if (BuildConfig.DEBUG) {
                Log.e("FileLogger", "Failed to write to log file", e)
            }
        }
    }

    /**
     * Debug log (debug builds only; stripped by R8 in release)
     */
    fun d(tag: String, msg: String, tr: Throwable? = null) {
        if (!BuildConfig.DEBUG) return
        logExecutor.execute {
            val cleanMsg = sanitize(msg)
            val cleanTr = tr?.let { sanitize(Log.getStackTraceString(it)) }

            if (cleanTr != null) Log.d(tag, "$cleanMsg\n$cleanTr") else Log.d(tag, cleanMsg)
            writeToFile("D", tag, cleanMsg, cleanTr)
        }
    }

    /**
     * Info log (debug builds only; stripped by R8 in release)
     */
    fun i(tag: String, msg: String, tr: Throwable? = null) {
        if (!BuildConfig.DEBUG) return
        logExecutor.execute {
            val cleanMsg = sanitize(msg)
            val cleanTr = tr?.let { sanitize(Log.getStackTraceString(it)) }

            if (cleanTr != null) Log.i(tag, "$cleanMsg\n$cleanTr") else Log.i(tag, cleanMsg)
            writeToFile("I", tag, cleanMsg, cleanTr)
        }
    }

    /**
     * Warning log (debug builds only; stripped by R8 in release)
     */
    fun w(tag: String, msg: String, tr: Throwable? = null) {
        if (!BuildConfig.DEBUG) return
        logExecutor.execute {
            val cleanMsg = sanitize(msg)
            val cleanTr = tr?.let { sanitize(Log.getStackTraceString(it)) }

            if (cleanTr != null) Log.w(tag, "$cleanMsg\n$cleanTr") else Log.w(tag, cleanMsg)
            writeToFile("W", tag, cleanMsg, cleanTr)
        }
    }

    /**
     * Error log (debug builds only; stripped by R8 in release)
     */
    fun e(tag: String, msg: String, tr: Throwable? = null) {
        if (!BuildConfig.DEBUG) return
        logExecutor.execute {
            val cleanMsg = sanitize(msg)
            val cleanTr = tr?.let { sanitize(Log.getStackTraceString(it)) }

            if (cleanTr != null) Log.e(tag, "$cleanMsg\n$cleanTr") else Log.e(tag, cleanMsg)
            writeToFile("E", tag, cleanMsg, cleanTr)
        }
    }

    /**
     * Returns the current log file (null in release builds).
     */
    fun getLogFile(): File? {
        if (!BuildConfig.DEBUG) return null
        return logFile
    }

    /**
     * Clears the current log file (no-op in release builds).
     */
    fun clearLog() {
        if (!BuildConfig.DEBUG) return
        logExecutor.execute {
            if (logFile?.exists() == true) {
                logFile?.delete()
                logFile?.createNewFile()
                i("FileLogger", "Log file cleared.")
            }
        }
    }
}
