// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import org.maocide.undeadwallpaper.render.ClipSize
import org.maocide.undeadwallpaper.render.ClipSpec
import org.maocide.undeadwallpaper.render.FrameClipRing

/**
 * Video renderer that records which clip every frame belongs to, right before releasing it.
 *
 * Media3 gives each playlist item its own stream offset. [onStreamChanged] links that offset to the
 * [ClipSpec] tagged on the media item, and [renderOutputBufferV21], which every released frame goes
 * through, looks it up. A seek inside a clip keeps its stream, so no rebind is needed.
 *
 * Every media item must carry a [ClipSpec] tag. A missing one throws, which surfaces as a player error.
 *
 * Written against Media3 1.8.0. These hooks are @UnstableApi: recheck them on every Media3 upgrade.
 */
@OptIn(UnstableApi::class)
class ClipVideoRenderer(
    builder: Builder,
    private val frameClips: FrameClipRing<ClipSpec>
) : MediaCodecVideoRenderer(builder) {

    private class ClipStream(val offsetUs: Long, val clip: ClipSpec)

    // Playing stream first, then the ones already being read ahead. Only used on the playback thread.
    private val streams = ArrayDeque<ClipStream>()
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun onStreamChanged(
        formats: Array<out Format>,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId
    ) {
        val windowIndex = timeline.getPeriodByUid(mediaPeriodId.periodUid, period).windowIndex
        val mediaItem = timeline.getWindow(windowIndex, window).mediaItem
        val clip = checkNotNull(mediaItem.localConfiguration?.tag as? ClipSpec) {
            "Media item ${mediaItem.mediaId} has no ClipSpec tag"
        }
        displaySizeOf(formats[0])?.let { clip.streamSize = it }
        streams.addLast(ClipStream(offsetUs, clip))
        super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
    }

    override fun renderOutputBufferV21(
        codec: MediaCodecAdapter,
        index: Int,
        presentationTimeUs: Long,
        releaseTimeNs: Long
    ) {
        frameClips.record(releaseTimeNs, currentOutputClip())
        super.renderOutputBufferV21(codec, index, presentationTimeUs, releaseTimeNs)
    }

    override fun onDisabled() {
        streams.clear()
        super.onDisabled()
    }

    /** Drops finished streams on the way, so endless loops don't accumulate entries. */
    private fun currentOutputClip(): ClipSpec {
        val offsetUs = outputStreamOffsetUs
        while (true) {
            val head = checkNotNull(streams.firstOrNull()) { "No clip for output stream offset $offsetUs" }
            if (head.offsetUs == offsetUs) return head.clip
            streams.removeFirst()
        }
    }

    private fun displaySizeOf(format: Format): ClipSize? {
        if (format.width <= 0 || format.height <= 0) return null
        val isSideways = format.rotationDegrees == 90 || format.rotationDegrees == 270
        return if (isSideways) ClipSize(format.height, format.width) else ClipSize(format.width, format.height)
    }
}

/** Default Media3 factory with [ClipVideoRenderer] as the only video renderer. */
@OptIn(UnstableApi::class)
class ClipRenderersFactory(
    context: Context,
    private val frameClips: FrameClipRing<ClipSpec>
) : DefaultRenderersFactory(context) {

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>
    ) {
        val builder = MediaCodecVideoRenderer.Builder(context)
            .setCodecAdapterFactory(codecAdapterFactory)
            .setMediaCodecSelector(mediaCodecSelector)
            .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
            .setEnableDecoderFallback(enableDecoderFallback)
            .setEventHandler(eventHandler)
            .setEventListener(eventListener)
            .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
        out.add(ClipVideoRenderer(builder, frameClips))
    }
}
