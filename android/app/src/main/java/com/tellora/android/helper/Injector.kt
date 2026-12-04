package com.tellora.android.helper

import android.os.PowerManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.tellora.android.mirror.RemoteInput

/**
 * Turns `mirror_input` into Android input events on a display (in the helper,
 * as the shell user, which holds INJECT_EVENTS).
 */
internal class Injector {

    /** Where events go: the display and its current logical size. */
    class Target(val displayId: Int, val width: Int, val height: Int)

    private var downTime = 0L
    private var fingerDown = false
    private val keyMap: KeyCharacterMap by lazy { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD) }

    fun handle(input: RemoteInput, target: Target) {
        when (input) {
            is RemoteInput.Touch -> touch(input, target)
            is RemoteInput.Scroll -> scroll(input, target)
            is RemoteInput.Key -> key(input, target.displayId)
            is RemoteInput.Text -> text(input.text, target.displayId)
            RemoteInput.Wake -> wake(target)
        }
    }

    private fun touch(input: RemoteInput.Touch, target: Target) {
        val now = SystemClock.uptimeMillis()
        val action = when (input.action) {
            RemoteInput.TouchAction.DOWN -> {
                // A down while a finger is already down (a lost "up"): lift it first.
                if (fingerDown) motion(MotionEvent.ACTION_CANCEL, input.x, input.y, target, now)
                downTime = now
                fingerDown = true
                MotionEvent.ACTION_DOWN
            }
            RemoteInput.TouchAction.MOVE -> if (fingerDown) MotionEvent.ACTION_MOVE else return
            RemoteInput.TouchAction.UP -> if (fingerDown) MotionEvent.ACTION_UP else return
            RemoteInput.TouchAction.CANCEL -> if (fingerDown) MotionEvent.ACTION_CANCEL else return
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) fingerDown = false
        motion(action, input.x, input.y, target, now)
    }

    private fun motion(action: Int, x: Double, y: Double, target: Target, now: Long) {
        val (px, py) = RemoteInput.toDisplay(x, y, target.width, target.height)
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = px; this.y = py; pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f; size = 1f
        }
        val event = MotionEvent.obtain(
            downTime, now, action, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        ShellEnvironment.inject(event, target.displayId)
        event.recycle()
    }

    private fun scroll(input: RemoteInput.Scroll, target: Target) {
        val now = SystemClock.uptimeMillis()
        val (px, py) = RemoteInput.toDisplay(input.x, input.y, target.width, target.height)
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val coords = MotionEvent.PointerCoords().apply {
            x = px; y = py
            setAxisValue(MotionEvent.AXIS_VSCROLL, input.dy)
            setAxisValue(MotionEvent.AXIS_HSCROLL, input.dx)
        }
        val event = MotionEvent.obtain(
            now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        ShellEnvironment.inject(event, target.displayId)
        event.recycle()
    }

    private fun key(input: RemoteInput.Key, displayId: Int) {
        when (input.action) {
            RemoteInput.KeyAction.DOWN -> keyEvent(KeyEvent.ACTION_DOWN, input.code, input.meta, displayId)
            RemoteInput.KeyAction.UP -> keyEvent(KeyEvent.ACTION_UP, input.code, input.meta, displayId)
            RemoteInput.KeyAction.PRESS -> {
                keyEvent(KeyEvent.ACTION_DOWN, input.code, input.meta, displayId)
                keyEvent(KeyEvent.ACTION_UP, input.code, input.meta, displayId)
            }
        }
    }

    private fun keyEvent(action: Int, code: Int, meta: Int, displayId: Int) {
        val now = SystemClock.uptimeMillis()
        val event = KeyEvent(now, now, action, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        ShellEnvironment.inject(event, displayId)
    }

    /** Types [text] with the virtual keyboard map; characters it can't produce are skipped (the app pastes those). */
    private fun text(text: String, displayId: Int) {
        for (c in text) {
            val events = keyMap.getEvents(charArrayOf(c)) ?: continue
            for (event in events) ShellEnvironment.inject(event, displayId)
        }
    }

    /** Turns the screen on and swipes up past the lock screen (a PIN or pattern still has to be entered). */
    private fun wake(target: Target) {
        val context = ShellEnvironment.context
        val power = context.getSystemService(PowerManager::class.java)
        if (!power.isInteractive) {
            keyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_WAKEUP, 0, 0)
            keyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_WAKEUP, 0, 0)
            SystemClock.sleep(500)
        }
        if (target.displayId != 0 || !ShellEnvironment.isKeyguardLocked()) return
        swipe(0.5, 0.85, 0.5, 0.35, target)
    }

    /** A straight finger swipe over about 250 ms. */
    private fun swipe(x0: Double, y0: Double, x1: Double, y1: Double, target: Target) {
        val steps = 10
        downTime = SystemClock.uptimeMillis()
        motion(MotionEvent.ACTION_DOWN, x0, y0, target, downTime)
        for (i in 1..steps) {
            SystemClock.sleep(25)
            val t = i.toDouble() / steps
            motion(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, target, SystemClock.uptimeMillis())
        }
        motion(MotionEvent.ACTION_UP, x1, y1, target, SystemClock.uptimeMillis())
        fingerDown = false
    }
}
