// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import org.maocide.undeadwallpaper.kinetic.KineticDeltas
import java.util.concurrent.atomic.AtomicReference

/** Inputs that move independently of the clip: touch effects, parallax and display dimming. */
class LiveInputs {
    val deltas = KineticDeltas()
    var parallaxX = 0f
    var lumaScale = 1f

    /** True from publish until the consumer takes it. Keeps a returned buffer from being read as new. */
    @Volatile
    internal var isFresh = false

    internal fun copyFrom(other: LiveInputs) {
        deltas.copyFrom(other.deltas)
        parallaxX = other.parallaxX
        lumaScale = other.lumaScale
    }
}

/**
 * Lock-free triple buffer from one producer thread (Main) to one consumer thread (GL).
 * No allocation after construction.
 */
class LiveInputsMailbox {
    private val pending = LiveInputs()
    private var writeBuffer = LiveInputs()
    private val shared = AtomicReference(LiveInputs())
    private var readBuffer = LiveInputs()

    /** Producer thread only. */
    val parallaxX: Float
        get() = pending.parallaxX

    /** Producer thread only. */
    fun publishDeltas(deltas: KineticDeltas) {
        pending.deltas.copyFrom(deltas)
        publish()
    }

    /** Producer thread only. */
    fun publishParallax(parallaxX: Float) {
        pending.parallaxX = parallaxX
        publish()
    }

    /** Producer thread only. */
    fun publishLumaScale(lumaScale: Float) {
        pending.lumaScale = lumaScale
        publish()
    }

    private fun publish() {
        writeBuffer.copyFrom(pending)
        writeBuffer.isFresh = true
        writeBuffer = shared.getAndSet(writeBuffer)
    }

    /** Consumer thread only. The latest inputs, valid until the next [acquire]. */
    val current: LiveInputs
        get() = readBuffer

    /** Consumer thread only. Takes the latest inputs; returns false if nothing new was published. */
    fun acquire(): Boolean {
        if (!shared.get().isFresh) return false
        readBuffer = shared.getAndSet(readBuffer)
        readBuffer.isFresh = false
        return true
    }
}
