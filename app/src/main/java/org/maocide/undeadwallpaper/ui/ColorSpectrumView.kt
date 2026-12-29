// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import org.maocide.undeadwallpaper.BuildConfig
import org.maocide.undeadwallpaper.utils.ColorMathHelper
import kotlin.math.roundToInt

/**
 * Compact 2D 3-stop Lightness color spectrum picker (`44dp` recommended height).
 *
 * Renders a GPU-accelerated [ComposeShader] combining a 360-degree horizontal Hue sweep
 * with a vertical 3-stop Lightness gradient (White top -> Pure Hue middle -> Pitch Black bottom)
 * so every hue, pastel tint, and deep shade including `#FFFFFF` and `#000000` can be picked
 * on a single 2D surface without a separate brightness slider.
 */
class ColorSpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class SpectrumMode {
        FULL_2D,
        HUE_BAR_1D
    }

    private val density = resources.displayMetrics.density
    private val cornerRadiusPx = 10f * density
    private val reticleRadiusPx = 7.5f * density
    private val reticleStrokeWidthPx = 2f * density
    private val borderStrokeWidthPx = 1f * density
    private val default2DHeightPx = (44f * density).roundToInt()
    private val default1DHeightPx = (28f * density).roundToInt()

    private var mode: SpectrumMode = SpectrumMode.FULL_2D

    private val spectrumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = borderStrokeWidthPx
        color = 0x44FFFFFF
    }
    private val reticleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val reticleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = reticleStrokeWidthPx
    }

    private val spectrumRect = RectF()

    private var xNorm: Float = 0f
    private var yNorm: Float = 1f
    private var currentColor: Int = ColorMathHelper.DEFAULT_BACKDROP_COLOR
    private var downTimeMs: Long = 0L
    private var lastCommitTimeMs: Long = 0L

    /** Fired continuously while dragging (or when [setColor] is called with `notify = true`). */
    var onColorChanged: ((color: Int, fromUser: Boolean) -> Unit)? = null

    /** Fired once when the user lifts their finger after picking a color. */
    var onColorCommitted: ((color: Int) -> Unit)? = null

    init {
        filterTouchesWhenObscured = true
        isClickable = true
        isFocusable = true
    }

    fun getColor(): Int = currentColor

    /**
     * Switches between full 2D Hue × Lightness ([SpectrumMode.FULL_2D]) and
     * 1D horizontal Hue-only pill bar ([SpectrumMode.HUE_BAR_1D]).
     */
    fun setMode(newMode: SpectrumMode) {
        if (mode == newMode) return
        mode = newMode
        if (mode == SpectrumMode.HUE_BAR_1D) {
            yNorm = 0.5f
        }
        rebuildShader(width, height)
        requestLayout()
        invalidate()
    }

    /**
     * Programmatically sets the selected ARGB color and snaps the reticle to its
     * corresponding spectrum coordinates without triggering feedback loops.
     */
    fun setColor(argb: Int, notify: Boolean = false) {
        val opaque = (0xFF shl 24) or (argb and 0xFFFFFF)
        val (nx, ny) = ColorMathHelper.argbToSpectrumCoordinates(opaque)
        currentColor = opaque
        xNorm = nx
        yNorm = if (mode == SpectrumMode.HUE_BAR_1D) 0.5f else ny
        invalidate()
        if (notify) {
            onColorChanged?.invoke(currentColor, false)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val heightSize = MeasureSpec.getSize(heightMeasureSpec)
        val preferredHeight = if (mode == SpectrumMode.HUE_BAR_1D) default1DHeightPx else default2DHeightPx
        val height = when (heightMode) {
            MeasureSpec.EXACTLY -> heightSize
            MeasureSpec.AT_MOST -> minOf(preferredHeight, heightSize)
            else -> preferredHeight
        }
        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShader(w, h)
    }

    private fun rebuildShader(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return

        val halfBorder = borderStrokeWidthPx * 0.5f
        spectrumRect.set(halfBorder, halfBorder, w - halfBorder, h - halfBorder)

        val hueShader = LinearGradient(
            0f,
            0f,
            w.toFloat(),
            0f,
            HUE_STOPS,
            null,
            Shader.TileMode.CLAMP
        )
        spectrumPaint.shader = if (mode == SpectrumMode.HUE_BAR_1D) {
            hueShader
        } else {
            val lightnessShader = LinearGradient(
                0f,
                0f,
                0f,
                h.toFloat(),
                LIGHTNESS_STOPS,
                LIGHTNESS_POSITIONS,
                Shader.TileMode.CLAMP
            )
            ComposeShader(hueShader, lightnessShader, PorterDuff.Mode.SRC_OVER)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val radius = if (mode == SpectrumMode.HUE_BAR_1D) height * 0.5f else cornerRadiusPx
        canvas.drawRoundRect(spectrumRect, radius, radius, spectrumPaint)
        canvas.drawRoundRect(spectrumRect, radius, radius, borderPaint)

        val pad = reticleRadiusPx + reticleStrokeWidthPx
        val usableW = (width - 2f * pad).coerceAtLeast(1f)
        val usableH = (height - 2f * pad).coerceAtLeast(1f)
        val cx = pad + xNorm.coerceIn(0f, 1f) * usableW
        val cy = if (mode == SpectrumMode.HUE_BAR_1D) {
            height * 0.5f
        } else {
            pad + yNorm.coerceIn(0f, 1f) * usableH
        }

        reticleFillPaint.color = currentColor
        reticleStrokePaint.color = ColorMathHelper.getContrastingStrokeColor(currentColor)

        canvas.drawCircle(cx, cy, reticleRadiusPx, reticleFillPaint)
        canvas.drawCircle(cx, cy, reticleRadiusPx, reticleStrokePaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val flags = event.flags
        if ((flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED) != 0 ||
            (flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
        ) {
            return false
        }
        if (!BuildConfig.DEBUG && event.device?.isVirtual == true) {
            return false
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTimeMs = SystemClock.uptimeMillis()
                parent?.requestDisallowInterceptTouchEvent(true)
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                updateFromTouch(event.x, event.y)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, event.y)
                return true
            }

            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val tapDuration = SystemClock.uptimeMillis() - downTimeMs
                val nowRealtime = SystemClock.elapsedRealtime()
                if (!BuildConfig.DEBUG && (tapDuration < MIN_TAP_DURATION_MS || !hasWindowFocus())) {
                    return true
                }
                updateFromTouch(event.x, event.y)
                performClick()
                if (nowRealtime - lastCommitTimeMs >= COMMIT_DEBOUNCE_MS) {
                    lastCommitTimeMs = nowRealtime
                    onColorCommitted?.invoke(currentColor)
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateFromTouch(touchX: Float, touchY: Float) {
        if (width <= 0 || height <= 0) return
        xNorm = (touchX / width.toFloat()).coerceIn(0.0f, 1.0f)
        yNorm = if (mode == SpectrumMode.HUE_BAR_1D) {
            0.5f
        } else {
            (touchY / height.toFloat()).coerceIn(0.0f, 1.0f)
        }
        val newColor = ColorMathHelper.spectrumCoordinatesToArgb(xNorm, yNorm)
        currentColor = newColor
        invalidate()
        onColorChanged?.invoke(newColor, true)
    }

    companion object {
        private const val MIN_TAP_DURATION_MS = 10L
        private const val COMMIT_DEBOUNCE_MS = 250L

        private val HUE_STOPS = intArrayOf(
            0xFFFF0000.toInt(),
            0xFFFFFF00.toInt(),
            0xFF00FF00.toInt(),
            0xFF00FFFF.toInt(),
            0xFF0000FF.toInt(),
            0xFFFF00FF.toInt(),
            0xFFFF0000.toInt()
        )
        private val LIGHTNESS_STOPS = intArrayOf(
            0xFFFFFFFF.toInt(),
            0x00808080,
            0xFF000000.toInt()
        )
        private val LIGHTNESS_POSITIONS = floatArrayOf(0.0f, 0.5f, 1.0f)
    }
}
