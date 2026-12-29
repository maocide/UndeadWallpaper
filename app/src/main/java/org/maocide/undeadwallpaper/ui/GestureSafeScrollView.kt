// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView

/**
 * A NestedScrollView that intercepts touch events at the bottom of the screen
 * within the system gesture zone. This prevents child views (like Sliders)
 * from instantly responding to ACTION_DOWN when the user is trying to swipe home.
 */
class GestureSafeScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : NestedScrollView(context, attrs, defStyleAttr) {

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val insets = ViewCompat.getRootWindowInsets(this)
            val gestureBottomInset = insets?.getInsets(WindowInsetsCompat.Type.systemGestures())?.bottom ?: 0

            if (gestureBottomInset > 0) {
                val windowHeight = rootView.height

                // If the touch is within the gesture inset area at the bottom of the window,
                // intercept it so child views do not receive the ACTION_DOWN.
                // Using rootView.height natively respects split-screen or multi-window modes.
                if (ev.rawY >= (windowHeight - gestureBottomInset)) {
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }
}
