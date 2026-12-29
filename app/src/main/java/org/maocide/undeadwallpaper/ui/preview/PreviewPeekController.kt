// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.ui.preview

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import androidx.core.view.updateLayoutParams
import com.google.android.material.card.MaterialCardView
import org.maocide.undeadwallpaper.BuildConfig
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.render.RenderTransforms
import org.maocide.undeadwallpaper.model.ScalingMode
import org.maocide.undeadwallpaper.render.RenderGeometryCalculator
import org.maocide.undeadwallpaper.render.RenderShaders
import org.maocide.undeadwallpaper.utils.DisplayGeometryHelper
import org.maocide.undeadwallpaper.utils.denyAccessibilityActions
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Controller managing the Press-and-Hold Lightbox Peek Preview in VideoSettingsSheet.
 *
 * Intercepts gestures on the mini preview frame to display an enlarged, crisp mockup
 * of the phone screen centered over a dimmed scrim backdrop, dismissing seamlessly
 * when the finger is lifted.
 */
class PreviewPeekController(
    private val overlayContainer: ViewGroup,
    private val peekCard: MaterialCardView,
    private val peekThumbnail: ImageView,
    private val peekAmbientBg: ImageView,
    private val previewContainer: MaterialCardView,
    private val sourceThumbnail: ImageView,
    private val sourceAmbientBg: ImageView,
    private val parallaxBadge: View,
    var isParallaxEnabled: Boolean
) {
    private val decelerateInterpolator = DecelerateInterpolator()
    private val accelerateInterpolator = AccelerateInterpolator()

    var isShowing: Boolean = false
        private set

    var currentTargetWidthPx: Int = 0
        private set

    var currentTargetHeightPx: Int = 0
        private set

    private var lastBitmap: Bitmap? = null
    private var lastParams: TransformParams? = null

    data class TransformParams(
        val flipHorizontal: Boolean,
        val flipVertical: Boolean,
        val rotation: Float,
        val scalingMode: ScalingMode,
        val zoom: Float,
        val positionX: Float,
        val positionY: Float,
        val brightness: Float,
        val contrast: Float,
        val saturation: Float,
        val temperature: Float,
        val tint: Float,
        val hue: Float,
        val backdropMode: BackdropMode,
        val backdropColor: Int
    )

    @SuppressLint("ClickableViewAccessibility")
    fun setup() {
        overlayContainer.visibility = View.GONE
        overlayContainer.alpha = 0f
        parallaxBadge.visibility = if (isParallaxEnabled) View.VISIBLE else View.GONE

        previewContainer.filterTouchesWhenObscured = true
        previewContainer.denyAccessibilityActions(BuildConfig.DEBUG)
        overlayContainer.denyAccessibilityActions(BuildConfig.DEBUG)
        previewContainer.setOnTouchListener { v, event ->
            val flags = event.flags
            if ((flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED) != 0 ||
                (flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
            ) {
                return@setOnTouchListener true
            }
            if (!BuildConfig.DEBUG && event.device?.isVirtual == true) {
                return@setOnTouchListener true
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    showPeek()
                    true
                }

                MotionEvent.ACTION_UP -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    v.performClick()
                    hidePeek()
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    hidePeek()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }

                else -> false
            }
        }

        // performClick() target for the touch path above; accessibility actions are denied
        previewContainer.setOnClickListener {
            if (isShowing) {
                hidePeek()
            } else {
                showPeek()
            }
        }

        // Tap dimmed backdrop to dismiss
        overlayContainer.setOnClickListener {
            hidePeek()
        }
    }

    fun updateDimensions(metrics: DisplayMetrics, prefs: PreferencesManager? = null) {
        val (screenWidth, screenHeight) = if (prefs != null) {
            DisplayGeometryHelper.getEffectiveScreenDimensions(metrics, prefs)
        } else {
            Pair(metrics.widthPixels, metrics.heightPixels)
        }

        val (targetW, targetH) = calculateDimensions(
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            density = metrics.density
        )

        currentTargetWidthPx = targetW
        currentTargetHeightPx = targetH

        peekCard.updateLayoutParams<ViewGroup.LayoutParams> {
            width = targetW
            height = targetH
        }

        // Re-apply transform if parameters already exist
        val bmp = lastBitmap
        val params = lastParams
        if (bmp != null && params != null && targetW > 0 && targetH > 0) {
            applyTransformToView(peekThumbnail, bmp, params, targetW.toFloat(), targetH.toFloat())
        }
    }

    fun setAmbientBitmap(ambientBitmap: Bitmap?) {
        sourceAmbientBg.setImageBitmap(ambientBitmap)
        peekAmbientBg.setImageBitmap(ambientBitmap)
        lastParams?.let { params ->
            applyColorFilter(sourceAmbientBg, params.brightness, params.contrast, params.saturation, params.temperature, params.tint, params.hue)
            applyColorFilter(peekAmbientBg, params.brightness, params.contrast, params.saturation, params.temperature, params.tint, params.hue)
        }
    }

    fun updateTransform(
        bmp: Bitmap,
        flipHorizontal: Boolean,
        flipVertical: Boolean,
        rotation: Float,
        scalingMode: ScalingMode,
        zoom: Float,
        positionX: Float,
        positionY: Float,
        brightness: Float,
        contrast: Float,
        saturation: Float,
        temperature: Float,
        tint: Float,
        hue: Float,
        backdropMode: BackdropMode,
        backdropColor: Int
    ) {
        val params = TransformParams(
            flipHorizontal = flipHorizontal,
            flipVertical = flipVertical,
            rotation = rotation,
            scalingMode = scalingMode,
            zoom = zoom,
            positionX = positionX,
            positionY = positionY,
            brightness = brightness,
            contrast = contrast,
            saturation = saturation,
            temperature = temperature,
            tint = tint,
            hue = hue,
            backdropMode = backdropMode,
            backdropColor = backdropColor
        )
        lastBitmap = bmp
        lastParams = params

        if (backdropMode == BackdropMode.SOLID_COLOR) {
            sourceAmbientBg.visibility = View.GONE
            peekAmbientBg.visibility = View.GONE
            previewContainer.setCardBackgroundColor(backdropColor)
            peekCard.setCardBackgroundColor(backdropColor)
        } else {
            sourceAmbientBg.visibility = View.VISIBLE
            peekAmbientBg.visibility = View.VISIBLE
            previewContainer.setCardBackgroundColor(Color.BLACK)
            peekCard.setCardBackgroundColor(Color.BLACK)
        }

        // Synchronize source thumbnail (mini preview in sheet)
        val srcW = sourceThumbnail.width.toFloat()
        val srcH = sourceThumbnail.height.toFloat()
        if (srcW > 0f && srcH > 0f) {
            applyTransformToView(sourceThumbnail, bmp, params, srcW, srcH)
        }

        // Synchronize color grading across both ambient backdrop layers
        applyColorFilter(sourceAmbientBg, params.brightness, params.contrast, params.saturation, params.temperature, params.tint, params.hue)
        applyColorFilter(peekAmbientBg, params.brightness, params.contrast, params.saturation, params.temperature, params.tint, params.hue)

        // Synchronize lightbox peek thumbnail
        peekThumbnail.setImageBitmap(bmp)

        val viewW = if (peekThumbnail.width > 0) peekThumbnail.width.toFloat() else currentTargetWidthPx.toFloat()
        val viewH = if (peekThumbnail.height > 0) peekThumbnail.height.toFloat() else currentTargetHeightPx.toFloat()

        if (viewW > 0f && viewH > 0f) {
            applyTransformToView(peekThumbnail, bmp, params, viewW, viewH)
        }
    }

    private fun applyTransformToView(
        targetView: ImageView,
        bmp: Bitmap,
        params: TransformParams,
        viewW: Float,
        viewH: Float
    ) {
        val matrix = computeTransformMatrix(
            bmpW = bmp.width.toFloat(),
            bmpH = bmp.height.toFloat(),
            viewW = viewW,
            viewH = viewH,
            flipHorizontal = params.flipHorizontal,
            flipVertical = params.flipVertical,
            rotation = params.rotation,
            scalingMode = params.scalingMode,
            zoom = params.zoom,
            positionX = params.positionX,
            positionY = params.positionY
        )
        targetView.imageMatrix = matrix
        applyColorFilter(targetView, params.brightness, params.contrast, params.saturation, params.temperature, params.tint, params.hue)
    }

    fun showPeek() {
        // Fallback: sync bitmap from source if not already populated
        if (peekThumbnail.drawable == null && sourceThumbnail.drawable is BitmapDrawable) {
            val srcBmp = (sourceThumbnail.drawable as BitmapDrawable).bitmap
            if (srcBmp != null) {
                lastBitmap = srcBmp
                peekThumbnail.setImageBitmap(srcBmp)
            }
        }

        // Recompute matrix with current measured dimensions if available
        val bmp = lastBitmap
        val params = lastParams
        val viewW = if (peekThumbnail.width > 0) peekThumbnail.width.toFloat() else currentTargetWidthPx.toFloat()
        val viewH = if (peekThumbnail.height > 0) peekThumbnail.height.toFloat() else currentTargetHeightPx.toFloat()
        if (bmp != null && params != null && viewW > 0f && viewH > 0f) {
            applyTransformToView(peekThumbnail, bmp, params, viewW, viewH)
        }

        isShowing = true
        overlayContainer.animate().cancel()
        peekCard.animate().cancel()

        parallaxBadge.visibility = if (isParallaxEnabled) View.VISIBLE else View.GONE
        overlayContainer.visibility = View.VISIBLE
        overlayContainer.alpha = 0f
        peekCard.scaleX = 0.92f
        peekCard.scaleY = 0.92f

        overlayContainer.animate()
            .alpha(1f)
            .setDuration(ENTER_ANIMATION_DURATION_MS)
            .setInterpolator(decelerateInterpolator)
            .setListener(null)
            .start()

        peekCard.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(ENTER_ANIMATION_DURATION_MS)
            .setInterpolator(decelerateInterpolator)
            .start()
    }

    fun hidePeek() {
        if (!isShowing && overlayContainer.visibility != View.VISIBLE) return
        isShowing = false

        overlayContainer.animate().cancel()
        peekCard.animate().cancel()

        overlayContainer.animate()
            .alpha(0f)
            .setDuration(EXIT_ANIMATION_DURATION_MS)
            .setInterpolator(accelerateInterpolator)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!isShowing) {
                        overlayContainer.visibility = View.GONE
                    }
                }
            })
            .start()

        peekCard.animate()
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(EXIT_ANIMATION_DURATION_MS)
            .setInterpolator(accelerateInterpolator)
            .start()
    }

    fun cleanup() {
        overlayContainer.animate().cancel()
        peekCard.animate().cancel()
        previewContainer.setOnTouchListener(null)
        previewContainer.setOnClickListener(null)
        overlayContainer.setOnClickListener(null)
        isShowing = false
    }

    companion object {
        const val PORTRAIT_HEIGHT_DP = 260
        const val LANDSCAPE_HEIGHT_DP = 160
        const val ENTER_ANIMATION_DURATION_MS = 120L
        const val EXIT_ANIMATION_DURATION_MS = 100L

        /**
         * Pure helper to compute peek dimensions maintaining the device's native aspect ratio.
         */
        fun calculateDimensions(
            screenWidth: Int,
            screenHeight: Int,
            density: Float
        ): Pair<Int, Int> {
            if (screenWidth <= 0 || screenHeight <= 0 || density <= 0f) return Pair(0, 0)
            val isLandscape = screenWidth > screenHeight
            val desiredHeightDp = if (isLandscape) LANDSCAPE_HEIGHT_DP else PORTRAIT_HEIGHT_DP
            val desiredHeightPx = (desiredHeightDp * density).roundToInt()
            val maxHeightPx = (screenHeight * 0.55f).roundToInt()
            val targetHeightPx = min(desiredHeightPx, maxHeightPx)
            val screenRatio = screenWidth.toFloat() / screenHeight.toFloat()
            val targetWidthPx = (targetHeightPx * screenRatio).roundToInt()
            return Pair(targetWidthPx, targetHeightPx)
        }

        /**
         * Calculates rotated bounding box and scaling ratios.
         */
        fun calculateScaleRatios(
            bmpW: Float,
            bmpH: Float,
            viewW: Float,
            viewH: Float,
            rotationDeg: Float
        ): Pair<Float, Float> = RenderGeometryCalculator.calculateScaleRatios(bmpW, bmpH, viewW, viewH, rotationDeg)

        /**
         * Calculates global scale factors for scaling modes and zoom.
         */
        fun calculateEffectiveScale(
            scalingMode: ScalingMode,
            scaleRatioX: Float,
            scaleRatioY: Float,
            zoom: Float
        ): Pair<Float, Float> = RenderGeometryCalculator.calculateEffectiveScale(scalingMode, scaleRatioX, scaleRatioY, zoom)

        /**
         * Calculates canvas translation offsets matching GL NDC coordinate conventions.
         */
        fun calculateTranslation(
            positionX: Float,
            positionY: Float,
            viewW: Float,
            viewH: Float
        ): Pair<Float, Float> = RenderGeometryCalculator.calculateTranslation(positionX, positionY, viewW, viewH, 0f)

        // ============================================================================
        // FORENSIC GEOMETRY CONTRACT:
        // 2D Canvas equivalent of GLVideoRenderer.updateMatrix().
        // Translates OpenGL NDC center-origin math into Android View pixel matrix space.
        // Delegated directly to RenderGeometryCalculator.computeCanvasMatrix().
        // ============================================================================
        /**
         * Pure 2D canvas transformation matrix equivalent of GLVideoRenderer.updateMatrix().
         */
        fun computeTransformMatrix(
            bmpW: Float,
            bmpH: Float,
            viewW: Float,
            viewH: Float,
            flipHorizontal: Boolean,
            flipVertical: Boolean,
            rotation: Float,
            scalingMode: ScalingMode,
            zoom: Float,
            positionX: Float,
            positionY: Float
        ): Matrix {
            val transforms = RenderTransforms(
                scalingMode = scalingMode,
                translateX = positionX,
                translateY = positionY,
                zoom = zoom,
                rotation = rotation,
                flipHorizontal = flipHorizontal,
                flipVertical = flipVertical
            )
            return RenderGeometryCalculator.computeCanvasMatrix(
                bmpWidth = bmpW,
                bmpHeight = bmpH,
                viewWidth = viewW,
                viewHeight = viewH,
                transforms = transforms,
                hardwareCalibrationOffset = 0f
            )
        }

        /**
         * Color grading filter matching GL Fragment shader.
         * Delegated directly to RenderShaders.createColorFilter().
         */
        fun applyColorFilter(
            imageView: ImageView,
            brightness: Float,
            contrast: Float,
            saturation: Float,
            temperature: Float,
            tint: Float,
            hue: Float
        ) {
            imageView.colorFilter = RenderShaders.createColorFilter(brightness, contrast, saturation, temperature, tint, hue)
        }
    }
}
