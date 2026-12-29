// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

/**
 * Tells GL which clip the frame in the SurfaceTexture belongs to.
 *
 * - The playback thread calls [record] right before each frame is released to the surface.
 * - The GL thread calls [resolve] right after `updateTexImage()` with the texture timestamp.
 *
 * The release time given to MediaCodec comes back as the SurfaceTexture timestamp, so an exact match
 * identifies the frame. Player events are not used: they don't arrive on the frame they describe.
 *
 * Some drivers may round or replace the timestamp. Those end up [State.UNSUPPORTED], and the caller
 * must then keep clips with different settings out of the same gapless chunk.
 *
 * The engine owns one ring for its whole life, so the verdict survives surface changes.
 * No allocation per frame.
 */
class FrameClipRing<T : Any> {
    enum class State {
        /** No frame matched yet. */
        PROBING,

        /** Timestamps come back unchanged. */
        EXACT,

        /** Timestamps can't be trusted on this device. Final for the life of the ring. */
        UNSUPPORTED
    }

    private val lock = Any()
    private val releaseTimesNs = LongArray(CAPACITY)
    private val clips = arrayOfNulls<Any>(CAPACITY)
    private var writeIndex = 0
    private var recordedOnSurface = 0
    private var lastResolvedNs = 0L
    private var consecutiveMisses = 0

    @Volatile
    var state: State = State.PROBING
        private set

    /** Call before the frame is released, so GL can never see a frame that isn't recorded yet. */
    fun record(releaseTimeNs: Long, clip: T) {
        synchronized(lock) {
            releaseTimesNs[writeIndex] = releaseTimeNs
            clips[writeIndex] = clip
            writeIndex = (writeIndex + 1) % CAPACITY
            if (recordedOnSurface < Int.MAX_VALUE) recordedOnSurface++
        }
    }

    /**
     * Returns the clip of a newly latched frame. Returns null when the texture still holds the
     * previous frame (a redraw) or when the frame can't be identified.
     */
    fun resolve(textureTimestampNs: Long): T? {
        synchronized(lock) {
            if (state == State.UNSUPPORTED) return null

            if (textureTimestampNs <= 0L) {
                // Zero is normal before the first frame, but not once frames are flowing.
                if (state == State.PROBING && recordedOnSurface >= MAX_FRAMES_WITHOUT_TIMESTAMP) {
                    state = State.UNSUPPORTED
                }
                return null
            }

            if (textureTimestampNs == lastResolvedNs) return null
            lastResolvedNs = textureTimestampNs

            for (age in 1..minOf(recordedOnSurface, CAPACITY)) {
                val i = (writeIndex - age + CAPACITY) % CAPACITY
                if (releaseTimesNs[i] == textureTimestampNs) {
                    consecutiveMisses = 0
                    state = State.EXACT
                    @Suppress("UNCHECKED_CAST")
                    return clips[i] as T
                }
            }

            consecutiveMisses++
            if (consecutiveMisses >= MAX_CONSECUTIVE_MISSES) state = State.UNSUPPORTED
            return null
        }
    }

    /** Forgets frames sent to a previous surface. Keeps the verdict about this device. */
    fun onNewSurface() {
        synchronized(lock) {
            clips.fill(null)
            writeIndex = 0
            recordedOnSurface = 0
            lastResolvedNs = 0L
            consecutiveMisses = 0
        }
    }

    companion object {
        const val CAPACITY = 16
        const val MAX_CONSECUTIVE_MISSES = 5
        const val MAX_FRAMES_WITHOUT_TIMESTAMP = 15
    }
}
