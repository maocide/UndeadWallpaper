// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.utils

import android.content.DialogInterface
import android.os.Bundle
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeProviderCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Touch-only input policy for every app window.
 *
 * Accepted: the built-in touchscreen (finger, stylus), Back, volume keys, and soft-keyboard keys
 * typed into a focused EditText. Everything else is dropped in release builds: injected events
 * (the dispatcher rewrites them to the virtual device since Android 12), mouse / touchpad / wheel
 * (uhid, AOA, OTG), hardware keyboards (a uhid keyboard is indistinguishable from built-in key
 * devices, so keys are judged by class, not by device), obscured touches, and accessibility
 * actions on protected controls. Debug builds bypass the device/source/key checks for lab
 * automation, never the display check: input to an app window off the built-in display (virtual,
 * secondary, `scrcpy --new-display`, moved tasks) is always dropped.
 *
 * Verdicts are pure functions on primitives so they can be unit-tested on the JVM.
 */
object InputGate {

    private const val OBSCURED_FLAGS =
        MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED

    /** App windows accept input only on the built-in display. Unknown display = rejected. */
    fun displayAllowed(displayId: Int?): Boolean = displayId == Display.DEFAULT_DISPLAY

    /**
     * Device provenance of a pointer event, independent of window stacking: a real, internal,
     * touchscreen device whose every pointer is a finger or stylus.
     */
    fun pointerProvenanceAllowed(
        hasDevice: Boolean,
        isVirtual: Boolean,
        isExternal: Boolean,
        fromTouchscreen: Boolean,
        toolTypes: IntArray
    ): Boolean {
        if (!hasDevice || isVirtual || isExternal || !fromTouchscreen) return false
        if (toolTypes.isEmpty()) return false
        return toolTypes.all { it == MotionEvent.TOOL_TYPE_FINGER || it == MotionEvent.TOOL_TYPE_STYLUS }
    }

    /** Full verdict for a touch event delivered to an app window. */
    fun touchAllowed(
        isDebug: Boolean,
        flags: Int,
        hasDevice: Boolean,
        isVirtual: Boolean,
        isExternal: Boolean,
        fromTouchscreen: Boolean,
        toolTypes: IntArray
    ): Boolean {
        if (isDebug) return true
        if ((flags and OBSCURED_FLAGS) != 0) return false
        return pointerProvenanceAllowed(hasDevice, isVirtual, isExternal, fromTouchscreen, toolTypes)
    }

    /**
     * Allowlist verdict for a key event, device-agnostic. Back and volume pass; a soft-keyboard key
     * passes only while an EditText holds focus. A forged soft-keyboard flag cannot move focus off
     * a non-text view, because navigation and activation keys are judged by the same rule.
     */
    fun keyAllowed(isDebug: Boolean, keyCode: Int, flags: Int, focusIsEditText: Boolean): Boolean {
        if (isDebug) return true
        return when (keyCode) {
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE -> true

            else -> (flags and KeyEvent.FLAG_SOFT_KEYBOARD) != 0 && focusIsEditText
        }
    }
}

/**
 * Per-gesture state for a gated window. The verdict is taken at ACTION_DOWN; a rejected DOWN drops
 * the whole gesture, and an accepted gesture that turns invalid mid-stream is cancelled once so the
 * view hierarchy never holds a DOWN without a terminal event.
 */
class TouchStreamGate {
    enum class Verdict { PASS, DROP, CANCEL }

    private var streamOpen = false

    fun verdict(actionMasked: Int, allowed: Boolean): Verdict {
        if (actionMasked == MotionEvent.ACTION_DOWN) {
            streamOpen = allowed
            return if (allowed) Verdict.PASS else Verdict.DROP
        }
        if (!streamOpen) return Verdict.DROP
        if (!allowed) {
            streamOpen = false
            return Verdict.CANCEL
        }
        if (actionMasked == MotionEvent.ACTION_UP || actionMasked == MotionEvent.ACTION_CANCEL) {
            streamOpen = false
        }
        return Verdict.PASS
    }
}

fun MotionEvent.hasTouchscreenProvenance(): Boolean {
    val dev = device
    return InputGate.pointerProvenanceAllowed(
        hasDevice = dev != null,
        isVirtual = dev?.isVirtual == true,
        isExternal = dev?.isExternal == true,
        fromTouchscreen = isFromSource(InputDevice.SOURCE_TOUCHSCREEN),
        toolTypes = IntArray(pointerCount) { getToolType(it) }
    )
}

fun MotionEvent.isGateAllowed(isDebug: Boolean): Boolean {
    val dev = device
    return InputGate.touchAllowed(
        isDebug = isDebug,
        flags = flags,
        hasDevice = dev != null,
        isVirtual = dev?.isVirtual == true,
        isExternal = dev?.isExternal == true,
        fromTouchscreen = isFromSource(InputDevice.SOURCE_TOUCHSCREEN),
        toolTypes = IntArray(pointerCount) { getToolType(it) }
    )
}

fun KeyEvent.isGateAllowed(isDebug: Boolean, focused: View?): Boolean =
    InputGate.keyAllowed(isDebug, keyCode, flags, focused is EditText)

/**
 * Applies the gate in front of a window's dispatch. Shared by activities (overriding their own
 * dispatch methods) and dialogs ([InputGateWindowCallback]).
 *
 * @param displayIdOf current display of the gated window, read per event so a task moved to another
 *                    display after launch is caught without relying on lifecycle callbacks.
 */
class InputGateDispatcher(private val isDebug: Boolean, private val displayIdOf: () -> Int?) {
    private val touchStream = TouchStreamGate()

    private fun onBuiltInDisplay(): Boolean = InputGate.displayAllowed(displayIdOf())

    fun dispatchTouch(event: MotionEvent, deliver: (MotionEvent) -> Boolean): Boolean =
        when (touchStream.verdict(event.actionMasked, onBuiltInDisplay() && event.isGateAllowed(isDebug))) {
            TouchStreamGate.Verdict.PASS -> deliver(event)
            TouchStreamGate.Verdict.DROP -> true
            TouchStreamGate.Verdict.CANCEL -> {
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                try {
                    deliver(cancel)
                } finally {
                    cancel.recycle()
                }
                true
            }
        }

    /** Hover, wheel, joystick and trackball carry no accepted input in release builds. */
    fun dispatchNonTouchMotion(event: MotionEvent, deliver: (MotionEvent) -> Boolean): Boolean =
        if (isDebug && onBuiltInDisplay()) deliver(event) else true

    fun dispatchKey(event: KeyEvent, focused: View?, deliver: (KeyEvent) -> Boolean): Boolean =
        if (onBuiltInDisplay() && event.isGateAllowed(isDebug, focused)) deliver(event) else true
}

class InputGateWindowCallback(
    private val delegate: Window.Callback,
    private val window: Window,
    private val gate: InputGateDispatcher
) : Window.Callback by delegate {

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        gate.dispatchTouch(event, delegate::dispatchTouchEvent)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        gate.dispatchNonTouchMotion(event, delegate::dispatchGenericMotionEvent)

    override fun dispatchTrackballEvent(event: MotionEvent): Boolean =
        gate.dispatchNonTouchMotion(event, delegate::dispatchTrackballEvent)

    // Shortcuts are only tried after dispatchKeyEvent returns false; dropped keys return true.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        gate.dispatchKey(event, window.currentFocus, delegate::dispatchKeyEvent)
}

/** Wraps the window's current callback (dialogs: install after create(), before show()). */
fun Window.installInputGate(isDebug: Boolean) {
    val current = requireNotNull(callback) { "Window has no callback to gate" }
    check(current !is InputGateWindowCallback) { "Input gate already installed on this window" }
    callback = InputGateWindowCallback(current, this, InputGateDispatcher(isDebug) { decorView.display?.displayId })
}

/**
 * Blocks input focus for the whole window (release builds). The first navigation key (Tab / DPAD,
 * any keyboard: shell, uhid, AOA) never reaches [Window.Callback.dispatchKeyEvent]: ViewRootImpl
 * consumes it earlier to leave touch mode and hands focus to the first focusable view. With
 * descendants blocked there is nothing to hand it to. Touch input does not need focus.
 *
 * Only for windows without text fields: an EditText inside can no longer take focus or open the
 * keyboard. Windows with text entry (the settings sheet) rely on the key gate alone.
 */
fun Window.blockKeyboardFocus(isDebug: Boolean) {
    if (isDebug) return
    val decor = decorView as? ViewGroup
        ?: error("Window decor view is not a ViewGroup: ${decorView.javaClass.name}")
    decor.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
}

/**
 * Refuses every accessibility action on this view and exposes no virtual node provider (removes
 * Slider / Chip virtual children as action targets). Nodes stay readable.
 */
fun View.denyAccessibilityActions(isDebug: Boolean) {
    if (isDebug) return
    ViewCompat.setAccessibilityDelegate(this, DenyAllAccessibilityActions)
}

private object DenyAllAccessibilityActions : AccessibilityDelegateCompat() {
    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean = false
    override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProviderCompat? = null
}

/**
 * Shows a Material alert dialog behind the input gate: overlays hidden, window gated, and the
 * buttons refusing accessibility actions.
 */
fun MaterialAlertDialogBuilder.showGated(isDebug: Boolean): AlertDialog {
    val dialog = create()
    val window = requireNotNull(dialog.window) { "AlertDialog has no window" }
    window.setHideOverlayWindows(true)
    window.installInputGate(isDebug)
    dialog.show()
    for (which in intArrayOf(
        DialogInterface.BUTTON_POSITIVE,
        DialogInterface.BUTTON_NEGATIVE,
        DialogInterface.BUTTON_NEUTRAL
    )) {
        requireNotNull(dialog.getButton(which)) { "AlertDialog button $which missing after show()" }
            .denyAccessibilityActions(isDebug)
    }
    return dialog
}
