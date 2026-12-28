// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.service

import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Abstraction over the underlying [Surface] frame-rate vote sink so [SurfaceFrameRateController]
 * remains decoupled from [android.service.wallpaper.WallpaperService] and fully unit-testable.
 */
interface SurfaceFrameRateTarget {
    fun isSurfaceValid(): Boolean
    fun setFrameRate(frameRate: Float, compatibility: Int)
    fun setPresentationTimeEnabled(enabled: Boolean)
}

/**
 * Coordinates `Surface.setFrameRate(...)` voting for the live wallpaper engine (Main thread only).
 *
 * Source-of-truth priority for steady video playback:
 * 1. Exact bitstream/container track frame rate reported by ExoPlayer for the active clip URI.
 * 2. Stored clip metadata frame rate fallback when the track has not yet reported a valid rate.
 * 3. `0f` (`FRAME_RATE_COMPATIBILITY_DEFAULT`) when unknown, hidden, static, or during interactive
 *    high-refresh bursts (kinetic touch physics or active launcher parallax scrolling).
 *
 * Track and metadata rates are stored separately and tagged by clip URI so out-of-order callbacks
 * can never overwrite an exact float track rate with rounded metadata or leak a stale clip's rate
 * into an unknown-FPS clip.
 */
class SurfaceFrameRateController(
    private val scope: CoroutineScope,
    private val settleDelayMs: Long,
    private val target: SurfaceFrameRateTarget
) {
    private var lastClipUri: String = ""
    private var metadataFrameRate: Float = 0f

    private var trackFrameRateUri: String = ""
    private var trackFrameRate: Float = 0f

    private var isVisible: Boolean = false
    private var isPlayingVideo: Boolean = false
    private var isKineticAnimating: Boolean = false
    private var isParallaxScrolling: Boolean = false

    private var lastParallaxShiftX: Float = Float.NaN
    private var parallaxSettleJob: Job? = null

    private var lastVotedFrameRate: Float = Float.NaN
    private var lastVotedCompatibility: Int = -1
    private var lastPresentationTimeEnabled: Boolean? = null

    val isPresentationTimeEnabled: Boolean
        get() = !isKineticAnimating && !isParallaxScrolling

    fun sync(isVisible: Boolean, isPlayingVideo: Boolean) {
        this.isVisible = isVisible
        this.isPlayingVideo = isPlayingVideo
        applyVote()
    }

    /**
     * Records the active clip URI and its stored metadata FPS fallback.
     * Does not overwrite an exact track frame rate that already arrived for the same [uri].
     */
    fun onClipChanged(uri: String, metadataFps: Float) {
        val sanitizedMetadata = sanitizeFrameRate(metadataFps)
        if (uri != lastClipUri) {
            lastClipUri = uri
            metadataFrameRate = sanitizedMetadata
            if (trackFrameRateUri != uri) {
                trackFrameRateUri = ""
                trackFrameRate = 0f
            }
            applyVote()
        } else if (metadataFrameRate != sanitizedMetadata) {
            metadataFrameRate = sanitizedMetadata
            applyVote()
        }
    }

    /**
     * Records the exact video track frame rate reported by ExoPlayer for [uri].
     * Passing `0f` explicitly signals an unknown (`Format.NO_VALUE`) track rate so stale
     * rates from a previous clip are never carried over.
     */
    fun onTrackFrameRateChanged(uri: String, frameRate: Float) {
        val sanitizedTrack = sanitizeFrameRate(frameRate)
        if (uri.isNotEmpty() && uri != lastClipUri) {
            lastClipUri = uri
            metadataFrameRate = 0f
        }
        trackFrameRateUri = uri
        trackFrameRate = sanitizedTrack
        applyVote()
    }

    /**
     * Clears clip and track frame-rate state (e.g. player release or entering Thanatosis).
     */
    fun onPlaybackCleared() {
        lastClipUri = ""
        metadataFrameRate = 0f
        trackFrameRateUri = ""
        trackFrameRate = 0f
        applyVote()
    }

    fun onKineticActiveChanged(isActive: Boolean) {
        if (isKineticAnimating != isActive) {
            isKineticAnimating = isActive
            applyVote()
        }
    }

    /**
     * Lifts the fixed-source cap while the user is actively swiping across launcher pages,
     * ignoring stationary callbacks, and restores the clip vote after [settleDelayMs].
     */
    fun onParallaxOffset(shiftX: Float) {
        val moved = !lastParallaxShiftX.isNaN() && abs(shiftX - lastParallaxShiftX) > PARALLAX_MOVEMENT_EPSILON
        lastParallaxShiftX = shiftX
        if (!moved) return

        if (!isParallaxScrolling) {
            isParallaxScrolling = true
            applyVote()
        }
        parallaxSettleJob?.cancel()
        parallaxSettleJob = scope.launch {
            delay(settleDelayMs)
            isParallaxScrolling = false
            applyVote()
        }
    }

    /**
     * Stops any active parallax high-refresh boost while preserving the last known offset.
     */
    fun clearParallaxBoost() {
        parallaxSettleJob?.cancel()
        parallaxSettleJob = null
        if (isParallaxScrolling) {
            isParallaxScrolling = false
            applyVote()
        }
    }

    /**
     * Stops any active parallax boost and forgets the last known offset (e.g. parallax disabled).
     */
    fun resetParallaxTracking() {
        parallaxSettleJob?.cancel()
        parallaxSettleJob = null
        lastParallaxShiftX = Float.NaN
        if (isParallaxScrolling) {
            isParallaxScrolling = false
            applyVote()
        }
    }

    /**
     * Invalidates the cached vote when a fresh [Surface] is attached and immediately re-applies
     * the current desired vote so the new surface does not start at `0f`.
     */
    fun onSurfaceRecreated() {
        resetVoteCache()
        applyVote()
    }

    /**
     * Cleans up transient timers and invalidates the vote cache when the [Surface] is torn down.
     */
    fun onSurfaceDestroyed() {
        parallaxSettleJob?.cancel()
        parallaxSettleJob = null
        isParallaxScrolling = false
        lastParallaxShiftX = Float.NaN
        resetVoteCache()
    }

    private fun resolveClipFrameRate(): Float {
        if (trackFrameRate > 0f) return trackFrameRate
        if (metadataFrameRate > 0f) return metadataFrameRate
        return 0f
    }

    private fun applyVote() {
        val presentationTimeEnabled = isPresentationTimeEnabled
        if (lastPresentationTimeEnabled != presentationTimeEnabled) {
            target.setPresentationTimeEnabled(presentationTimeEnabled)
            lastPresentationTimeEnabled = presentationTimeEnabled
        }

        if (!target.isSurfaceValid()) {
            resetVoteCache()
            return
        }

        val targetRate: Float
        val targetCompatibility: Int
        if (!isVisible || !isPlayingVideo || isKineticAnimating || isParallaxScrolling) {
            targetRate = 0f
            targetCompatibility = Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
        } else {
            val clipRate = resolveClipFrameRate()
            if (clipRate > 0f) {
                targetRate = clipRate
                targetCompatibility = Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
            } else {
                targetRate = 0f
                targetCompatibility = Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
            }
        }

        if (lastVotedFrameRate == targetRate && lastVotedCompatibility == targetCompatibility) {
            return
        }

        target.setFrameRate(targetRate, targetCompatibility)
        lastVotedFrameRate = targetRate
        lastVotedCompatibility = targetCompatibility
    }

    private fun resetVoteCache() {
        lastVotedFrameRate = Float.NaN
        lastVotedCompatibility = -1
        lastPresentationTimeEnabled = null
    }

    private fun sanitizeFrameRate(rate: Float): Float {
        return if (rate.isFinite() && rate > 0f) rate else 0f
    }

    companion object {
        private const val PARALLAX_MOVEMENT_EPSILON = 1e-4f
    }
}
