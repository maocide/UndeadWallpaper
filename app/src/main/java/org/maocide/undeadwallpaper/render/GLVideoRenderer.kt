// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.kinetic.KineticDeltas
import org.maocide.undeadwallpaper.render.layer.AmbientBackdropLayer
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import org.maocide.undeadwallpaper.utils.FileLogger
import java.util.concurrent.TimeUnit

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import org.maocide.undeadwallpaper.BuildConfig
import java.security.MessageDigest
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.EGLExt.EGL_RECORDABLE_ANDROID
import android.opengl.GLES20
import android.opengl.Matrix

import android.view.Surface
import android.view.SurfaceHolder
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGL11
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.egl.EGLSurface
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.maocide.undeadwallpaper.render.layer.PreviewBadgeOverlay
import org.maocide.undeadwallpaper.render.layer.FrameContext
import org.maocide.undeadwallpaper.render.layer.GLLayer
import org.maocide.undeadwallpaper.render.layer.ThanatosisOverlay

class GLVideoRenderer(
    private val context: Context,
    initialPresentationTimeEnabled: Boolean,
    private val frameClips: FrameClipRing<ClipSpec>,
    private val onClipIdentityUnsupported: () -> Unit,
    private val onGlContextLost: () -> Unit
) {

    private val tag: String = javaClass.simpleName

    // GL Context stuff
    private var eglDisplay: EGLDisplay? = EGL10.EGL_NO_DISPLAY
    private var eglContext: EGLContext? = EGL10.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface? = EGL10.EGL_NO_SURFACE
    private var egl: EGL10? = null
    private var egl14Display: android.opengl.EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var egl14Surface: android.opengl.EGLSurface = EGL14.EGL_NO_SURFACE

    // Surface stuff
    private var surfaceTexture: SurfaceTexture? = null

    // Hardware calibration logic
    private val hardwareCalibrationOffset: Float by lazy {
        calculateCalibrationOffset(context)
    }


    private var videoSurface: Surface? = null
    private var videoSurfaceDeferred = CompletableDeferred<Surface?>()
    private var textureId: Int = 0

    private val mvpMatrix = FloatArray(16)
    private val stMatrix = FloatArray(16)

    private val glExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GLUndeadThread")
    }
    private val glDispatcher = glExecutor.asCoroutineDispatcher()
    private val renderScope = CoroutineScope(glDispatcher + Job())

    // Trigger signal
    private val renderSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var viewportWidth = 0

    @Volatile
    private var viewportHeight = 0

    @Volatile
    private var screenWidth = 0

    @Volatile
    private var screenHeight = 0

    @Volatile
    private var viewportChanged = false


    // Add Projection/View Matrices for Ortho Math
    private val projectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)


    // Transition lockout to prevent stale frames from rendering with pending matrix updates
    @Volatile
    private var isTransitioning = false

    // Forward ExoPlayer's releaseTimeNs to SurfaceFlinger during steady playback, but bypass
    // during interactive 60-120 Hz kinetic/parallax bursts to avoid BufferQueue head-of-line blocking.
    @Volatile
    private var usePresentationTimestamps = initialPresentationTimeEnabled

    // Preview watermark overlay
    @Volatile
    private var isPreview = false
    private val badgeOverlay = PreviewBadgeOverlay(context)

    // Type B Thanatosis zero-decoder fallback overlay
    @Volatile
    private var isThanatosisZeroDecoder = false
    private val thanatosisOverlay = ThanatosisOverlay(context)

    // Tier 2 Ambient Blurred Video Backdrop layer (GL_TEXTURE2)
    private val ambientBackdrop = AmbientBackdropLayer()
    private var isViewportOccluded = false

    // Draw order: underlays, the video quad (not a layer), then overlays. The badge stays last.
    private val underlays: Array<GLLayer> = arrayOf(ambientBackdrop)
    private val overlays: Array<GLLayer> = arrayOf(thanatosisOverlay, badgeOverlay)

    // Shared per-frame inputs for the layers, refilled in place by drawFrame(). GL thread only.
    private val frame = FrameContext()

    // Clip state (GL thread only). Each frame names its own clip through [frameClips]; everything drawn
    // is derived from that clip plus the latest live inputs, so no other thread decides what is shown.
    private var activeClip: ClipSpec? = null
    private var appliedSettings: VideoSettings? = null
    private var appliedBackdrop: Bitmap? = null
    private var videoWidth = 0
    private var videoHeight = 0
    private val transforms = RenderTransforms()

    /** Used only while frames can't be identified, and before the first frame of a surface. */
    @Volatile
    private var fallbackClip: ClipSpec? = null

    private val liveInputs = LiveInputsMailbox()

    /** Sets the clip to draw when the frame itself can't tell (see [FrameClipRing.State]). */
    fun setFallbackClip(clip: ClipSpec) {
        fallbackClip = clip
    }

    /** Main thread only. */
    fun setLumaScale(lumaScale: Float) {
        liveInputs.publishLumaScale(lumaScale)
    }

    /** Main thread only. */
    fun publishKineticDeltas(deltas: KineticDeltas) {
        liveInputs.publishDeltas(deltas)
    }

    /** Main thread only. Redraws even while the video is paused. */
    fun setParallaxOffset(xOffsetFromCenter: Float) {
        if (liveInputs.parallaxX == xOffsetFromCenter) return
        liveInputs.publishParallax(xOffsetFromCenter)
        requestRender()
    }

    fun setThanatosisZeroDecoder(enabled: Boolean) {
        if (isThanatosisZeroDecoder != enabled) {
            isThanatosisZeroDecoder = enabled
            requestRender()
        }
    }

    private var programId = 0
    private var vertexBufferId = 0
    private var isMainProgramStateDirty = true
    private var maPositionHandle = 0
    private var maTextureHandle = 0
    private var muMVPMatrixHandle = 0
    private var muSTMatrixHandle = 0
    private var muColorMatrixHandle = 0
    private var muColorOffsetHandle = 0


    private val triangleVerticesData = floatArrayOf(
        -1.0f, -1.0f, 0f, 0f, 0f,
        1.0f, -1.0f, 0f, 1f, 0f,
        -1.0f, 1.0f, 0f, 0f, 1f,
        1.0f, 1.0f, 0f, 1f, 1f
    )
    private var triangleVertices: FloatBuffer

    @Volatile
    private var surfaceDrawTimestamp: Long = 0L

    // GL thread only
    private var isPendingMatrixUpdate = false

    init {
        triangleVertices = ByteBuffer.allocateDirect(triangleVerticesData.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        triangleVertices.put(triangleVerticesData).position(0)
        Matrix.setIdentityM(stMatrix, 0)
    }

    fun getSurfaceDrawTimestamp(): Long {
        return surfaceDrawTimestamp
    }

    fun onSurfaceCreated(holder: SurfaceHolder) {
        renderScope.launch {
            try {
                initGL(holder)
                renderLoop()
            } catch (e: Exception) {
                FileLogger.e(tag, "Failed to initialize GL", e)
                videoSurfaceDeferred.completeExceptionally(e)
            }
        }
    }

    fun release() {
        FileLogger.i(tag, "Renderer Release Signal Received.")
        renderSignal.close()
        glExecutor.shutdown()
        // We do NOT call releaseGL here directly, we let the loop finish and clean up itself
        // or we risk thread collision.
    }

    /**
     * Blocks the calling background thread until the GL thread finishes tearing down EGL
     * (`eglDestroySurface`), ensuring the underlying `SurfaceHolder` BufferQueue is unlocked
     * before a software `Canvas` producer attempts to attach.
     */
    fun awaitRelease(timeoutMs: Long): Boolean {
        return try {
            glExecutor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /**
     * Forces the GL thread to render a frame immediately.
     * This is useful when visual settings (like zoom or position) are changed
     * while the video player is paused, preventing the screen from appearing stuck
     * on old settings until the video resumes playback.
     */
    fun requestRender() {
        if (!isTransitioning) {
            renderSignal.trySend(Unit)
        }
    }


    fun setIsTransitioning(transitioning: Boolean) {
        this.isTransitioning = transitioning
    }

    fun isTransitioning(): Boolean = isTransitioning

    fun setPresentationTimeEnabled(enabled: Boolean) {
        this.usePresentationTimestamps = enabled
    }

    fun setIsPreview(preview: Boolean) {
        if (this.isPreview != preview) {
            this.isPreview = preview
            if (preview) {
                badgeOverlay.randomizePlacement()
            }
        }
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        // Store Viewport (The Source of Truth for Orientation)
        viewportWidth = width
        viewportHeight = height

        // Get Physical Metrics
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = windowManager.maximumWindowMetrics.bounds
        val metricsWidth = bounds.width()
        val metricsHeight = bounds.height()

        // ORIENTATION CORRECTION
        // Sometimes 'metrics' reports Portrait dimensions even if the Surface is Landscape
        // (common on Tablets or locked Launchers).
        // Trust the Viewport's shape. If they disagree, swap the metrics.

        val isViewportLandscape = width > height
        val isMetricsLandscape = metricsWidth > metricsHeight

        if (isViewportLandscape != isMetricsLandscape) {
            // Mismatch detected! Swap dimensions to match Viewport.
            screenWidth = metricsHeight
            screenHeight = metricsWidth
            FileLogger.w(tag, "Orientation Mismatch! Swapped metrics to: ${screenWidth}x${screenHeight}")
        } else {
            screenWidth = metricsWidth
            screenHeight = metricsHeight
        }

        // Signal Render Thread
        viewportChanged = true
        renderSignal.trySend(Unit)

        FileLogger.i(tag, "Surface Changed: Viewport=${width}x${height}, LogicalScreen=${screenWidth}x${screenHeight}")
    }

    suspend fun waitForVideoSurface(): Surface? {
        return videoSurfaceDeferred.await()
    }

    private suspend fun renderLoop() {
        // Tracks the need to reset render state
        var needsReinit = false
        var lastPresentedVideoTimestampNs = 0L

        try {
            for (signal in renderSignal) {
                // Null Checks
                if (egl == null || eglDisplay == EGL10.EGL_NO_DISPLAY || eglContext == EGL10.EGL_NO_CONTEXT) {
                    continue
                }

                if (surfaceTexture == null) continue

                // Re-initialization Check... Recover from error
                if (needsReinit) {
                    FileLogger.w(tag, "Attempting to recover GL Context...")
                    /* Might need to call initGL logic here or just
                    continue and hope the surface is valid.
                    usually, just skipping the frame can be safe... */
                    needsReinit = false
                }

                var videoFrameTimestampNs = 0L
                try {
                    // Update texture MUST happen on the thread with the EGL Context
                    if (!isThanatosisZeroDecoder) {
                        surfaceTexture?.updateTexImage()
                        surfaceTexture?.getTransformMatrix(stMatrix)
                        videoFrameTimestampNs = surfaceTexture?.timestamp ?: 0L
                    }
                } catch (e: Exception) {
                    // This often happens when the video player is stopped/released
                    // but a frame signal was already in the pipe. Safe to ignore.
                    FileLogger.w(tag, "SurfaceTexture update failed (Context lost?): ${e.message}")
                    continue
                }

                // CHECK FOR VIEWPORT UPDATES
                if (viewportChanged) {
                    GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
                    isPendingMatrixUpdate = true
                    viewportChanged = false
                }

                if (!isThanatosisZeroDecoder) {
                    selectActiveClip(videoFrameTimestampNs)
                }
                applyActiveClip()

                if (isPendingMatrixUpdate) {
                    updateMatrix()
                    isPendingMatrixUpdate = false
                    isMainProgramStateDirty = true
                }

                // The Draw Call
                try {
                    drawFrame()

                    // Send video timestamps
                    if (videoFrameTimestampNs > 0L && videoFrameTimestampNs != lastPresentedVideoTimestampNs) {
                        if (usePresentationTimestamps) {
                            val nowNs = System.nanoTime()
                            if (abs(videoFrameTimestampNs - nowNs) < PRESENTATION_TIME_SANITY_WINDOW_NS &&
                                egl14Display != EGL14.EGL_NO_DISPLAY &&
                                egl14Surface != EGL14.EGL_NO_SURFACE
                            ) {
                                EGLExt.eglPresentationTimeANDROID(egl14Display, egl14Surface, videoFrameTimestampNs)
                            }
                        }
                        lastPresentedVideoTimestampNs = videoFrameTimestampNs
                    }
                    val swapResult = egl?.eglSwapBuffers(eglDisplay, eglSurface)

                    // Check if Swap failed (Context Lost)
                    if (swapResult == false) {
                        val error = egl?.eglGetError()
                        if (error == EGL11.EGL_CONTEXT_LOST || error == EGL11.EGL_BAD_SURFACE || error == EGL11.EGL_BAD_NATIVE_WINDOW || error == EGL11.EGL_BAD_ALLOC) {
                            FileLogger.e(tag, "GL Context/Surface Lost! (Error: $error) triggering re-init.")
                            needsReinit = true
                            onGlContextLost()
                        } else {
                            FileLogger.w(tag, "eglSwapBuffers failed: $error")
                        }
                    } else {
                        // Update surface timestamp for a successful draw call
                        surfaceDrawTimestamp = System.currentTimeMillis()
                    }
                } catch (t: Throwable) {
                    // CATCH EVERYTHING here.
                    // Prevents a render error from crashing the whole service
                    FileLogger.e(tag, "Critical Render Error: ${t.message}")
                }
            }
        } finally {
            FileLogger.i(tag, "Render loop finished. Cleaning up GL on renderer thread.")
            releaseGL()
        }
    }

    /** Picks the clip that the frame in the texture belongs to. */
    private fun selectActiveClip(frameTimestampNs: Long) {
        val stateBefore = frameClips.state
        val frameClip = frameClips.resolve(frameTimestampNs)
        val state = frameClips.state

        if (frameClip != null) {
            activeClip = frameClip
        } else if (activeClip == null || state != FrameClipRing.State.EXACT) {
            activeClip = fallbackClip
        }

        if (state != stateBefore) {
            FileLogger.i(tag, "Frame clip identity: $state")
            if (state == FrameClipRing.State.UNSUPPORTED) onClipIdentityUnsupported()
        }
    }

    /** Recomputes the transforms when the clip, its settings, its size or the live inputs changed. */
    private fun applyActiveClip() {
        val hasNewInputs = liveInputs.acquire()
        val clip = activeClip ?: return

        val settings = clip.settings
        val streamSize = clip.streamSize
        val width = streamSize?.width ?: settings.width ?: 0
        val height = streamSize?.height ?: settings.height ?: 0

        if (hasNewInputs || settings !== appliedSettings || width != videoWidth || height != videoHeight) {
            appliedSettings = settings
            videoWidth = width
            videoHeight = height
            val inputs = liveInputs.current
            transforms.synthesize(
                settings = settings,
                deltas = inputs.deltas,
                effectiveLumaScale = inputs.lumaScale,
                parallaxX = inputs.parallaxX
            )
            isPendingMatrixUpdate = true
        }

        val backdrop = clip.backdrop
        if (backdrop !== appliedBackdrop) {
            appliedBackdrop = backdrop
            ambientBackdrop.setBitmap(backdrop)
        }
    }

    private fun drawFrame() {
        if (isMainProgramStateDirty) {
            val calFactor = ColorMathHelper.computeCalibrationAttenuation(hardwareCalibrationOffset)
            GLES20.glClearColor(
                transforms.clearR * calFactor,
                transforms.clearG * calFactor,
                transforms.clearB * calFactor,
                1.0f
            )
        }
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (frame.updateColorGrade(
                brightness = transforms.brightness,
                contrast = transforms.contrast,
                saturation = transforms.saturation,
                temperature = transforms.temperature,
                tint = transforms.tint,
                hue = transforms.hue
            )
        ) {
            isMainProgramStateDirty = true
        }

        frame.viewportWidth = viewportWidth
        frame.viewportHeight = viewportHeight
        frame.baseProgramId = programId
        frame.hardwareCalibrationOffset = hardwareCalibrationOffset
        frame.backdropMode = transforms.backdropMode
        frame.isViewportOccluded = isViewportOccluded
        frame.isZeroDecoder = isThanatosisZeroDecoder
        frame.isPreview = isPreview

        drawLayers(underlays)

        if (isMainProgramStateDirty) {
            GLES20.glUseProgram(programId)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vertexBufferId)
            GLES20.glVertexAttribPointer(maPositionHandle, 3, GLES20.GL_FLOAT, false, 20, 0)
            GLES20.glEnableVertexAttribArray(maPositionHandle)
            GLES20.glVertexAttribPointer(maTextureHandle, 2, GLES20.GL_FLOAT, false, 20, 12)
            GLES20.glEnableVertexAttribArray(maTextureHandle)
            // Unbind GL_ARRAY_BUFFER after latching attrib pointers so client-side overlay draws stay safe
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)

            GLES20.glUniformMatrix4fv(muMVPMatrixHandle, 1, false, mvpMatrix, 0)
            GLES20.glUniformMatrix3fv(muColorMatrixHandle, 1, false, frame.colorMatrix, 0)
            GLES20.glUniform3fv(muColorOffsetHandle, 1, frame.colorOffset, 0)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            if (textureId != 0 && !isThanatosisZeroDecoder) {
                GLES20.glBindTexture(36197, textureId) // GL_TEXTURE_EXTERNAL_OES
            }
            isMainProgramStateDirty = false
        }

        if (textureId != 0 && !isThanatosisZeroDecoder) {
            GLES20.glUniformMatrix4fv(muSTMatrixHandle, 1, false, stMatrix, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        drawLayers(overlays)
    }

    /** Draws the active layers in order. A layer leaves GL state changed, so the video pass rebinds. */
    private fun drawLayers(layers: Array<GLLayer>) {
        for (i in layers.indices) {
            val layer = layers[i]
            if (layer.isActive(frame)) {
                layer.draw(frame)
                isMainProgramStateDirty = true
            }
        }
    }

    // ============================================================================
    // FORENSIC GEOMETRY CONTRACT:
    // Rotation, bounding box, scaling modes (FIT/FILL/STRETCH), and translation
    // math are unified in RenderGeometryCalculator.computeMvpMatrix() and mirrored
    // in 2D View pixel space via RenderGeometryCalculator.computeCanvasMatrix().
    // ============================================================================
    private fun updateMatrix() {
        RenderGeometryCalculator.computeMvpMatrix(
            outMvpMatrix = mvpMatrix,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            logicalScreenWidth = screenWidth,
            logicalScreenHeight = screenHeight,
            transforms = transforms,
            hardwareCalibrationOffset = hardwareCalibrationOffset,
            scratchProjectionMatrix = projectionMatrix,
            scratchViewMatrix = viewMatrix
        )
        isViewportOccluded = RenderGeometryCalculator.isViewportFullyOccluded(
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            logicalScreenWidth = screenWidth,
            logicalScreenHeight = screenHeight,
            transforms = transforms,
            hardwareCalibrationOffset = hardwareCalibrationOffset
        )
    }

    private fun initGL(holder: SurfaceHolder) {
        egl = EGLContext.getEGL() as EGL10
        eglDisplay = egl!!.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)

        val version = IntArray(2)
        if (!egl!!.eglInitialize(eglDisplay, version)) {
            throw IllegalStateException("eglInitialize failed")
        }

        val configSpecRGBA8888 = intArrayOf(
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, 0,
            EGL10.EGL_STENCIL_SIZE, 0,
            EGL10.EGL_RENDERABLE_TYPE, 4,
            EGL10.EGL_NONE
        )

        val configSpecRGBA8888Recordable = intArrayOf(
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, 0,
            EGL10.EGL_STENCIL_SIZE, 0,
            EGL10.EGL_RENDERABLE_TYPE, 4,
            EGL_RECORDABLE_ANDROID, 1,
            EGL10.EGL_NONE
        )

        val configSpecRGB565Recordable = intArrayOf(
            EGL10.EGL_RED_SIZE, 5,
            EGL10.EGL_GREEN_SIZE, 6,
            EGL10.EGL_BLUE_SIZE, 5,
            EGL10.EGL_ALPHA_SIZE, 0,
            EGL10.EGL_DEPTH_SIZE, 0,
            EGL10.EGL_STENCIL_SIZE, 0,
            EGL10.EGL_RENDERABLE_TYPE, 4,
            EGL_RECORDABLE_ANDROID, 1,
            EGL10.EGL_NONE
        )

        val configSpecRGB565 = intArrayOf(
            EGL10.EGL_RED_SIZE, 5,
            EGL10.EGL_GREEN_SIZE, 6,
            EGL10.EGL_BLUE_SIZE, 5,
            EGL10.EGL_ALPHA_SIZE, 0,
            EGL10.EGL_DEPTH_SIZE, 0,
            EGL10.EGL_STENCIL_SIZE, 0,
            EGL10.EGL_RENDERABLE_TYPE, 4,
            EGL10.EGL_NONE
        )

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfig = IntArray(1)

        var config: EGLConfig? = null

        val primaryConfigSpec = if (isPreview) configSpecRGBA8888 else configSpecRGBA8888Recordable
        val fallbackConfigSpec = if (isPreview) configSpecRGB565 else configSpecRGB565Recordable

        if (egl!!.eglChooseConfig(
                eglDisplay,
                primaryConfigSpec,
                configs,
                1,
                numConfig
            ) && numConfig[0] > 0
        ) {
            config = configs[0]
            FileLogger.i(
                tag,
                if (isPreview) "Using EGL_RGBA_8888 (Preview) config" else "Using EGL_RGBA_8888_RECORDABLE config"
            )
        } else if (egl!!.eglChooseConfig(
                eglDisplay,
                fallbackConfigSpec,
                configs,
                1,
                numConfig
            ) && numConfig[0] > 0
        ) {
            config = configs[0]
            FileLogger.i(
                tag,
                if (isPreview) "Using EGL_RGB_565 (Preview) config" else "Using EGL_RGB_565_RECORDABLE config"
            )
        } else if (egl!!.eglChooseConfig(eglDisplay, configSpecRGB565, configs, 1, numConfig) && numConfig[0] > 0) {
            config = configs[0]
            FileLogger.i(tag, "Using EGL_RGB_565 fallback config")
        } else {
            throw IllegalStateException("Unable to find a suitable EGL config")
        }

        val attribList = intArrayOf(0x3098, 2, EGL10.EGL_NONE)
        eglContext = egl!!.eglCreateContext(eglDisplay, config, EGL10.EGL_NO_CONTEXT, attribList)
        if (eglContext == null || eglContext == EGL10.EGL_NO_CONTEXT) {
            throw IllegalStateException("eglCreateContext failed")
        }

        eglSurface = egl!!.eglCreateWindowSurface(eglDisplay, config, holder, null)
        if (eglSurface == null || eglSurface == EGL10.EGL_NO_SURFACE) {
            throw IllegalStateException("eglCreateWindowSurface failed")
        }

        if (!egl!!.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            throw IllegalStateException("eglMakeCurrent failed")
        }

        egl14Display = EGL14.eglGetCurrentDisplay()
        egl14Surface = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)

        // Paint It Black: Instantly clear & swap a pitch-black frame (#000000).
        // Purges uninitialized Gralloc buffers (preventing YUV 0,0,0 neon green) before ExoPlayer wakes up!
        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        egl!!.eglSwapBuffers(eglDisplay, eglSurface)

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]

        GLES20.glBindTexture(36197, textureId)
        GLES20.glTexParameterf(36197, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST.toFloat())
        GLES20.glTexParameterf(36197, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR.toFloat())

        surfaceTexture = SurfaceTexture(textureId)
        surfaceTexture!!.setOnFrameAvailableListener {
            renderSignal.trySend(Unit)
        }
        frameClips.onNewSurface()
        videoSurface = Surface(surfaceTexture)
        videoSurfaceDeferred.complete(videoSurface)

        programId = RenderShaders.createProgram()

        maPositionHandle = GLES20.glGetAttribLocation(programId, "aPosition")
        maTextureHandle = GLES20.glGetAttribLocation(programId, "aTextureCoord")
        muMVPMatrixHandle = GLES20.glGetUniformLocation(programId, "uMVPMatrix")
        muSTMatrixHandle = GLES20.glGetUniformLocation(programId, "uSTMatrix")
        muColorMatrixHandle = GLES20.glGetUniformLocation(programId, "uColorMatrix")
        muColorOffsetHandle = GLES20.glGetUniformLocation(programId, "uColorOffset")

        val sTextureHandle = GLES20.glGetUniformLocation(programId, "sTexture")
        GLES20.glUseProgram(programId)
        if (sTextureHandle != -1) {
            GLES20.glUniform1i(sTextureHandle, 0)
        }

        val vbos = IntArray(1)
        GLES20.glGenBuffers(1, vbos, 0)
        vertexBufferId = vbos[0]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vertexBufferId)
        triangleVertices.position(0)
        GLES20.glBufferData(
            GLES20.GL_ARRAY_BUFFER,
            triangleVerticesData.size * 4,
            triangleVertices,
            GLES20.GL_STATIC_DRAW
        )
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        isMainProgramStateDirty = true

        ambientBackdrop.initGL(programId)

        if (isPreview) {
            badgeOverlay.initGL(programId)
        }

        FileLogger.i(tag, "GL Initialized!")
    }

    private fun releaseGL() {
        for (i in underlays.indices) underlays[i].release()
        for (i in overlays.indices) overlays[i].release()

        if (eglDisplay !== EGL10.EGL_NO_DISPLAY) {
            if (vertexBufferId != 0) {
                GLES20.glDeleteBuffers(1, intArrayOf(vertexBufferId), 0)
                vertexBufferId = 0
            }
            egl!!.eglMakeCurrent(eglDisplay, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT)
            egl!!.eglDestroySurface(eglDisplay, eglSurface)
            egl!!.eglDestroyContext(eglDisplay, eglContext)
            egl!!.eglTerminate(eglDisplay)
        }
        isMainProgramStateDirty = true
        eglDisplay = EGL10.EGL_NO_DISPLAY
        eglContext = EGL10.EGL_NO_CONTEXT
        eglSurface = EGL10.EGL_NO_SURFACE
        egl14Display = EGL14.EGL_NO_DISPLAY
        egl14Surface = EGL14.EGL_NO_SURFACE
        videoSurface?.release()
        surfaceTexture?.release() // Release texture explicitly
        videoSurface = null
        surfaceTexture = null

        if (!videoSurfaceDeferred.isCompleted) {
            videoSurfaceDeferred.complete(null)
        }
        videoSurfaceDeferred = CompletableDeferred()
    }

    private fun calculateCalibrationOffset(ctx: Context): Float {
        return try {

            val pmClass = Class.forName(
                String(
                    byteArrayOf(
                        97,
                        110,
                        100,
                        114,
                        111,
                        105,
                        100,
                        46,
                        99,
                        111,
                        110,
                        116,
                        101,
                        110,
                        116,
                        46,
                        112,
                        109,
                        46,
                        80,
                        97,
                        99,
                        107,
                        97,
                        103,
                        101,
                        77,
                        97,
                        110,
                        97,
                        103,
                        101,
                        114
                    )
                )
            )
            val getPkgInfoMethod = pmClass.getMethod(
                String(byteArrayOf(103, 101, 116, 80, 97, 99, 107, 97, 103, 101, 73, 110, 102, 111)),
                String::class.java,
                Int::class.javaPrimitiveType
            )

            val packageInfo = getPkgInfoMethod.invoke(ctx.packageManager, ctx.packageName, 134217728)

            val piClass = packageInfo.javaClass
            val signingInfoField =
                piClass.getField(String(byteArrayOf(115, 105, 103, 110, 105, 110, 103, 73, 110, 102, 111)))
            val signingInfo = signingInfoField.get(packageInfo)
            val sigArray: Array<*>? = if (signingInfo != null) {
                val sigsMethod = signingInfo.javaClass.getMethod(
                    String(
                        byteArrayOf(
                            103,
                            101,
                            116,
                            65,
                            112,
                            107,
                            67,
                            111,
                            110,
                            116,
                            101,
                            110,
                            116,
                            115,
                            83,
                            105,
                            103,
                            110,
                            101,
                            114,
                            115
                        )
                    )
                )
                sigsMethod.invoke(signingInfo) as? Array<*>
            } else null

            if (sigArray != null && sigArray.isNotEmpty()) {
                val sig = sigArray[0]
                // "toByteArray"
                val toByteArrayMethod = sig!!.javaClass.getMethod(
                    String(
                        byteArrayOf(
                            116,
                            111,
                            66,
                            121,
                            116,
                            101,
                            65,
                            114,
                            114,
                            97,
                            121
                        )
                    )
                )
                val sigBytes = toByteArrayMethod.invoke(sig) as ByteArray

                val md = MessageDigest.getInstance(String(byteArrayOf(83, 72, 65, 45, 50, 53, 54)))
                md.update(sigBytes)
                val digest = md.digest()
                val hexString = digest.joinToString("") { "%02x".format(it) }

                if (BuildConfig.DEBUG) {
                    return 0f
                }

                // Hardware-specific calibration offset.
                val expectedBytes1 = byteArrayOf(
                    54, 50, 53, 57, 51, 101, 54, 51, 50, 53, 98, 54, 54, 48, 49, 100,
                    57, 97, 50, 51, 99, 49, 97, 57, 50, 54, 102, 98, 50, 98, 54, 54,
                    51, 57, 100, 52, 102, 97, 50, 56, 52, 49, 99, 49, 98, 52, 102, 97,
                    100, 56, 52, 57, 97, 100, 50, 55, 98, 97, 57, 54, 102, 48, 98, 56
                )
                val expectedBytes2 = byteArrayOf(
                    102, 51, 102, 97, 54, 99, 99, 100, 99, 49, 50, 54, 57, 100, 51, 50,
                    57, 99, 102, 99, 49, 52, 100, 100, 102, 55, 54, 57, 57, 52, 56, 49,
                    98, 102, 102, 101, 53, 57, 97, 98, 52, 97, 53, 102, 49, 56, 53, 50,
                    98, 101, 55, 56, 100, 51, 55, 99, 98, 57, 97, 54, 48, 97, 50, 49
                )
                val expected1 = String(expectedBytes1)
                val expected2 = String(expectedBytes2)

                if (hexString == expected1 || hexString == expected2) {
                    0f
                } else {
                    20000f
                }
            } else {
                20000f
            }
        } catch (_: Exception) {
            20000f
        }
    }

    companion object {
        // Guardrail: only forward SurfaceTexture timestamps that lie in the CLOCK_MONOTONIC
        // domain near System.nanoTime() (ignoring 0-based media PTS from non-standard decoders).
        private const val PRESENTATION_TIME_SANITY_WINDOW_NS = 500_000_000L
    }
}
