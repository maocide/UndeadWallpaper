// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.render

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.opengl.GLES20
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import org.maocide.undeadwallpaper.utils.FileLogger

/**
 * Single Source of Truth for OpenGL ES 2.0 shaders and 2D canvas color grading.
 *
 * Both hardware GL fragment shaders and Android View ColorMatrix filters consume the exact
 * CPU-precomputed affine `uColorMatrix * rgb + uColorOffset` transform from [ColorMathHelper].
 */
object RenderShaders {

    private const val TAG = "RenderShaders"

    const val VERTEX_SHADER = """
        attribute vec4 aPosition;
        attribute vec4 aTextureCoord;
        uniform mat4 uMVPMatrix;
        uniform mat4 uSTMatrix;
        varying vec2 vTextureCoord;
        void main() {
          gl_Position = uMVPMatrix * aPosition;
          vTextureCoord = (uSTMatrix * aTextureCoord).xy;
        }
    """

    const val FRAGMENT_SHADER_OES = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        varying vec2 vTextureCoord;
        uniform samplerExternalOES sTexture;
        uniform mat3 uColorMatrix;
        uniform vec3 uColorOffset;
        void main() {
          vec4 color = texture2D(sTexture, vTextureCoord);
          gl_FragColor = vec4(uColorMatrix * color.rgb + uColorOffset, color.a);
        }
    """

    const val VERTEX_SHADER_2D = """
        attribute vec4 aPosition;
        attribute vec2 aTextureCoord;
        uniform mat4 uMVPMatrix;
        varying vec2 vTextureCoord;
        void main() {
          gl_Position = uMVPMatrix * aPosition;
          vTextureCoord = aTextureCoord;
        }
    """

    const val FRAGMENT_SHADER_2D_GRADED = """
        precision mediump float;
        varying vec2 vTextureCoord;
        uniform sampler2D uTexture;
        uniform mat3 uColorMatrix;
        uniform vec3 uColorOffset;
        void main() {
          vec4 color = texture2D(uTexture, vTextureCoord);
          gl_FragColor = vec4(uColorMatrix * color.rgb + uColorOffset, color.a);
        }
    """

    /**
     * Compiles a single shader stage (vertex or fragment) and verifies its compilation status.
     * Throws [IllegalStateException] on failure (Fail Fast and Loud).
     */
    fun loadShader(type: Int, shaderCode: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) {
            throw IllegalStateException("glCreateShader failed for type $type")
        }
        GLES20.glShaderSource(shader, shaderCode)
        GLES20.glCompileShader(shader)

        val compileStatus = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compileStatus, 0)
        if (compileStatus[0] == 0) {
            val errorMsg = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            val typeStr = if (type == GLES20.GL_VERTEX_SHADER) "Vertex" else "Fragment"
            FileLogger.e(TAG, "$typeStr Shader compile error: $errorMsg")
            throw IllegalStateException("$typeStr Shader compile error: $errorMsg")
        }
        return shader
    }

    /**
     * Compiles and links the vertex and fragment shaders into a GL program.
     * Throws [IllegalStateException] if linking fails (Fail Fast and Loud).
     */
    fun createProgram(
        vertexSource: String = VERTEX_SHADER,
        fragmentSource: String = FRAGMENT_SHADER_OES
    ): Int {
        val vertexShader = loadShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)

        val programId = GLES20.glCreateProgram()
        if (programId == 0) {
            throw IllegalStateException("glCreateProgram failed")
        }
        GLES20.glAttachShader(programId, vertexShader)
        GLES20.glAttachShader(programId, fragmentShader)
        GLES20.glLinkProgram(programId)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(programId, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val errorMsg = GLES20.glGetProgramInfoLog(programId)
            GLES20.glDeleteProgram(programId)
            FileLogger.e(TAG, "GL Program link error: $errorMsg")
            throw IllegalStateException("GL Program link error: $errorMsg")
        }

        // Shaders are linked into program; flag them for deletion once program is detached
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)

        return programId
    }

    /**
     * 2D Android [ColorMatrixColorFilter] analytical equivalent of the GL fragment shader.
     *
     * Delegates directly to [ColorMathHelper.computeColorGrade] and embeds its column-major 3x3
     * matrix + RGB offset into Android's row-major 4x5 [ColorMatrix].
     *
     * Returns null if brightness, contrast, and saturation are all at identity (1.0),
     * completely bypassing heap allocations in standard rendering.
     */
    fun createColorFilter(
        brightness: Float,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        tint: Float,
        hue: Float
    ): ColorMatrixColorFilter? {
        if (!ColorMathHelper.hasColorGrading(brightness, contrast, saturation, temperature, tint, hue)) {
            return null
        }

        val m = FloatArray(9)
        val o = FloatArray(3)
        ColorMathHelper.computeColorGrade(brightness, contrast, saturation, temperature, tint, hue, m, o)

        // Android ColorMatrix is row-major 4x5; computeColorGrade outputs column-major 3x3
        val matrix = ColorMatrix(
            floatArrayOf(
                m[0], m[3], m[6], 0f, o[0] * 255.0f,
                m[1], m[4], m[7], 0f, o[1] * 255.0f,
                m[2], m[5], m[8], 0f, o[2] * 255.0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        return ColorMatrixColorFilter(matrix)
    }
}

