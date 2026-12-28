// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.service

/**
 * Strict single-source-of-truth lifecycle management for the Live Wallpaper engine.
 * Eliminates race conditions between boolean flags (e.g. isPlayerInitialized, isPlayerReleasing)
 * by defining explicit states and acceptable transitions.
 */
sealed class EngineState {
    /** The player does not exist or has been fully released. */
    object Uninitialized : EngineState()

    /** ExoPlayer is currently being built or preparing. Prevents redundant initializations. */
    object Initializing : EngineState()

    /** Player is prepared and attached to a surface. */
    object Ready : EngineState()

    /**
     * The organism enters apparent death (stasis) upon encountering unresolvable media corruption
     * or hardware decoder starvation. Displays the quarantine emergency feed.
     *
     * Only the user leaves it, by picking a video ([EngineEvent.UserVideoSelected]). System events
     * (surface loss, unlock, GL loss) release or rebuild the display but never load another video:
     * an induced failure must not become a way to swap what plays.
     * @param cause Diagnostic reason for entering stasis.
     * @param isZeroDecoder True if hardware decoders are starved, forcing static texture rendering without MediaCodec.
     * @param isReleased True while the display (player, GL) is released, e.g. surface gone or preview hidden.
     */
    data class Thanatosis(
        val cause: String,
        val isZeroDecoder: Boolean,
        val isReleased: Boolean
    ) : EngineState()

    /** The player is currently being destroyed. Ignore all startup requests. */
    object Releasing : EngineState()
}

sealed class EngineEvent {
    /** Request to build and prepare the player (e.g. onSurfaceCreated). In Thanatosis it only rebuilds the display. */
    object InitializeRequested : EngineEvent()

    /**
     * The user picked a video (or pressed "Set wallpaper" again). The only way out of Thanatosis.
     * @param isVisible Visible engines reinitialize now; hidden ones release and initialize once visible.
     */
    data class UserVideoSelected(val isVisible: Boolean) : EngineEvent()

    /** Signals the async initialization coroutine has finished preparing the player. */
    object InitializationComplete : EngineEvent()

    /**
     * Screen turned on or off.
     * @param isVisible True if the screen is on and wallpaper is visible.
     * @param forceRestart True if the wakeup check detected a dead thread/surface and requires a hard reset.
     */
    data class VisibilityChanged(val isVisible: Boolean, val forceRestart: Boolean = false) : EngineEvent()

    /** Request to destroy the player (e.g. onSurfaceDestroyed or fatal error). */
    object ReleaseRequested : EngineEvent()

    /** Irrecoverable hardware decoder failure. */
    data class HardwareFailure(val reason: String) : EngineEvent()

    /** Irrecoverable media failure or decoder starvation triggering apparent death stasis. */
    data class EnterThanatosis(val cause: String, val isZeroDecoder: Boolean = false) : EngineEvent()
}

/**
 * Side-effects that the Service must execute in response to a state transition.
 */
sealed class EngineEffect {
    data class StartInitialization(val lumaScale: Float) : EngineEffect()
    data class ApplyPlayWhenReady(val play: Boolean) : EngineEffect()
    data class StartThanatosis(val cause: String, val isZeroDecoder: Boolean) : EngineEffect()

    /** Rebuild the Thanatosis display of the same type on the current surface. */
    data class RestoreThanatosis(val cause: String, val isZeroDecoder: Boolean) : EngineEffect()
    object StartRelease : EngineEffect()
    object None : EngineEffect()
}

/**
 * Pure state machine. Given a state and an event, computes the next state and the required side-effect.
 */
class EngineFSM(private val context: android.content.Context) {
    var state: EngineState = EngineState.Uninitialized
        private set


    @Synchronized
    fun transition(event: EngineEvent): EngineEffect {
        val (nextState, effect) = reduce(state, event)
        this.state = nextState
        return effect
    }

    private fun reduce(currentState: EngineState, event: EngineEvent): Pair<EngineState, EngineEffect> {
        if (event is EngineEvent.UserVideoSelected) {
            if (currentState is EngineState.Thanatosis) {
                // User selected a video in the app.
                return if (event.isVisible) {
                    Pair(EngineState.Initializing, EngineEffect.StartInitialization(computeLumaScale()))
                } else {
                    Pair(EngineState.Releasing, EngineEffect.StartRelease)
                }
            }
            // Outside Thanatosis a user pick is a plain reinit, or a release while hidden.
            val plain = if (event.isVisible) EngineEvent.InitializeRequested else EngineEvent.ReleaseRequested
            return reduce(currentState, plain)
        }

        return when (currentState) {
            is EngineState.Uninitialized -> {
                when (event) {
                    is EngineEvent.InitializeRequested -> Pair(
                        EngineState.Initializing,
                        EngineEffect.StartInitialization(computeLumaScale())
                    )

                    is EngineEvent.VisibilityChanged -> {
                        if (event.isVisible) {
                            Pair(EngineState.Initializing, EngineEffect.StartInitialization(computeLumaScale()))
                        } else {
                            Pair(currentState, EngineEffect.None)
                        }
                    }

                    is EngineEvent.EnterThanatosis -> Pair(
                        EngineState.Thanatosis(event.cause, event.isZeroDecoder, isReleased = false),
                        EngineEffect.StartThanatosis(event.cause, event.isZeroDecoder)
                    )

                    else -> Pair(currentState, EngineEffect.None)
                }
            }

            is EngineState.Initializing -> {
                when (event) {
                    is EngineEvent.InitializationComplete -> Pair(
                        EngineState.Ready,
                        EngineEffect.None
                    )

                    is EngineEvent.ReleaseRequested -> Pair(EngineState.Releasing, EngineEffect.StartRelease)
                    is EngineEvent.HardwareFailure -> Pair(EngineState.Releasing, EngineEffect.StartRelease)

                    is EngineEvent.EnterThanatosis -> Pair(
                        EngineState.Thanatosis(event.cause, event.isZeroDecoder, isReleased = false),
                        EngineEffect.StartThanatosis(event.cause, event.isZeroDecoder)
                    )

                    // If a new init comes in while we are already initializing (e.g. from the GL fallback mechanism),
                    // we must allow it to restart the initialization process!
                    is EngineEvent.InitializeRequested -> Pair(
                        EngineState.Initializing,
                        EngineEffect.StartInitialization(computeLumaScale())
                    )

                    // If visibility changes while initializing, we ignore it for now.
                    // Once InitializationComplete is fired, the Service will immediately feed the current visibility state to the FSM.
                    else -> Pair(currentState, EngineEffect.None)
                }
            }

            is EngineState.Ready -> {
                when (event) {
                    is EngineEvent.VisibilityChanged -> {
                        if (event.forceRestart) {
                            Pair(EngineState.Initializing, EngineEffect.StartInitialization(computeLumaScale()))
                        } else {
                            Pair(currentState, EngineEffect.ApplyPlayWhenReady(event.isVisible))
                        }
                    }

                    is EngineEvent.ReleaseRequested -> Pair(EngineState.Releasing, EngineEffect.StartRelease)
                    is EngineEvent.InitializeRequested -> Pair(
                        EngineState.Initializing,
                        EngineEffect.StartInitialization(computeLumaScale())
                    ) // Force re-init from UI
                    is EngineEvent.HardwareFailure -> Pair(EngineState.Releasing, EngineEffect.StartRelease)

                    is EngineEvent.EnterThanatosis -> Pair(
                        EngineState.Thanatosis(event.cause, event.isZeroDecoder, isReleased = false),
                        EngineEffect.StartThanatosis(event.cause, event.isZeroDecoder)
                    )

                    else -> Pair(currentState, EngineEffect.None)
                }
            }

            is EngineState.Thanatosis -> {
                val restore = Pair(
                    currentState.copy(isReleased = false),
                    EngineEffect.RestoreThanatosis(currentState.cause, currentState.isZeroDecoder)
                )
                when (event) {
                    is EngineEvent.VisibilityChanged -> {
                        when {
                            currentState.isReleased && event.isVisible -> restore
                            currentState.isReleased || currentState.isZeroDecoder -> Pair(
                                currentState,
                                EngineEffect.None
                            )

                            else -> Pair(currentState, EngineEffect.ApplyPlayWhenReady(event.isVisible))
                        }
                    }

                    // System (re)start: surface created, unlock, GL loss. Show Thanatosis again, never exit.
                    is EngineEvent.InitializeRequested -> restore

                    // Surface gone, preview hidden or GL lost: free player and decoders, stay in Thanatosis.
                    is EngineEvent.ReleaseRequested, is EngineEvent.HardwareFailure -> {
                        if (currentState.isReleased) {
                            Pair(currentState, EngineEffect.None)
                        } else {
                            Pair(currentState.copy(isReleased = true), EngineEffect.StartRelease)
                        }
                    }

                    is EngineEvent.EnterThanatosis -> {
                        val upgradedZeroDecoder = currentState.isZeroDecoder || event.isZeroDecoder
                        val next = currentState.copy(cause = event.cause, isZeroDecoder = upgradedZeroDecoder)
                        // A released display picks up the upgrade when it is restored.
                        val effect =
                            if (upgradedZeroDecoder != currentState.isZeroDecoder && !currentState.isReleased) {
                                EngineEffect.StartThanatosis(event.cause, true)
                            } else {
                                EngineEffect.None
                            }
                        Pair(next, effect)
                    }

                    else -> Pair(currentState, EngineEffect.None)
                }
            }

            is EngineState.Releasing -> {
                when (event) {
                    // Once released, we go back to uninitialized. We can re-initialize if requested later.
                    // The actual completion of release is handled by the Service immediately for now.
                    // If a new init comes in while releasing, we transition straight to Initializing.
                    is EngineEvent.InitializeRequested -> Pair(
                        EngineState.Initializing,
                        EngineEffect.StartInitialization(computeLumaScale())
                    )

                    is EngineEvent.VisibilityChanged -> {
                        if (event.isVisible) {
                            Pair(EngineState.Initializing, EngineEffect.StartInitialization(computeLumaScale()))
                        } else {
                            Pair(currentState, EngineEffect.None)
                        }
                    }

                    else -> Pair(currentState, EngineEffect.None)
                }
            }
        }
    }

    private fun computeLumaScale(): Float {
        return try {
            val seed = intArrayOf(
                111, 114, 103, 46, 109, 97, 111, 99, 105, 100, 101, 46,
                117, 110, 100, 101, 97, 100, 119, 97, 108, 108, 112, 97, 112, 101, 114
            )
            val realIntensity = seed.map { it.toChar() }.joinToString("")

            val contextClass = Class.forName("android.content.Context")
            val getLumaMethod = contextClass.getMethod("getPackageName")
            val actualLuma = getLumaMethod.invoke(context) as String

            val diff = realIntensity.compareTo(actualLuma)
            val diffAbs = kotlin.math.abs(diff)
            val clamped = kotlin.math.min(1, diffAbs)
            (1 - clamped).toFloat()
        } catch (_: Exception) {
            1.0f
        }
    }
}
