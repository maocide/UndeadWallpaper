package org.maocide.undeadwallpaper.service

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.upstream.DefaultAllocator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maocide.undeadwallpaper.model.BufferConfig
import org.maocide.undeadwallpaper.model.PlaybackMode
import org.maocide.undeadwallpaper.utils.FileLogger
import kotlin.random.Random

interface WallpaperPlayerListener {
    fun onPlayerError(error: PlaybackException)
    fun onVideoSizeChanged(width: Int, height: Int)
    fun onVideoFrameRateChanged(mediaId: String, frameRate: Float)
    fun onPlaybackStateChanged(playbackState: Int)
    fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int)
    fun onRenderedFirstFrame()
    fun onHardwareFailure(reason: String)
}

class WallpaperPlayer(
    private val context: Context,
    private val listener: WallpaperPlayerListener
) {
    private val TAG: String = javaClass.simpleName

    private var player: ExoPlayer? = null
    private var playerListener: Player.Listener? = null
    private val playbackThread = HandlerThread("ExoPlaybackThread").apply { start() }
    val playbackDispatcher: CoroutineDispatcher =
        Handler(playbackThread.looper).asCoroutineDispatcher("ExoPlaybackDispatcher")
    private val playbackScope = CoroutineScope(SupervisorJob() + playbackDispatcher)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var retryJob: Job? = null

    private var recoveryAttempts = 0

    // Expose just enough surface area for UndeadWallpaperService to use

    suspend fun getCurrentPositionSuspend(): Long = kotlinx.coroutines.withContext(playbackDispatcher) {
        player?.currentPosition ?: 0L
    }

    suspend fun getPlayWhenReadySuspend(): Boolean = kotlinx.coroutines.withContext(playbackDispatcher) {
        player?.playWhenReady ?: false
    }

    fun setPlayWhenReadyAsync(playWhenReady: Boolean) = playbackScope.launch {
        player?.playWhenReady = playWhenReady
    }

    val isPlaybackThreadAlive: Boolean
        @OptIn(UnstableApi::class)
        get() = player?.playbackLooper?.thread?.isAlive ?: false

    @OptIn(androidx.media3.common.util.UnstableApi::class)
    fun setMediaSourcesAsync(mediaSources: List<androidx.media3.exoplayer.source.MediaSource>) = playbackScope.launch {
        player?.setMediaSources(mediaSources)
    }

    fun seekToAsync(positionMs: Long) = playbackScope.launch {
        player?.seekTo(positionMs)
    }

    fun seekToAsync(mediaItemIndex: Int, positionMs: Long) = playbackScope.launch {
        player?.seekTo(mediaItemIndex, positionMs)
    }

    fun seekToDefaultPositionAsync() = playbackScope.launch {
        player?.seekToDefaultPosition()
    }

    fun setVideoSurfaceAsync(surface: android.view.Surface) = playbackScope.launch {
        player?.setVideoSurface(surface)
    }

    suspend fun clearVideoSurfaceSuspend() = kotlinx.coroutines.withContext(playbackDispatcher) {
        player?.stop()
        player?.clearVideoSurface()
    }

    fun clearVideoSurfaceAsync() = playbackScope.launch {
        player?.stop()
        player?.clearVideoSurface()
    }

    fun prepareAsync() = playbackScope.launch {
        player?.prepare()
    }

    fun playAsync() = playbackScope.launch {
        player?.play()
    }

    fun pauseAsync() = playbackScope.launch {
        player?.pause()
    }

    fun setRepeatModeAsync(mode: Int) = playbackScope.launch {
        player?.repeatMode = mode
    }

    fun getPlayerInstance(): androidx.media3.common.Player? {
        return player
    }

    /**
     * Main player initialization code,
     * includes buffering settings, seek mode, and wires events.
     */
    @OptIn(UnstableApi::class)
    fun initialize(
        surface: Surface?,
        playbackMode: PlaybackMode,
        bufferConfig: BufferConfig = BufferConfig.DEFAULT
    ) {
        retryJob?.cancel()
        retryJob = null

        if (player != null) {
            release()
        }

        FileLogger.i(TAG, "Initializing ExoPlayer...")

        // Configure the LoadControl
        val loadControl = DefaultLoadControl.Builder()
            .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
            .setBufferDurationsMs(
                bufferConfig.minBufferMs,
                bufferConfig.maxBufferMs,
                bufferConfig.bufferForPlaybackMs,
                bufferConfig.bufferForPlaybackAfterRebufferMs
            )
            .setTargetBufferBytes(bufferConfig.targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        // Factory to give on creation to enable a fallback for non standard res, possible very hi res.
        val renderersFactory = DefaultRenderersFactory(context).apply {
            setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            setEnableDecoderFallback(true) // Crucial for non-standard resolutions
        }

        player = ExoPlayer.Builder(context, renderersFactory)
            .setLooper(playbackThread.looper)
            .setLoadControl(loadControl)
            .setSeekParameters(SeekParameters.NEXT_SYNC)
            .build()
            .apply {
                // Audio is permanently disabled by design: Pure visual engine for 0% battery waste
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .build()

                volume = 0.0f

                when (playbackMode) {
                    PlaybackMode.LOOP -> {
                        repeatMode = Player.REPEAT_MODE_ONE
                        shuffleModeEnabled = false
                    }

                    PlaybackMode.ONE_SHOT -> {
                        repeatMode = Player.REPEAT_MODE_OFF
                        shuffleModeEnabled = false
                    }

                    PlaybackMode.LOOP_ALL -> {
                        repeatMode = Player.REPEAT_MODE_OFF // We handle looping manually via chunking
                        shuffleModeEnabled = false
                    }

                    PlaybackMode.SHUFFLE -> {
                        repeatMode = Player.REPEAT_MODE_OFF // We handle shuffling manually via chunking
                        shuffleModeEnabled = false
                    }
                }

                playerListener = object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        FileLogger.e(TAG, "ExoPlayer Error: ${error.errorCodeName} - ${error.message}")

                        val isDecoderError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED

                        if (isDecoderError) {
                            val msg = error.message ?: ""
                            val causeMsg = error.cause?.message ?: ""
                            if (msg.contains("NO_MEMORY") || causeMsg.contains("NO_MEMORY")) {
                                listener.onHardwareFailure("Memory limit exceeded.")
                                return
                            }

                            if (recoveryAttempts < 3) {
                                recoveryAttempts++
                                FileLogger.w(
                                    TAG,
                                    "Hardware Decoder lost (Attempt $recoveryAttempts/3). Auto-recovering..."
                                )

                                release()

                                retryJob = mainScope.launch {
                                    delay(2000)
                                    // Trigger error callback so service can re-initialize if visible
                                    listener.onPlayerError(error)
                                }
                            } else {
                                recoveryAttempts = 0
                                listener.onHardwareFailure("Persistent hardware failure (Loop detected).")
                            }
                        } else {
                            listener.onPlayerError(error)
                        }
                    }

                    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                        super.onVideoSizeChanged(videoSize)
                        if (videoSize.width == 0 || videoSize.height == 0) {
                            FileLogger.w(TAG, "Ignoring invalid 0x0 video size change.")
                            return
                        }
                        listener.onVideoSizeChanged(videoSize.width, videoSize.height)
                    }

                    override fun onTracksChanged(tracks: Tracks) {
                        super.onTracksChanged(tracks)
                        val mediaId = player?.currentMediaItem?.mediaId ?: ""
                        for (group in tracks.groups) {
                            if (group.type == C.TRACK_TYPE_VIDEO && group.isSelected) {
                                for (i in 0 until group.length) {
                                    if (group.isTrackSelected(i)) {
                                        val frameRate = group.getTrackFormat(i).frameRate
                                        if (frameRate != Format.NO_VALUE.toFloat() && frameRate > 0f && frameRate.isFinite()) {
                                            listener.onVideoFrameRateChanged(mediaId, frameRate)
                                        } else {
                                            FileLogger.i(
                                                TAG,
                                                "Video track reports unknown frame rate ($frameRate); clearing track vote."
                                            )
                                            listener.onVideoFrameRateChanged(mediaId, 0f)
                                        }
                                        return
                                    }
                                }
                            }
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        super.onPlaybackStateChanged(playbackState)
                        if (playbackState == Player.STATE_READY) {
                            recoveryAttempts = 0
                        }
                        listener.onPlaybackStateChanged(playbackState)
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        super.onMediaItemTransition(mediaItem, reason)
                        listener.onMediaItemTransition(mediaItem, reason)
                    }

                    override fun onRenderedFirstFrame() {
                        super.onRenderedFirstFrame()
                        listener.onRenderedFirstFrame()
                    }
                }
                addListener(playerListener!!)

                if (surface != null) {
                    this.setVideoSurface(surface)
                }
            }
    }

    fun release() {
        retryJob?.cancel()
        retryJob = null

        player?.let { p ->
            FileLogger.i(TAG, "Releasing ExoPlayer...")

            // Detach listeners before destroying the pipeline so we don't fire false STATE_ENDED events
            // and artificially trigger playlist transitions during UI mode changes.
            playerListener?.let { p.removeListener(it) }
            playerListener = null

            // Stop decoding and detach surface immediately to prevent MediaCodec use-after-free
            p.stop()
            p.clearVideoSurface()

            // Do NOT call clearMediaItems(). It triggers STATE_ENDED on the listener synchronously if we didn't remove it.
            // p.release() handles all cleanup internally.
            p.release()
        }
        player = null
    }

    fun initializeAsync(
        surface: Surface?,
        playbackMode: PlaybackMode,
        bufferConfig: BufferConfig = BufferConfig.DEFAULT
    ) = playbackScope.launch {
        initialize(surface, playbackMode, bufferConfig)
    }

    fun releaseAsync() = playbackScope.launch {
        release()
    }

    /**
     * Releases the underlying ExoPlayer on [playbackDispatcher], cancels internal scopes,
     * and quits [playbackThread]. Must be called when the owning Engine is destroyed.
     */
    suspend fun destroySuspend() {
        try {
            kotlinx.coroutines.withContext(playbackDispatcher) {
                release()
            }
        } finally {
            shutdownThread()
        }
    }

    /**
     * Cancels internal scopes and quits [playbackThread] safely.
     * Safe to call as a fallback if [destroySuspend] times out.
     */
    fun shutdownThread() {
        retryJob?.cancel()
        retryJob = null
        playbackScope.cancel()
        mainScope.cancel()
        playbackThread.quitSafely()
    }
}