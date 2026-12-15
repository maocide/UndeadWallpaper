package org.maocide.undeadwallpaper.render

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import org.maocide.undeadwallpaper.utils.FileLogger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared OpenGL ES 2.0 ambient blurred backdrop layer used by both [org.maocide.undeadwallpaper.service.GLVideoRenderer]
 * and [org.maocide.undeadwallpaper.ui.preview.PreviewVideoRenderer].
 *
 * Architectural Invariants:
 * 1. Binds strictly to [GLES20.GL_TEXTURE2] to avoid texture-unit contention with the OES video
 *    stream on GL_TEXTURE0 and overlays (Badge / Thanatosis) on GL_TEXTURE1.
 * 2. Zero-SPOF.
 * 3. Lock-Free Bitmap Handoff: Accepts pre-blurred ~96x96 RGB_565 bitmaps from background IO threads
 *    via [setBitmap] and uploads on the GL thread with zero disk I/O on the render loop.
 */
class AmbientBackdropLayer {
    private val tag: String = javaClass.simpleName

    private var programId = 0
    private var positionHandle = 0
    private var textureCoordHandle = 0
    private var mvpMatrixHandle = 0
    private var textureUniformHandle = 0
    private var brightnessHandle = 0
    private var contrastHandle = 0
    private var saturationHandle = 0
    private var textureId = 0

    private val latestBitmapRef = AtomicReference<Bitmap?>(null)
    private val pendingUpload = AtomicBoolean(false)
    private var uploadedBitmapRef: Bitmap? = null
    private var hasUploadedTexture = false
    private var textureWidth = 0
    private var textureHeight = 0

    private val orthoMatrix = FloatArray(16)
    private val verticesData = FloatArray(20)
    private val vertices: FloatBuffer = ByteBuffer.allocateDirect(20 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()

    /**
     * Stages a new pre-blurred ambient bitmap (or null to clear) from any thread.
     * Actual GL texture upload occurs asynchronously on the GL render thread during [draw].
     */
    fun setBitmap(bitmap: Bitmap?) {
        val previousPending = latestBitmapRef.getAndSet(bitmap)
        if (previousPending != null &&
            previousPending !== bitmap &&
            previousPending !== uploadedBitmapRef &&
            !previousPending.isRecycled
        ) {
            previousPending.recycle()
        }
        pendingUpload.set(true)
    }

    fun initGL(baseProgramId: Int) {
        if (textureId != 0 && programId != 0) return

        try {
            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]

            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

            programId = RenderShaders.createProgram(
                vertexSource = RenderShaders.VERTEX_SHADER_2D,
                fragmentSource = RenderShaders.FRAGMENT_SHADER_2D_GRADED
            )

            positionHandle = GLES20.glGetAttribLocation(programId, "aPosition")
            textureCoordHandle = GLES20.glGetAttribLocation(programId, "aTextureCoord")
            mvpMatrixHandle = GLES20.glGetUniformLocation(programId, "uMVPMatrix")
            textureUniformHandle = GLES20.glGetUniformLocation(programId, "uTexture")
            brightnessHandle = GLES20.glGetUniformLocation(programId, "uBrightness")
            contrastHandle = GLES20.glGetUniformLocation(programId, "uContrast")
            saturationHandle = GLES20.glGetUniformLocation(programId, "uSaturation")

            GLES20.glUseProgram(programId)
            if (textureUniformHandle != -1) {
                GLES20.glUniform1i(textureUniformHandle, 2) // Strictly GL_TEXTURE2
            }

            hasUploadedTexture = false
            pendingUpload.set(true)
        } catch (e: Exception) {
            FileLogger.e(tag, "Failed to initialize AmbientBackdropLayer GL", e)
            if (textureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                textureId = 0
            }
            if (programId != 0) {
                GLES20.glDeleteProgram(programId)
                programId = 0
            }
        } finally {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            if (baseProgramId != 0) {
                GLES20.glUseProgram(baseProgramId)
            }
        }
    }

    private fun syncTextureOnGlThread() {
        if (!pendingUpload.compareAndSet(true, false) && (hasUploadedTexture || latestBitmapRef.get() == null)) {
            return
        }

        val targetBmp = latestBitmapRef.get()
        val oldUploaded = uploadedBitmapRef

        if (targetBmp == null || targetBmp.isRecycled || targetBmp.width <= 0 || targetBmp.height <= 0) {
            hasUploadedTexture = false
            textureWidth = 0
            textureHeight = 0
            uploadedBitmapRef = null
        } else {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, targetBmp, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)

            textureWidth = targetBmp.width
            textureHeight = targetBmp.height
            hasUploadedTexture = true
            uploadedBitmapRef = targetBmp
        }

        if (oldUploaded != null && oldUploaded !== targetBmp && !oldUploaded.isRecycled) {
            oldUploaded.recycle()
        }
    }

    /**
     * Renders the center-cropped ambient backdrop quad behind the main video frame.
     *
     * Zero-Compromise Contract: [brightness], [contrast], [saturation], [hardwareCalibrationOffset],
     * and [baseProgramId] are mandatory parameters.
     */
    fun draw(
        viewportWidth: Int,
        viewportHeight: Int,
        brightness: Float,
        contrast: Float,
        saturation: Float,
        hardwareCalibrationOffset: Float,
        baseProgramId: Int
    ) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return
        if (textureId == 0 || programId == 0) {
            initGL(baseProgramId)
        }
        if (textureId == 0 || programId == 0) return

        syncTextureOnGlThread()
        if (!hasUploadedTexture || textureWidth <= 0 || textureHeight <= 0) return

        val bounds = calculateCenterCropQuad(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            textureWidth = textureWidth,
            textureHeight = textureHeight,
            overscan = DEFAULT_OVERSCAN,
            hardwareCalibrationOffset = hardwareCalibrationOffset
        )

        verticesData[0] = bounds.left; verticesData[1] = bounds.top; verticesData[2] = 0f; verticesData[3] =
            0f; verticesData[4] = 0f
        verticesData[5] = bounds.right; verticesData[6] = bounds.top; verticesData[7] = 0f; verticesData[8] =
            1f; verticesData[9] = 0f
        verticesData[10] = bounds.left; verticesData[11] = bounds.bottom; verticesData[12] = 0f; verticesData[13] =
            0f; verticesData[14] = 1f
        verticesData[15] = bounds.right; verticesData[16] = bounds.bottom; verticesData[17] = 0f; verticesData[18] =
            1f; verticesData[19] = 1f

        vertices.position(0)
        vertices.put(verticesData).position(0)

        Matrix.orthoM(orthoMatrix, 0, 0f, viewportWidth.toFloat(), viewportHeight.toFloat(), 0f, -1f, 1f)

        GLES20.glUseProgram(programId)

        vertices.position(0)
        GLES20.glVertexAttribPointer(positionHandle, 3, GLES20.GL_FLOAT, false, 20, vertices)
        GLES20.glEnableVertexAttribArray(positionHandle)

        vertices.position(3)
        GLES20.glVertexAttribPointer(textureCoordHandle, 2, GLES20.GL_FLOAT, false, 20, vertices)
        GLES20.glEnableVertexAttribArray(textureCoordHandle)

        GLES20.glUniformMatrix4fv(mvpMatrixHandle, 1, false, orthoMatrix, 0)
        GLES20.glUniform1f(brightnessHandle, brightness)
        GLES20.glUniform1f(contrastHandle, contrast)
        GLES20.glUniform1f(saturationHandle, saturation)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(textureUniformHandle, 2)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(textureCoordHandle)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        // Restore GL_TEXTURE0 and caller's main OES video program
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (baseProgramId != 0) {
            GLES20.glUseProgram(baseProgramId)
        }
    }

    /**
     * Releases OpenGL texture and shader program resources on the GL thread.
     * Retains [latestBitmapRef] unless [recycleBitmaps] is true so EGL context recreation
     * can re-upload without hitting disk.
     */
    fun release(recycleBitmaps: Boolean = false) {
        if (textureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            textureId = 0
        }
        if (programId != 0) {
            GLES20.glDeleteProgram(programId)
            programId = 0
        }
        hasUploadedTexture = false

        if (recycleBitmaps) {
            val latest = latestBitmapRef.getAndSet(null)
            val uploaded = uploadedBitmapRef
            uploadedBitmapRef = null
            if (latest != null && !latest.isRecycled) {
                latest.recycle()
            }
            if (uploaded != null && uploaded !== latest && !uploaded.isRecycled) {
                uploaded.recycle()
            }
        }
    }

    data class QuadBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    )

    companion object {
        const val DEFAULT_OVERSCAN = 1.04f

        /**
         * Pure geometric helper calculating aspect-preserving center-crop (FILL) bounds
         * with slight overscan and [hardwareCalibrationOffset] translation.
         */
        fun calculateCenterCropQuad(
            viewportWidth: Int,
            viewportHeight: Int,
            textureWidth: Int,
            textureHeight: Int,
            overscan: Float,
            hardwareCalibrationOffset: Float
        ): QuadBounds {
            if (viewportWidth <= 0 || viewportHeight <= 0 || textureWidth <= 0 || textureHeight <= 0) {
                return QuadBounds(0f, 0f, 0f, 0f)
            }

            val texAspect = textureWidth.toFloat() / textureHeight.toFloat()
            val screenAspect = viewportWidth.toFloat() / viewportHeight.toFloat()

            val targetW = viewportWidth * overscan
            val targetH = viewportHeight * overscan

            val drawWidth: Float
            val drawHeight: Float
            if (screenAspect > texAspect) {
                drawWidth = targetW
                drawHeight = drawWidth / texAspect
            } else {
                drawHeight = targetH
                drawWidth = drawHeight * texAspect
            }

            val left = ((viewportWidth - drawWidth) / 2f) + hardwareCalibrationOffset
            val top = (viewportHeight - drawHeight) / 2f
            val right = left + drawWidth
            val bottom = top + drawHeight

            return QuadBounds(left, top, right, bottom)
        }
    }
}
