// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.service

import org.maocide.undeadwallpaper.BuildConfig

import org.maocide.undeadwallpaper.data.PlaylistManager
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.data.VideoFileManager
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.BufferConfig
import org.maocide.undeadwallpaper.model.PlaybackMode
import org.maocide.undeadwallpaper.model.StartTime
import org.maocide.undeadwallpaper.model.StatusBarColor
import org.maocide.undeadwallpaper.render.ClipSpec
import org.maocide.undeadwallpaper.render.FrameClipRing
import org.maocide.undeadwallpaper.render.RenderGeometryCalculator
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import org.maocide.undeadwallpaper.utils.FileLogger
import org.maocide.undeadwallpaper.utils.HapticHelper

import android.app.WallpaperColors
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.service.wallpaper.WallpaperService
import android.view.Display
import android.view.MotionEvent


import android.view.Surface
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.RawResourceDataSource
import org.maocide.undeadwallpaper.R
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maocide.undeadwallpaper.event.WallpaperEvent
import org.maocide.undeadwallpaper.event.WallpaperEventBus
import org.maocide.undeadwallpaper.input.WallpaperGestureManager
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.kinetic.KineticTransformPipeline
import org.maocide.undeadwallpaper.model.KineticEffectType


import kotlin.math.log
import org.maocide.undeadwallpaper.player.WallpaperPlayer
import org.maocide.undeadwallpaper.player.WallpaperPlayerListener
import org.maocide.undeadwallpaper.player.BufferPolicyCalculator
import org.maocide.undeadwallpaper.render.GLVideoRenderer


class UndeadWallpaperService : WallpaperService() {

    companion object {
        private const val PARALLAX_FRAME_RATE_SETTLE_MS = 250L
    }

    override fun onCreateEngine(): Engine {
        return MyWallpaperEngine()
    }


    private inner class MyWallpaperEngine : Engine(), WallpaperPlayerListener {

        private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        // Lazy instantiation for performance reuse
        private val prefs by lazy { PreferencesManager(baseContext) }
        private val playlistManager by lazy { PlaylistManager(baseContext, prefs) }
        private val videoFileManager by lazy { VideoFileManager(baseContext) }

        // Links each video frame to its clip. Lives as long as the engine, so what it learns about the
        // device's timestamps survives surface changes.
        private val frameClips = FrameClipRing<ClipSpec>()

        // Clips currently bound to the player, in playback order. Main thread only.
        private var boundClips: List<ClipSpec> = emptyList()

        private val wallpaperPlayer = WallpaperPlayer(baseContext, frameClips, this)
        private val fsm = EngineFSM(baseContext)

        private fun processEvent(event: EngineEvent) {
            val effect = fsm.transition(event)
            when (effect) {
                is EngineEffect.StartInitialization -> {
                    renderer?.setThanatosisZeroDecoder(false)
                    initializePlayer(effect.lumaScale)
                }

                is EngineEffect.ApplyPlayWhenReady -> wallpaperPlayer.setPlayWhenReadyAsync(effect.play)
                is EngineEffect.StartThanatosis -> handleThanatosis(effect.cause, effect.isZeroDecoder)
                is EngineEffect.RestoreThanatosis -> restoreThanatosis(effect.cause, effect.isZeroDecoder)
                is EngineEffect.StartRelease -> {
                    renderer?.setThanatosisZeroDecoder(false)
                    releasePlayer()
                }

                is EngineEffect.None -> { /* no-op */
                }
            }
        }

        @OptIn(UnstableApi::class)
        private fun handleThanatosis(cause: String, isZeroDecoder: Boolean) {
            FileLogger.e(TAG, "Entering THANATOSIS (Apparent Death). Cause: $cause, ZeroDecoder: $isZeroDecoder")

            playerSetupJob?.cancel()
            thanatosisJob?.cancel()
            transitionJob?.cancel()
            renderer?.setIsTransitioning(false)

            playbackWatchdog.stop()
            gestureManager.destroy()
            kineticPipeline.reset()
            frameRateController.clearParallaxBoost()
            frameRateController.onPlaybackCleared()
            ambientBackdropJob?.cancel()
            syncFrameRate()

            if (isZeroDecoder || wallpaperPlayer.getPlayerInstance() == null) {
                // Type B: Hardware decoders starved, player missing, OR GL renderer failed/released.
                // Release WallpaperPlayer to return VPU decoders to the OS and render static WebP texture.
                val previousRelease = playerReleaseJob
                playerReleaseJob = serviceScope.launch {
                    previousRelease?.join()
                    if (wallpaperPlayer.getPlayerInstance() != null) {
                        wallpaperPlayer.releaseAsync().join()
                    }
                }
                val activeRenderer = renderer
                if (activeRenderer != null) {
                    activeRenderer.setThanatosisZeroDecoder(true)
                } else {
                    val holder = surfaceHolder
                    serviceScope.launch(Dispatchers.IO) {
                        drawSoftwareThanatosisFrame(holder)
                    }
                }
            } else {
                // Type A: Media/container corruption with healthy VPU.
                renderer?.setThanatosisZeroDecoder(false)
                thanatosisJob = serviceScope.launch {
                    playerReleaseJob?.join()
                    if (!isActive || wallpaperPlayer.getPlayerInstance() == null) return@launch
                    playThanatosisClip()
                }
            }
        }

        /**
         * Shows Thanatosis again after its display was released (surface recreated, preview shown
         * again, GL lost). Same type as before; never loads a user video.
         */
        @OptIn(UnstableApi::class)
        private fun restoreThanatosis(cause: String, isZeroDecoder: Boolean) {
            FileLogger.w(TAG, "Restoring THANATOSIS display. Cause: $cause, ZeroDecoder: $isZeroDecoder")
            if (isZeroDecoder) {
                handleThanatosis(cause, isZeroDecoder = true)
                return
            }

            // Type A needs a decoder on the current surface. Without one, the next surface restores it.
            val holder = surfaceHolder
            if (holder == null || !holder.surface.isValid) {
                FileLogger.w(TAG, "No valid surface yet; Thanatosis will be restored when it is created.")
                return
            }
            if (renderer == null) {
                createAndAttachRenderer(holder)
            }
            renderer?.setThanatosisZeroDecoder(false)

            playerSetupJob?.cancel()
            thanatosisJob?.cancel()
            transitionJob?.cancel()
            thanatosisJob = serviceScope.launch {
                val built = buildPlayerOnVideoSurface(
                    playbackMode = PlaybackMode.LOOP,
                    bufferConfig = BufferConfig.DEFAULT,
                    stillWanted = { fsm.state.let { it is EngineState.Thanatosis && !it.isReleased } }
                )
                if (!built) return@launch
                playThanatosisClip()
            }
        }

        /**
         * Loops the bundled static clip on the current player, with a neutral look of its own so no
         * playlist clip's settings can end up on it.
         */
        @OptIn(UnstableApi::class)
        private fun playThanatosisClip() {
            // Loop raw thanatosis_static.mp4 directly via ExoPlayer without disk allocation.
            val thanatosisUri = RawResourceDataSource.buildRawResourceUri(R.raw.thanatosis_static)
            loadedVideoUriString = thanatosisUri.toString()

            val thanatosisClip = ClipSpec(
                uri = loadedVideoUriString,
                settings = VideoSettings(
                    fileName = loadedVideoUriString,
                    backdropMode = BackdropMode.SOLID_COLOR,
                    backdropColor = Color.BLACK
                )
            )
            boundClips = listOf(thanatosisClip)
            renderer?.setFallbackClip(thanatosisClip)

            wallpaperPlayer.setPlayWhenReadyAsync(false)

            val dataSourceFactory = DefaultDataSource.Factory(baseContext)
            val mediaSourceFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
            val mediaItem = MediaItem.Builder()
                .setUri(thanatosisUri)
                .setMediaId(thanatosisClip.uri)
                .setTag(thanatosisClip)
                .build()
            val mediaSource = mediaSourceFactory.createMediaSource(mediaItem)

            wallpaperPlayer.setRepeatModeAsync(Player.REPEAT_MODE_ALL)
            wallpaperPlayer.setMediaSourcesAsync(listOf(mediaSource), startPositionMs = 0L)
            wallpaperPlayer.prepareAsync()
            wallpaperPlayer.setPlayWhenReadyAsync(isVisible)
        }

        /**
         * Software-Canvas Type B Thanatosis fallback used when OpenGL / EGL itself failed
         * to initialize and [GLVideoRenderer] has been detached from [holder].
         *
         * Draws the same `thanatosis_static_frame` asset as [ThanatosisOverlay] once
         * via CPU Canvas so GL initialization failures present a consistent fallback frame.
         */
        private fun drawSoftwareThanatosisFrame(holder: SurfaceHolder?) {
            if (holder == null || !holder.surface.isValid) return
            val canvas = try {
                holder.lockCanvas()
            } catch (e: Exception) {
                FileLogger.e(TAG, "Unable to lock software canvas for Thanatosis frame", e)
                null
            } ?: return

            var bitmap: Bitmap? = null
            try {
                bitmap = BitmapFactory.decodeResource(resources, R.drawable.thanatosis_static_frame)
                if (bitmap != null) {
                    val dstRect = Rect(0, 0, canvas.width, canvas.height)
                    canvas.drawBitmap(bitmap, null, dstRect, null)
                } else {
                    canvas.drawColor(Color.BLACK)
                }
            } finally {
                bitmap?.recycle()
                try {
                    holder.unlockCanvasAndPost(canvas)
                } catch (e: Exception) {
                    FileLogger.e(TAG, "Failed to post software Thanatosis canvas", e)
                }
            }
        }

        private var surfaceHolder: SurfaceHolder? = null
        private var playheadTime: Long = 0L
        private val TAG: String = javaClass.simpleName
        private var activeLumaScale: Float = 1.0f

        private var currentPlaybackMode = PlaybackMode.LOOP

        // Also written from the playback thread in onMediaItemTransition.
        @Volatile
        private var loadedVideoUriString = ""
        private var hasPlaybackCompleted = false

        private val frameRateController = SurfaceFrameRateController(
            scope = serviceScope,
            settleDelayMs = PARALLAX_FRAME_RATE_SETTLE_MS,
            target = object : SurfaceFrameRateTarget {
                override fun isSurfaceValid(): Boolean = surfaceHolder?.surface?.isValid == true

                override fun setFrameRate(frameRate: Float, compatibility: Int) {
                    val surface = surfaceHolder?.surface ?: return
                    if (!surface.isValid) return
                    surface.setFrameRate(
                        frameRate,
                        compatibility,
                        Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
                    )
                    FileLogger.i(TAG, "Surface frame rate vote: rate=$frameRate, compatibility=$compatibility")
                }

                override fun setPresentationTimeEnabled(enabled: Boolean) {
                    renderer?.setPresentationTimeEnabled(enabled)
                }
            }
        )

        private var renderer: GLVideoRenderer? = null

        // Hardware Info

        private var playerSetupJob: kotlinx.coroutines.Job? = null
        private var thanatosisJob: kotlinx.coroutines.Job? = null
        private var transitionJob: kotlinx.coroutines.Job? = null
        private var playerReleaseJob: kotlinx.coroutines.Job? = null
        private var ambientBackdropJob: kotlinx.coroutines.Job? = null

        private val playbackWatchdog = PlaybackWatchdog(wallpaperPlayer.playbackDispatcher) {
            FileLogger.e(TAG, "Watchdog: STALL CONFIRMED. Restarting player.")
            processEvent(EngineEvent.InitializeRequested) // Force restart
        }

        // Touch Interaction State
        private var isCurrentlyListeningForTouch = true // Engine onCreate defaults to true

        private var surfaceWidth = 0
        private var surfaceHeight = 0

        private val kineticPipeline = KineticTransformPipeline(
            onDeltasUpdated = { deltas ->
                renderer?.publishKineticDeltas(deltas)
            },
            requestRender = {
                renderer?.requestRender()
            },
            onActiveStateChanged = { isActive ->
                frameRateController.onKineticActiveChanged(isActive)
            }
        )

        // Initialize gesture manager
        private val gestureManager = WallpaperGestureManager(
            context = baseContext,
            isDisplayActive = { isDefaultDisplay() && activeLumaScale > 0.0f },
            onKineticTouch = { x, y ->
                val triggered = kineticPipeline.onTouch(x, y, surfaceWidth, surfaceHeight)
                if (triggered && prefs.isKineticHapticsEnabled()) {
                    HapticHelper.performKineticImpactFeedback(applicationContext, kineticPipeline.effectType)
                }
            }
        )

        private fun isEnginePlayingVideo(): Boolean {
            val state = fsm.state
            return !hasPlaybackCompleted &&
                    state !is EngineState.Uninitialized &&
                    state !is EngineState.Releasing &&
                    !(state is EngineState.Thanatosis && state.isZeroDecoder)
        }

        private fun syncFrameRate() {
            frameRateController.sync(isVisible = isVisible, isPlayingVideo = isEnginePlayingVideo())
        }

        /**
         * Resets the internal playback timeline variables.
         * @param seekPlayerToStart If true, also forces the active ExoPlayer instance to rewind to the beginning.
         */
        private fun resetPlaybackTimeline(seekPlayerToStart: Boolean = false) {
            playheadTime = 0L
            hasPlaybackCompleted = false
            if (seekPlayerToStart) {
                wallpaperPlayer.seekToDefaultPositionAsync()
            }
        }

        /**
         * Retrieves VideoSettings for the provided uri String.
         * @param uriString the uri string of the video to get settings from.
         */
        private fun getSettingsForUri(uriString: String): VideoSettings {
            val fileName = uriString.toUri().lastPathSegment ?: ""
            return prefs.getVideoSettings(fileName)
        }

        private fun updateActiveVideoState(newUriString: String) {
            loadedVideoUriString = newUriString
            prefs.saveActiveVideoUri(newUriString)
        }

        private fun updateTouchListeningState() {
            val wantsTouchEvents = kineticPipeline.isEnabled

            // ONLY tell the OS to change the touch state if it's different from the current state.
            if (isCurrentlyListeningForTouch != wantsTouchEvents) {
                // BUGFIX: We MUST update our local state flag BEFORE calling setTouchEventsEnabled.
                // On some Android devices, setTouchEventsEnabled triggers a synchronous updateSurface()
                // which instantly fires onVisibilityChanged -> initializePlayer -> updateTouchListeningState.
                // If we don't update the flag first, we enter an infinite recursion loop.
                isCurrentlyListeningForTouch = wantsTouchEvents
                setTouchEventsEnabled(wantsTouchEvents)
                FileLogger.i(TAG, "Touch events enabled changed to: $wantsTouchEvents")
            }
        }

        /**
         * Binds the gapless chunk that starts at the current clip. Every media item carries its [ClipSpec],
         * which is how GL later knows which settings belong to which frame.
         */
        @OptIn(UnstableApi::class)
        private suspend fun bindPlaylistToPlayer(keepCurrentPlayback: Boolean) {
            val dataSourceFactory = DefaultDataSource.Factory(baseContext)
            val mediaSourceFactory = ProgressiveMediaSource.Factory(dataSourceFactory)

            if (getMediaUri() == null) return

            // Read before replacing the sources: that resets the player's position.
            val point = if (keepCurrentPlayback) wallpaperPlayer.getPlaybackPointSuspend() else null
            val currentUri = point?.mediaId ?: loadedVideoUriString
            val startPositionMs = point?.positionMs ?: playheadTime

            // The seal covers the playlist and the URI, not the file behind it. A file that no longer has
            // its imported size was replaced or damaged: never play it, and never pick another one.
            if (!playlistManager.matchesImportedSize(currentUri)) {
                FileLogger.e(TAG, "Active video no longer matches its imported size. Entering Thanatosis.")
                processEvent(EngineEvent.EnterThanatosis("ACTIVE_VIDEO_MODIFIED", isZeroDecoder = false))
                return
            }

            val playlistUris = playlistManager.getPlaylistUris()

            // While frames can be matched to their clip, the whole sequence plays in one gapless chunk.
            // On devices where they can't, a chunk stops where the visual settings change.
            val chunkUris = playlistManager.getGaplessChunkUris(
                currentUri = currentUri,
                playbackMode = currentPlaybackMode,
                useTimestampSync = frameClips.state != FrameClipRing.State.UNSUPPORTED,
                playlistUris = playlistUris
            )

            // If the chunk is empty for some reason, fallback to the single current clip
            val urisToLoad = chunkUris.ifEmpty { listOf(currentUri) }

            val previousClips = boundClips
            val clips = urisToLoad.map { uri ->
                ClipSpec(uri = uri, settings = getSettingsForUri(uri)).apply {
                    backdrop = previousClips.firstOrNull { it.uri == uri }?.backdrop
                }
            }

            val mediaSources = clips.map { clip ->
                val mediaItem = MediaItem.Builder()
                    .setUri(clip.uri.toUri())
                    .setMediaId(clip.uri)
                    .setTag(clip)
                    .build()
                mediaSourceFactory.createMediaSource(mediaItem)
            }

            // Full-Playlist Loop Optimization:
            // If the chunk we built contains every video in the playlist,
            // we can safely enable ExoPlayer's internal REPEAT_MODE_ALL. This gives perfect gapless looping
            // without ever hitting STATE_ENDED and incurring the manual flush pause.
            val canLoopAll = currentPlaybackMode == PlaybackMode.LOOP_ALL
                    && playlistUris.isNotEmpty() && chunkUris.size == playlistUris.size

            // Single-Item Shuffle Optimization:
            // With only 1 video in the playlist, shuffling has no sequence to regenerate.
            // We can safely loop it seamlessly instead of hitting STATE_ENDED and re-initializing the decoder.
            // NOTE: Multi-video SHUFFLE (> 1) MUST hit STATE_ENDED with REPEAT_MODE_OFF to regenerate a newly randomized sequence loop.
            val canLoopSingleVideoShuffle = currentPlaybackMode == PlaybackMode.SHUFFLE
                    && playlistUris.size == 1 && chunkUris.isNotEmpty()

            if (canLoopAll || canLoopSingleVideoShuffle) {
                wallpaperPlayer.setRepeatModeAsync(Player.REPEAT_MODE_ALL)
            } else if (currentPlaybackMode == PlaybackMode.LOOP_ALL || currentPlaybackMode == PlaybackMode.SHUFFLE) {
                wallpaperPlayer.setRepeatModeAsync(Player.REPEAT_MODE_OFF)
            }

            boundClips = clips
            renderer?.setFallbackClip(clips.first())
            onClipActive(clips.first())

            wallpaperPlayer.setMediaSourcesAsync(mediaSources, startPositionMs)

            // If the player died from a background buffer error on the deleted file,
            // setMediaSources won't automatically restart it. We MUST call prepare!
            // (If it's already playing, prepare() is a safe no-op).
            wallpaperPlayer.prepareAsync()
        }


        /**
         * Reloads the player immediately when the wallpaper is visible.
         * When hidden (e.g. behind fullscreen Settings while the UI preview holds a VPU decoder),
         * releases the stale player and defers initialization until [onVisibilityChanged] regains visibility.
         */
        private fun requestReinitOrDeferWhileHidden(reason: String) {
            resetPlaybackTimeline()
            if (isVisible) {
                processEvent(EngineEvent.InitializeRequested)
            } else {
                FileLogger.i(TAG, "$reason while hidden: releasing stale player and deferring init until visible.")
                loadedVideoUriString = ""
                processEvent(EngineEvent.ReleaseRequested)
            }
        }

        // Listen for internal configuration & playback events securely in-process
        private fun observeWallpaperEvents() {
            serviceScope.launch {
                WallpaperEventBus.events.collect { event ->
                    when (event) {
                        is WallpaperEvent.VideoUriChanged -> {
                            FileLogger.i(TAG, "Event received: Video uri changed, full re-initialization requested.")
                            resetPlaybackTimeline()
                            if (!isVisible) {
                                FileLogger.i(TAG, "Video uri changed while hidden: releasing stale player and deferring init until visible.")
                                loadedVideoUriString = ""
                            }
                            // The only event allowed to leave Thanatosis: the user picked a video.
                            processEvent(EngineEvent.UserVideoSelected(isVisible))
                            if (isVisible) notifyColorsChanged()
                        }

                        is WallpaperEvent.PlaybackModeChanged -> {
                            FileLogger.i(TAG, "Event received: Playback mode change, full re-initialization requested.")
                            requestReinitOrDeferWhileHidden("Playback mode changed")
                        }

                        is WallpaperEvent.StatusBarColorChanged -> {
                            FileLogger.i(TAG, "Event received: Color changed -> Update just sys colors.")
                            if (isVisible) notifyColorsChanged()
                        }

                        is WallpaperEvent.ThemeColorsChanged -> {
                            FileLogger.i(
                                TAG,
                                "Event received: Theme accent colors changed: (isVisible=$isVisible, isAnchorVideo=${event.isAnchorVideo}) -> Update sys colors."
                            )
                            if (isVisible && event.isAnchorVideo) {
                                notifyColorsChanged()
                            }
                        }

                        is WallpaperEvent.PlaylistReordered -> {
                            FileLogger.i(TAG, "Event received: Playlist reordered. Syncing ExoPlayer timeline.")
                            if (fsm.state is EngineState.Ready) {
                                bindPlaylistToPlayer(keepCurrentPlayback = true)
                            }
                        }

                        is WallpaperEvent.VideoSettingsChanged -> {
                            FileLogger.i(
                                TAG,
                                "Event received: Video settings changed for ${event.fileName}"
                            )
                            if (currentPlaybackMode == PlaybackMode.LOOP_ALL || currentPlaybackMode == PlaybackMode.SHUFFLE) {
                                requestReinitOrDeferWhileHidden("Video settings changed in playlist mode")
                            } else {
                                val activeFileName = loadedVideoUriString.toUri().lastPathSegment
                                if (activeFileName == event.fileName) {
                                    activeBoundClip()?.let { clip ->
                                        clip.settings = getSettingsForUri(clip.uri)
                                        onClipActive(clip)
                                        renderer?.requestRender()
                                    }
                                }
                            }
                        }

                        is WallpaperEvent.KineticSettingsChanged -> {
                            FileLogger.i(TAG, "Event received: Kinetic settings changed.")
                            kineticPipeline.effectType = prefs.getKineticEffectType()
                            kineticPipeline.intensity = prefs.getKineticIntensity()
                            updateTouchListeningState()
                        }

                        is WallpaperEvent.ParallaxChanged -> {
                            FileLogger.i(TAG, "Event received: Parallax changed.")
                            if (!prefs.isParallaxEnabled()) {
                                frameRateController.resetParallaxTracking()
                                renderer?.setParallaxOffset(0f)
                            }
                            // Parallax can uncover a backdrop that wasn't needed before.
                            activeBoundClip()?.let { loadBackdrops(it) }
                        }
                    }
                }
            }
        }

        // The receiver that listens exclusively for OS-level Direct Boot unlock
        private val userUnlockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_USER_UNLOCKED) {
                    FileLogger.i(
                        TAG,
                        "Broadcast received: User Unlocked. Initializing player safely and restoring colors."
                    )
                    processEvent(EngineEvent.InitializeRequested)
                    notifyColorsChanged()
                }
            }
        }

        /**
         * Advances playlist to the next chunk of consecutive videos sharing visual settings.
         */
        private fun skipNextVideo() {
            if (fsm.state !is EngineState.Ready) return

            transitionJob?.cancel()
            transitionJob = serviceScope.launch {
                val nextUriString = playlistManager.getNextUri(loadedVideoUriString, currentPlaybackMode)

                if (nextUriString == null) {
                    FileLogger.w(TAG, "Transition aborted: Next URI is null.")
                    return@launch
                }

                FileLogger.i(TAG, "Transitioning across boundary to: $nextUriString")

                // Hold redraws and stop touch effects until the next chunk shows its first frame.
                // This matters where frames can't be matched to their clip.
                renderer?.setIsTransitioning(true)
                kineticPipeline.reset()

                // Now update the state
                updateActiveVideoState(nextUriString)
                resetPlaybackTimeline()

                // ALWAYS Hot-swap via Chunking! (bindPlaylistToPlayer handles setMediaSources + seek + prepare)
                bindPlaylistToPlayer(keepCurrentPlayback = false)
                wallpaperPlayer.setPlayWhenReadyAsync(true)
            }
        }

        override fun onTouchEvent(event: MotionEvent?) {
            super.onTouchEvent(event)

            // If we actively decided we don't want touches, ignore any ghost touches
            // the Android OS accidentally forwards to us anyway.
            // Most likely needed too for VIVO and CHINESE phones.
            if (!isCurrentlyListeningForTouch || event == null) return

            gestureManager.onTouchEvent(event)
        }

        private fun computeEffectiveLumaScale(): Float {
            val isConfined = isDefaultDisplay()
            val displayLumaModifier = if (isPreview && !isConfined) 0.0f else 1.0f
            val effectiveLumaScale = activeLumaScale * displayLumaModifier

            if (BuildConfig.DEBUG) {
                FileLogger.d(
                    TAG,
                    "DisplayConfinement: isPreview=$isPreview isConfined=$isConfined effectiveLumaScale=$effectiveLumaScale"
                )
            }
            return effectiveLumaScale
        }

        private fun activeBoundClip(): ClipSpec? = boundClips.firstOrNull { it.uri == loadedVideoUriString }

        /**
         * Updates what follows the playing clip outside of GL: frame-rate vote and backdrop loading.
         * GL itself never waits for this; it takes the clip from the frame. Main thread only.
         */
        private fun onClipActive(clip: ClipSpec) {
            frameRateController.onClipChanged(clip.uri, clip.settings.fps?.toFloat() ?: 0f)
            loadBackdrops(clip)
        }

        private fun needsBackdrop(clip: ClipSpec): Boolean =
            clip.backdrop == null &&
                    clip.settings.backdropMode == BackdropMode.AMBIENT_BLUR &&
                    RenderGeometryCalculator.isBackdropPotentiallyVisible(
                        settings = clip.settings,
                        viewportWidth = surfaceWidth,
                        viewportHeight = surfaceHeight,
                        isParallaxEnabled = prefs.isParallaxEnabled() || kineticPipeline.isEnabled
                    )

        /** Loads the backdrop of [clip] and of the one after it, so the next one is ready in time. */
        private fun loadBackdrops(clip: ClipSpec) {
            val index = boundClips.indexOf(clip)
            if (index == -1) return // Late event from an earlier playlist
            ambientBackdropJob?.cancel()
            val next = boundClips[(index + 1) % boundClips.size]
            ambientBackdropJob = serviceScope.launch {
                for (target in setOf(clip, next)) {
                    if (!needsBackdrop(target)) continue
                    target.backdrop = withContext(Dispatchers.IO) {
                        videoFileManager.getOrGenerateAmbientBackdrop(target.uri)
                    }
                    if (target === clip) renderer?.requestRender()
                }
            }
        }

        /** Called once when this device turns out not to return frame timestamps unchanged. */
        private fun onClipIdentityUnsupported() {
            serviceScope.launch {
                if (fsm.state !is EngineState.Ready || boundClips.size <= 1) return@launch
                FileLogger.w(TAG, "Frames can't be matched to clips here. Rebinding with same-settings chunks.")
                bindPlaylistToPlayer(keepCurrentPlayback = true)
            }
        }

        // WallpaperPlayerListener implementations
        override fun onPlayerError(error: PlaybackException) {
            renderer?.setIsTransitioning(false)

            // Check if the file vanished (unlinked from disk, deleted, or path missing).
            // Do NOT silently return here — a missing video file must enter Thanatosis (apparent death)
            // instead of stalling ExoPlayer and freezing on the last decoded frame!
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) {
                FileLogger.w(TAG, "Active video unlinked or missing (IO_FILE_NOT_FOUND). Entering Thanatosis.")
                processEvent(EngineEvent.EnterThanatosis(error.errorCodeName, isZeroDecoder = false))
                return
            }

            // Handled mostly by WallpaperPlayer, this is just for non-hardware errors or restart triggers
            if (BuildConfig.DEBUG) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(baseContext, "Error: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
                }
            }

            FileLogger.e(TAG, "PLAYER ERROR: ${error.errorCodeName}.")

            // Re-initialize if visible and retry limit not reached (retries handled by wallpaperPlayer but triggering re-init here)
            // If the wallpaperPlayer triggers a generic error, we just notify user.
            // If it triggered an auto-recovering hardware error, we might need to recreate the surface/player.
            // But wallpaperPlayer handles the retry delay internally and calls this. We actually need to initializePlayer here.
            val isDecoderError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED

            if (isDecoderError) {
                if (fsm.state is EngineState.Thanatosis) {
                    // Decoder failed even on the fallback asset! Elevate to Type B Zero-Decoder!
                    processEvent(EngineEvent.EnterThanatosis(error.errorCodeName, isZeroDecoder = true))
                } else if (isVisible) {
                    processEvent(EngineEvent.InitializeRequested)
                }
            } else {
                // Non-decoder error (corrupted media, missing file, etc.)
                if (fsm.state is EngineState.Thanatosis) {
                    // Non-decoder error occurred while already in Thanatosis; escalate to Type B static texture
                    processEvent(EngineEvent.EnterThanatosis(error.errorCodeName, isZeroDecoder = true))
                } else {
                    // Enter Type A Thanatosis!
                    processEvent(EngineEvent.EnterThanatosis(error.errorCodeName, isZeroDecoder = false))
                }
            }
        }

        override fun onHardwareFailure(reason: String) {
            handleCriticalError(reason)
        }

        override fun onVideoFrameRateChanged(mediaId: String, frameRate: Float) {
            serviceScope.launch {
                frameRateController.onTrackFrameRateChanged(mediaId, frameRate)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_ENDED -> {
                    FileLogger.i(TAG, "Playback ended!")

                    if (currentPlaybackMode == PlaybackMode.ONE_SHOT) {
                        hasPlaybackCompleted = true
                        wallpaperPlayer.pauseAsync()
                        serviceScope.launch { syncFrameRate() }
                    } else if (currentPlaybackMode == PlaybackMode.LOOP_ALL || currentPlaybackMode == PlaybackMode.SHUFFLE) {
                        skipNextVideo()
                    }
                }

                Player.STATE_READY -> {
                    if (currentPlaybackMode == PlaybackMode.ONE_SHOT && hasPlaybackCompleted) {
                        wallpaperPlayer.pauseAsync()
                    }
                }
            }
        }

        @OptIn(UnstableApi::class)
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Runs on the playback thread and not on the exact frame, so it never decides what GL shows.
            if (mediaItem == null || mediaItem.mediaId == loadedVideoUriString) return
            val clip = mediaItem.localConfiguration?.tag as ClipSpec
            loadedVideoUriString = clip.uri

            // Only used where frames can't be matched to their clip.
            renderer?.setFallbackClip(clip)

            // No notifyColorsChanged() here: system colours are reported on resume (onVisibilityChanged),
            // never on a clip transition.
            serviceScope.launch {
                onClipActive(clip)
                withContext(Dispatchers.IO) { prefs.saveActiveVideoUri(clip.uri) }
            }
        }

        override fun onRenderedFirstFrame() {
            FileLogger.i(TAG, "SUCCESS: onRenderedFirstFrame called. Decoder actually pushed a frame to the screen!")
            renderer?.setIsTransitioning(false)
        }

        /**
         * Handles parallax by processing launcher events.
         */
        override fun onOffsetsChanged(
            xOffset: Float, yOffset: Float,
            xOffsetStep: Float, yOffsetStep: Float,
            xPixelOffset: Int, yPixelOffset: Int
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)

            if (!prefs.isParallaxEnabled()) return

            // Centred: the middle page shows the video centred, outer pages shift evenly.
            val shiftX = (0.5f - xOffset) * prefs.getParallaxStrength()
            renderer?.setParallaxOffset(shiftX)
            frameRateController.onParallaxOffset(shiftX)
        }

        private fun createAndAttachRenderer(holder: SurfaceHolder) {
            renderer = GLVideoRenderer(
                context = applicationContext,
                initialPresentationTimeEnabled = frameRateController.isPresentationTimeEnabled,
                frameClips = frameClips,
                onClipIdentityUnsupported = { onClipIdentityUnsupported() },
                onGlContextLost = {
                    FileLogger.e(TAG, "GLVideoRenderer reported Context/Surface Lost! Forcing Engine Restart.")
                    processEvent(EngineEvent.HardwareFailure("GL Context Lost"))
                    processEvent(EngineEvent.InitializeRequested)
                }
            )
            renderer?.setIsPreview(this.isPreview)
            renderer?.onSurfaceCreated(holder)
        }

        @OptIn(UnstableApi::class)
        private fun initializePlayer(lumaScale: Float) {
            this.activeLumaScale = lumaScale

            // Direct Boot Check (FBE)
            // If the user hasn't unlocked the phone after a reboot, storage is heavily encrypted.
            // Do not attempt to read preferences or initialize the player.
            val userManager = getSystemService(Context.USER_SERVICE) as UserManager
            if (!userManager.isUserUnlocked) {
                FileLogger.w(TAG, "Phone is locked (Direct Boot). Aborting player initialization.")
                return
            }

            // Cancel any in-flight startup, Thanatosis, or playlist transition jobs to prevent races
            playerSetupJob?.cancel()
            thanatosisJob?.cancel()
            transitionJob?.cancel()

            // Allow the OS to send MotionEvents to this engine
            kineticPipeline.reset()
            kineticPipeline.effectType = prefs.getKineticEffectType()
            kineticPipeline.intensity = prefs.getKineticIntensity()
            updateTouchListeningState()

            // Get a surface
            val holder = surfaceHolder
            if (holder == null) {
                renderer?.setIsTransitioning(false)
                FileLogger.w(TAG, "Cannot initialize player: surface is not ready.")
                return
            }

            // Recover GL renderer if a prior GL init failure detached it while the SurfaceHolder is valid
            if (renderer == null && holder.surface.isValid) {
                FileLogger.i(TAG, "Recreating GLVideoRenderer for valid SurfaceHolder during initialization.")
                createAndAttachRenderer(holder)
            }
            renderer?.setLumaScale(computeEffectiveLumaScale())

            FileLogger.i(TAG, "Initializing ExoPlayer...")

            // Load prefs
            currentPlaybackMode = prefs.getPlaybackMode()

            hasPlaybackCompleted = false

            val mediaUri = getMediaUri()
            loadedVideoUriString = mediaUri?.toString() ?: ""

            if (mediaUri == null) {
                if (wallpaperPlayer.getPlayerInstance() != null) {
                    releasePlayer()
                }
                renderer?.setIsTransitioning(false)
                FileLogger.e(TAG, "Media URI is null, cannot play video.")
                return
            }

            // Lock out parallax/backdrop/kinetic redraws until the incoming decoder pushes frame #1
            renderer?.setIsTransitioning(true)

            val fileName = mediaUri.lastPathSegment ?: ""
            val activeSettings = prefs.getVideoSettings(fileName)

            playerSetupJob = serviceScope.launch {
                val bufferConfig = BufferPolicyCalculator.compute(
                    playbackMode = currentPlaybackMode,
                    activeVideo = activeSettings,
                    playlist = prefs.getPlaylistSettings()
                )
                val built = buildPlayerOnVideoSurface(
                    playbackMode = currentPlaybackMode,
                    bufferConfig = bufferConfig,
                    stillWanted = { fsm.state is EngineState.Initializing }
                )
                if (!built) return@launch

                // Bind sources & prepare once, with finalSurface already attached.
                bindPlaylistToPlayer(keepCurrentPlayback = false)
                // Binding can refuse the active file and enter Thanatosis instead.
                if (fsm.state !is EngineState.Initializing) return@launch

                // DO NOT call play() here manually.
                // We tell the FSM that initialization is complete.
                processEvent(EngineEvent.InitializationComplete)

                // We then feed the current visibility state to the FSM so it can
                // compute the correct playWhenReady flag based on its rules!
                processEvent(EngineEvent.VisibilityChanged(isVisible))
                syncFrameRate()

                if (isVisible && fsm.state is EngineState.Ready) {
                    wallpaperPlayer.getPlayerInstance()?.let { playerInstance ->
                        playbackWatchdog.start(playerInstance, renderer)
                    }
                }
            }
        }

        /**
         * Releases any previous player, waits for the GL video surface and builds a new player on it.
         * Returns false when setup must stop: the job was cancelled, [stillWanted] no longer holds, or
         * the GL surface failed (which enters Thanatosis Type B).
         */
        private suspend fun CoroutineScope.buildPlayerOnVideoSurface(
            playbackMode: PlaybackMode,
            bufferConfig: BufferConfig,
            stillWanted: () -> Boolean
        ): Boolean {
            // Serialize against any in-flight release and release the previous player sequentially
            // BEFORE touching the GL surface or allocating a new ExoPlayer.
            playerReleaseJob?.join()
            if (wallpaperPlayer.getPlayerInstance() != null) {
                playheadTime = wallpaperPlayer.getCurrentPositionSuspend()
                wallpaperPlayer.releaseAsync().join()
            }

            // Await a valid GL Surface BEFORE creating ExoPlayer or calling prepareAsync()
            // so MediaCodec never initializes headless on a PlaceholderSurface.
            val finalSurface: android.view.Surface? = try {
                // Give it 3.0 seconds to provide an OpenGL surface, otherwise fail closed
                withTimeoutOrNull(3000L) {
                    renderer?.waitForVideoSurface()
                } ?: run {
                    FileLogger.w(TAG, "GL Surface timeout (3.0s)! Failing closed into Thanatosis Type B.")
                    throw java.util.concurrent.TimeoutException("Surface wait timed out")
                }
            } catch (e: Exception) {
                if (e is CancellationException) {
                    ensureActive()
                }
                FileLogger.e(TAG, "GL Renderer failed to provide surface; entering software Thanatosis Type B.", e)
                val failedRenderer = renderer
                renderer = null
                failedRenderer?.release()
                withContext(NonCancellable + Dispatchers.IO) {
                    failedRenderer?.awaitRelease(300L)
                }
                processEvent(EngineEvent.EnterThanatosis("GL Init Failed", isZeroDecoder = true))
                return false
            }

            // If this job was cancelled, video switch or anything, STOP.
            if (!isActive) {
                renderer?.setIsTransitioning(false)
                return false
            }

            // Check the engine still wants this player and both SurfaceHolder and GL video surface are valid.
            if (!stillWanted() || surfaceHolder?.surface?.isValid != true) {
                FileLogger.w(TAG, "Engine destroyed or surface invalid before player setup completed. Aborting.")
                renderer?.setIsTransitioning(false)
                return false
            }

            if (finalSurface == null || !finalSurface.isValid) {
                renderer?.setIsTransitioning(false)
                FileLogger.e(
                    TAG,
                    "Surface became invalid before player setup finished. Aborting player initialization."
                )
                return false
            }

            wallpaperPlayer.initializeAsync(finalSurface, playbackMode, bufferConfig).join()
            if (wallpaperPlayer.getPlayerInstance() == null) {
                renderer?.setIsTransitioning(false)
                return false
            }

            if (!isActive || !stillWanted()) {
                renderer?.setIsTransitioning(false)
                return false
            }
            return true
        }

        /**
         * Releases the ExoPlayer instance.
         *
         * This function safely stops, clears, and releases the `mediaPlayer`. It stores the current
         * playback position (`playheadTime`) so that playback can be resumed from the same spot later.
         */
        private fun releasePlayer() {
            renderer?.setIsTransitioning(false)
            frameRateController.onPlaybackCleared()
            syncFrameRate()

            // Stop any in-flight startup, Thanatosis, or transition jobs
            playerSetupJob?.cancel()
            thanatosisJob?.cancel()
            transitionJob?.cancel()

            val previousRelease = playerReleaseJob
            playerReleaseJob = serviceScope.launch {
                previousRelease?.join()
                // Fetch the position safely on the background thread before release
                if (wallpaperPlayer.getPlayerInstance() != null) {
                    playheadTime = wallpaperPlayer.getCurrentPositionSuspend()
                    wallpaperPlayer.releaseAsync().join()
                }
            }
        }

        /**
         * Releases the [GLVideoRenderer] and its associated resources.
         * This should be called when the underlying surface is destroyed.
         * It ensures that OpenGL contexts and other graphics-related
         * resources are properly cleaned up to prevent memory leaks.
         *
         */
        private fun releaseRenderer() {
            playerSetupJob?.cancel() // Startup job waiting for GL surface cancelled
            thanatosisJob?.cancel()
            transitionJob?.cancel()
            ambientBackdropJob?.cancel()

            if (renderer != null) {
                FileLogger.i(TAG, "Releasing GlRenderer...")
                renderer?.release()
                renderer = null
            }
        }

        private fun getMediaUri(): Uri? {
            val uriString = prefs.getActiveVideoUri()

            return if (uriString.isNullOrEmpty()) {
                FileLogger.w(TAG, "Video URI is null or empty.")
                null
            } else {
                if (BuildConfig.DEBUG) {
                    FileLogger.i(TAG, "Found URI: $uriString")
                } else {
                    FileLogger.i(TAG, "Found URI in preferences")
                }
                uriString.toUri()
            }
        }

        /**
         * Called when the video file is "illegal" for the hardware (too large/unsupported).
         * This prevents a boot loop of the service crashing and restarting.
         */
        private fun handleCriticalError(reason: String) {
            FileLogger.e(TAG, "CRITICAL ERROR: $reason. Entering Thanatosis (Type B Zero-Decoder).")

            if (BuildConfig.DEBUG) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(baseContext, "Wallpaper Disabled: $reason", Toast.LENGTH_LONG).show()
                }
            }

            // Keep active URI untouched so Thanatosis never auto-recovers or triggers
            // ensureDefaultVideoExists() to duplicate the default clip; recovery is user-driven.
            processEvent(EngineEvent.EnterThanatosis(reason, isZeroDecoder = true))
        }


        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            FileLogger.i(TAG, "onSurfaceCreated")

            // Skip OpenGL/EGL and ExoPlayer allocation on secondary/virtual displays.
            if (!isDefaultDisplay()) {
                return
            }

            this.surfaceHolder = holder

            if (renderer != null) {
                FileLogger.w(
                    TAG,
                    "INFO: Non-standard lifecycle detected! onSurfaceCreated called without onSurfaceDestroyed. Renderer already exists."
                )
                renderer?.setIsPreview(this.isPreview)
                frameRateController.onSurfaceRecreated()
                return
            }

            createAndAttachRenderer(holder)
            frameRateController.onSurfaceRecreated()

            notifyColorsChanged()

            processEvent(EngineEvent.InitializeRequested)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            FileLogger.i(TAG, "onSurfaceChanged: New dimensions ${width}x${height}")

            surfaceWidth = width
            surfaceHeight = height
            prefs.saveRawScreenDimensions(width, height)

            this.surfaceHolder = holder

            val activeRenderer = renderer
            if (activeRenderer != null) {
                activeRenderer.onSurfaceChanged(width, height)
                // A new shape can uncover a backdrop that wasn't needed before.
                activeBoundClip()?.let { loadBackdrops(it) }
            } else if (fsm.state is EngineState.Thanatosis) {
                serviceScope.launch(Dispatchers.IO) {
                    drawSoftwareThanatosisFrame(holder)
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            FileLogger.i(TAG, "onSurfaceDestroyed")
            frameRateController.onSurfaceDestroyed()
            playbackWatchdog.stop()
            processEvent(EngineEvent.ReleaseRequested)

            // Synchronously detach surface from ExoPlayer before destroying GL renderer/context
            try {
                runBlocking {
                    withTimeoutOrNull(250) {
                        wallpaperPlayer.clearVideoSurfaceSuspend()
                    }
                }
            } catch (e: Exception) {
                FileLogger.w(TAG, "Timeout or error clearing video surface on surface destroyed", e)
            }

            releaseRenderer()
            this.surfaceHolder = null
        }

        override fun onDestroy() {
            super.onDestroy()
            FileLogger.i(TAG, "Engine onDestroy")
            frameRateController.onSurfaceDestroyed()
            kineticPipeline.reset()
            playbackWatchdog.stop() // Kill the playback watchdog
            processEvent(EngineEvent.ReleaseRequested)

            try {
                runBlocking {
                    val destroyed = withTimeoutOrNull(500) {
                        wallpaperPlayer.destroySuspend()
                        true
                    }
                    if (destroyed == null) {
                        FileLogger.w(
                            TAG,
                            "Timed out destroying WallpaperPlayer on engine destroy; shutting down thread."
                        )
                        wallpaperPlayer.shutdownThread()
                    }
                }
            } catch (e: Exception) {
                FileLogger.w(TAG, "Error destroying WallpaperPlayer on engine destroy", e)
                wallpaperPlayer.shutdownThread()
            }

            releaseRenderer()
            gestureManager.destroy()
            try {
                unregisterReceiver(userUnlockReceiver)
            } catch (_: IllegalArgumentException) {
                FileLogger.w(TAG, "Receiver was not registered, skipping unregister.")
            }
            serviceScope.cancel()
        }


        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)

            FileLogger.i(
                TAG,
                "onVisibilityChanged: visible = $visible isPreview = $isPreview, playbackMode = $currentPlaybackMode"
            )

            if (visible) {
                renderer?.setIsPreview(this.isPreview)
                notifyColorsChanged()
                val currentUriOnDisk = getMediaUri().toString()
                val isSurfaceDead = surfaceHolder?.surface?.isValid != true
                var wasJustInitialized = false

                // Check if player is initialized AND if the internal thread survived the sleep
                val isThreadDead = fsm.state is EngineState.Ready && !wallpaperPlayer.isPlaybackThreadAlive

                // We only force a restart if we are in Ready state and something is corrupted.
                val forceRestart =
                    fsm.state is EngineState.Ready && (currentUriOnDisk != loadedVideoUriString || isSurfaceDead || isThreadDead)

                if (forceRestart) {
                    if (isThreadDead) {
                        FileLogger.e(TAG, "WakeUp Check: ExoPlayer internal thread was killed by OS. Forcing restart.")
                    } else if (currentUriOnDisk != loadedVideoUriString) {
                        FileLogger.i(TAG, "WakeUp Check: URI changed while sleeping! Reloading.")
                    } else if (isSurfaceDead) {
                        FileLogger.w(TAG, "WakeUp Check: Surface died silently. Forcing restart.")
                    }

                    // If the user wants a restart, reset playhead BEFORE init
                    if (prefs.getStartTime() == StartTime.RESTART) {
                        resetPlaybackTimeline()
                    }

                    processEvent(EngineEvent.VisibilityChanged(isVisible = true, forceRestart = true))
                    wasJustInitialized = true
                }

                // Handle Timeline
                // We only apply timeline manipulations if the player wasn't just freshly initialized and engine is in Ready state.
                if (!wasJustInitialized && fsm.state is EngineState.Ready) {
                    val startTimePref = prefs.getStartTime()
                    when (startTimePref) {
                        StartTime.RESUME -> {
                            if (currentPlaybackMode == PlaybackMode.ONE_SHOT && hasPlaybackCompleted && !isPreview()) {
                                resetPlaybackTimeline(seekPlayerToStart = true)
                            }
                        }

                        StartTime.RESTART -> {
                            resetPlaybackTimeline(seekPlayerToStart = true)
                        }
                    }
                }

                try {
                    // Tell FSM we are visible
                    if (!wasJustInitialized) {
                        processEvent(EngineEvent.VisibilityChanged(isVisible = true, forceRestart = false))
                    }

                    if (fsm.state is EngineState.Ready) {
                        wallpaperPlayer.getPlayerInstance()?.let { playerInstance ->
                            playbackWatchdog.start(playerInstance, renderer) // Monitor for playback running
                        }
                    }
                    syncFrameRate()
                } catch (e: IllegalStateException) {
                    FileLogger.e(
                        TAG,
                        "WakeUp Crash Prevented: ExoPlayer thread died silently during sleep. Forcing re-init."
                    )
                    processEvent(EngineEvent.InitializeRequested)
                }

            } else {
                playbackWatchdog.stop()
                gestureManager.destroy()
                kineticPipeline.reset()
                frameRateController.clearParallaxBoost()
                if (isPreview) {
                    FileLogger.i(TAG, "Preview hidden. Releasing player to save decoders.")
                    processEvent(EngineEvent.ReleaseRequested)
                } else { // It's the live wallpaper
                    // EXPLICIT CANCELLATION HOOK: Abort any pending async initialization!
                    if (playerSetupJob?.isActive == true) {
                        FileLogger.w(TAG, "Screen turned off while player was initializing. Aborting and releasing.")
                        processEvent(EngineEvent.ReleaseRequested)
                    } else {
                        processEvent(EngineEvent.VisibilityChanged(isVisible = false))
                        if (fsm.state is EngineState.Ready) {
                            serviceScope.launch {
                                playheadTime = wallpaperPlayer.getCurrentPositionSuspend()
                            }
                        }
                    }
                }
                syncFrameRate()
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            FileLogger.i(TAG, "Engine onCreate")
            if (prefs.isUndead()) {
                FileLogger.i(TAG, "Brains and parts detected...")
            }

            // Start listening for in-process UI configuration events
            observeWallpaperEvents()

            // OS-level Direct Boot broadcast
            val intentFilter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
            ContextCompat.registerReceiver(
                this@UndeadWallpaperService,
                userUnlockReceiver,
                intentFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }


        private fun getCachedColorsForActiveVideo(): WallpaperColors? {
            val settings = prefs.resolveColorSourceSettings() ?: return null
            val resolved = ColorMathHelper.resolveWallpaperPalette(
                settings = settings,
                darkTextHintBit = WallpaperColors.HINT_SUPPORTS_DARK_TEXT
            ) ?: return null

            val primaryColor = Color.valueOf(resolved.primaryArgb)
            val secondaryColor = resolved.secondaryArgb?.let { Color.valueOf(it) }
            val tertiaryColor = resolved.tertiaryArgb?.let { Color.valueOf(it) }

            if (resolved.isCustomAccent) {
                FileLogger.i(
                    javaClass.simpleName,
                    "Custom accent color (source=${settings.fileName}): ${ColorMathHelper.formatHex(resolved.primaryArgb)}, canvasHints=${resolved.colorHints}"
                )
            } else {
                FileLogger.i(
                    javaClass.simpleName,
                    "Cached colors (source=${settings.fileName}, graded=${resolved.isGraded}): $primaryColor, $secondaryColor, $tertiaryColor"
                )
            }

            return WallpaperColors(primaryColor, secondaryColor, tertiaryColor, resolved.colorHints)
        }

        override fun onComputeColors(): WallpaperColors? {
            val mode = prefs.getStatusBarColor()
            val cachedColors = getCachedColorsForActiveVideo() // Retrieve from model

            // AUTO MODE: Best case scenario.
            // Give the OS the real video colors and let it figure out the contrast.
            if (mode == StatusBarColor.AUTO) {
                return cachedColors ?: super.onComputeColors()
            }

            val isLightText = (mode == StatusBarColor.LIGHT)

            // SAMSUNG CASE
            // Samsung ignores hints and averages colors. If a Samsung user forces a
            // status bar color, we use the old trick (sacrificing Material You theming).
            val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

            if (isSamsung) {
                val baseColor = if (isLightText) Color.BLACK else Color.WHITE
                val colorObj = Color.valueOf(baseColor)
                val hints = if (!isLightText) WallpaperColors.HINT_SUPPORTS_DARK_TEXT else 0
                // TRICK: Pass identical colors to prevent Samsung from mixing
                return WallpaperColors(colorObj, colorObj, colorObj, hints)
            }

            // STANDARD MODERN ANDROID (API 31+)
            // Keep the beautiful real colors for Material You, but forcibly inject or
            // remove the Dark Text hint based on the user's setting.
            if (cachedColors != null) {
                var hints = cachedColors.colorHints
                hints = if (!isLightText) {
                    hints or WallpaperColors.HINT_SUPPORTS_DARK_TEXT // Force Black Icons
                } else {
                    hints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT.inv() // Force White Icons
                }

                return WallpaperColors(
                    cachedColors.primaryColor,
                    cachedColors.secondaryColor,
                    cachedColors.tertiaryColor,
                    hints
                )
            }

            return super.onComputeColors()
        }

        /** Fail-closed: an engine whose display is unknown is treated as off the built-in display. */
        private fun isDefaultDisplay(): Boolean {
            val displayId = displayContext?.display?.displayId
            if (displayId == null) {
                FileLogger.w(TAG, "DisplayConfinement: engine display unavailable, treated as not built-in")
                return false
            }
            if (BuildConfig.DEBUG && displayId != Display.DEFAULT_DISPLAY) {
                FileLogger.d(TAG, "DisplayConfinement: engine displayId=$displayId blocked")
            }
            return displayId == Display.DEFAULT_DISPLAY
        }
    }
}