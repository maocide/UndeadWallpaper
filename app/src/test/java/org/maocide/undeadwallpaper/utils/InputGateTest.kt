// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2025-2026 maocide

package org.maocide.undeadwallpaper.utils

import android.view.KeyEvent
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maocide.undeadwallpaper.utils.TouchStreamGate.Verdict

class InputGateTest {

    private val finger = intArrayOf(MotionEvent.TOOL_TYPE_FINGER)

    private fun touch(
        isDebug: Boolean = false,
        flags: Int = 0,
        hasDevice: Boolean = true,
        isVirtual: Boolean = false,
        isExternal: Boolean = false,
        fromTouchscreen: Boolean = true,
        toolTypes: IntArray = finger
    ) = InputGate.touchAllowed(isDebug, flags, hasDevice, isVirtual, isExternal, fromTouchscreen, toolTypes)

    // ---------------------------------------------------------------- touch

    @Test
    fun `built-in finger and stylus are accepted`() {
        assertTrue(touch())
        assertTrue(touch(toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_STYLUS)))
        assertTrue(touch(toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_FINGER)))
    }

    @Test
    fun `each rejection reason rejects on its own`() {
        assertFalse("obscured", touch(flags = MotionEvent.FLAG_WINDOW_IS_OBSCURED))
        assertFalse("partially obscured", touch(flags = MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED))
        assertFalse("no device", touch(hasDevice = false))
        assertFalse("virtual (injected, rewritten to -1)", touch(isVirtual = true))
        assertFalse("external", touch(isExternal = true))
        assertFalse("not a touchscreen source (uhid/AOA mouse)", touch(fromTouchscreen = false))
        assertFalse("mouse tool", touch(toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_MOUSE)))
        assertFalse("eraser tool", touch(toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_ERASER)))
        assertFalse("unknown tool (a11y injector)", touch(toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_UNKNOWN)))
        assertFalse("no pointers", touch(toolTypes = intArrayOf()))
    }

    @Test
    fun `one foreign pointer rejects a mixed gesture`() {
        assertFalse(touch(toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_FINGER, MotionEvent.TOOL_TYPE_MOUSE)))
    }

    @Test
    fun `unrelated flags do not reject`() {
        assertTrue(touch(flags = MotionEvent.FLAG_CANCELED))
    }

    @Test
    fun `debug build bypasses the touch gate`() {
        assertTrue(
            touch(
                isDebug = true, flags = MotionEvent.FLAG_WINDOW_IS_OBSCURED, hasDevice = false,
                isVirtual = true, isExternal = true, fromTouchscreen = false,
                toolTypes = intArrayOf(MotionEvent.TOOL_TYPE_MOUSE)
            )
        )
    }

    @Test
    fun `pointer provenance ignores window stacking`() {
        // Wallpaper window: always under the launcher, obscured flags are not consulted
        assertTrue(InputGate.pointerProvenanceAllowed(true, false, false, true, finger))
        assertFalse(InputGate.pointerProvenanceAllowed(true, true, false, true, finger))
        assertFalse(InputGate.pointerProvenanceAllowed(false, false, false, true, finger))
        assertFalse(InputGate.pointerProvenanceAllowed(true, false, false, false, finger))
    }

    // ---------------------------------------------------------------- display

    @Test
    fun `only the built-in display accepts input`() {
        assertTrue(InputGate.displayAllowed(0))
        assertFalse("secondary / virtual display", InputGate.displayAllowed(1))
        assertFalse("scrcpy --new-display style id", InputGate.displayAllowed(7))
        assertFalse("invalid display", InputGate.displayAllowed(-1))
        assertFalse("window not attached / unknown display", InputGate.displayAllowed(null))
    }

    // ---------------------------------------------------------------- keys

    private fun key(keyCode: Int, soft: Boolean = false, editText: Boolean = false, isDebug: Boolean = false) =
        InputGate.keyAllowed(isDebug, keyCode, if (soft) KeyEvent.FLAG_SOFT_KEYBOARD else 0, editText)

    @Test
    fun `back and volume always pass`() {
        for (code in intArrayOf(
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE
        )) {
            assertTrue("hardware $code", key(code))
            assertTrue("soft $code", key(code, soft = true))
        }
    }

    @Test
    fun `soft keyboard typing passes only into an EditText`() {
        assertTrue(key(KeyEvent.KEYCODE_A, soft = true, editText = true))
        assertTrue(key(KeyEvent.KEYCODE_DEL, soft = true, editText = true))
        assertTrue(key(KeyEvent.KEYCODE_ENTER, soft = true, editText = true))
        assertFalse(key(KeyEvent.KEYCODE_A, soft = true, editText = false))
        assertFalse(key(KeyEvent.KEYCODE_ENTER, soft = true, editText = false))
        assertFalse(key(KeyEvent.KEYCODE_TAB, soft = true, editText = false))
    }

    @Test
    fun `hardware keys are dropped whatever has focus`() {
        // uhid / AOA / built-in keyboards and `input keyevent` / `input text` carry no soft flag
        for (code in intArrayOf(
            KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_DEL,
            KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START,
            KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_PASTE
        )) {
            assertFalse("$code, no focus", key(code))
            assertFalse("$code, EditText focus", key(code, editText = true))
        }
    }

    @Test
    fun `debug build bypasses the key gate`() {
        assertTrue(key(KeyEvent.KEYCODE_TAB, isDebug = true))
        assertTrue(key(KeyEvent.KEYCODE_ENTER, isDebug = true))
    }

    // ---------------------------------------------------------------- gesture stream

    @Test
    fun `accepted gesture passes through to UP`() {
        val g = TouchStreamGate()
        assertEquals(Verdict.PASS, g.verdict(MotionEvent.ACTION_DOWN, true))
        assertEquals(Verdict.PASS, g.verdict(MotionEvent.ACTION_MOVE, true))
        assertEquals(Verdict.PASS, g.verdict(MotionEvent.ACTION_UP, true))
        assertEquals("stream closed after UP", Verdict.DROP, g.verdict(MotionEvent.ACTION_MOVE, true))
    }

    @Test
    fun `rejected DOWN drops the whole gesture`() {
        val g = TouchStreamGate()
        assertEquals(Verdict.DROP, g.verdict(MotionEvent.ACTION_DOWN, false))
        assertEquals(Verdict.DROP, g.verdict(MotionEvent.ACTION_MOVE, true))
        assertEquals(Verdict.DROP, g.verdict(MotionEvent.ACTION_UP, true))
    }

    @Test
    fun `gesture turning invalid is cancelled once then dropped`() {
        val g = TouchStreamGate()
        assertEquals(Verdict.PASS, g.verdict(MotionEvent.ACTION_DOWN, true))
        assertEquals(Verdict.CANCEL, g.verdict(MotionEvent.ACTION_POINTER_DOWN, false))
        assertEquals(Verdict.DROP, g.verdict(MotionEvent.ACTION_MOVE, true))
        assertEquals(Verdict.DROP, g.verdict(MotionEvent.ACTION_UP, true))
    }

    @Test
    fun `a new valid DOWN reopens the stream`() {
        val g = TouchStreamGate()
        g.verdict(MotionEvent.ACTION_DOWN, false)
        assertEquals(Verdict.PASS, g.verdict(MotionEvent.ACTION_DOWN, true))
        assertEquals(Verdict.PASS, g.verdict(MotionEvent.ACTION_CANCEL, true))
        assertEquals(Verdict.DROP, g.verdict(MotionEvent.ACTION_MOVE, true))
    }
}
