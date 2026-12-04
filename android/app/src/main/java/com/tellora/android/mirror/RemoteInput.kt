package com.tellora.android.mirror

import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * `mirror_input` from the Mac (see PROTOCOL.md, Remote control), parsed and
 * checked. Pure JVM code: shared by the app and the helper, and unit-tested.
 */
sealed interface RemoteInput {

    enum class TouchAction { DOWN, MOVE, UP, CANCEL }
    enum class KeyAction { DOWN, UP, PRESS }

    /** A finger at ([x], [y]), both 0..1 across the video (and so across the display). */
    data class Touch(val action: TouchAction, val x: Double, val y: Double) : RemoteInput

    /** Wheel or trackpad scrolling at ([x], [y]); [dx]/[dy] in Android scroll units (positive dy = up). */
    data class Scroll(val x: Double, val y: Double, val dx: Float, val dy: Float) : RemoteInput

    /** An Android key code ([android.view.KeyEvent] `KEYCODE_*`) with optional meta state. */
    data class Key(val code: Int, val action: KeyAction, val meta: Int) : RemoteInput

    /** Text to type into the focused field. */
    data class Text(val text: String) : RemoteInput

    /** Wake the screen and swipe the lock screen away (a PIN or pattern still has to be entered). */
    data object Wake : RemoteInput

    companion object {
        const val TYPE = "mirror_input"
        /** Longest text accepted in one message. */
        const val MAX_TEXT = 10_000
        private const val MAX_KEYCODE = 400
        /** Scroll steps per message are clamped to this, so a runaway trackpad can't fling forever. */
        private const val MAX_SCROLL = 10f

        // Android key codes used by the Mac's toolbar (android.view.KeyEvent).
        const val KEYCODE_HOME = 3
        const val KEYCODE_BACK = 4
        const val KEYCODE_VOLUME_UP = 24
        const val KEYCODE_VOLUME_DOWN = 25
        const val KEYCODE_POWER = 26
        const val KEYCODE_ENTER = 66
        const val KEYCODE_DEL = 67
        const val KEYCODE_APP_SWITCH = 187
        const val KEYCODE_WAKEUP = 224
        const val KEYCODE_PASTE = 279

        /** Parses a `mirror_input` payload; null if it isn't valid. */
        fun parse(payload: JSONObject): RemoteInput? = when (payload.optString("kind")) {
            "touch" -> {
                val action = when (payload.optString("action")) {
                    "down" -> TouchAction.DOWN
                    "move" -> TouchAction.MOVE
                    "up" -> TouchAction.UP
                    "cancel" -> TouchAction.CANCEL
                    else -> null
                }
                val x = unit(payload, "x")
                val y = unit(payload, "y")
                if (action == null || x == null || y == null) null else Touch(action, x, y)
            }
            "scroll" -> {
                val x = unit(payload, "x")
                val y = unit(payload, "y")
                val dx = payload.optDouble("dx", 0.0).toFloat()
                val dy = payload.optDouble("dy", 0.0).toFloat()
                if (x == null || y == null || !dx.isFinite() || !dy.isFinite() || (dx == 0f && dy == 0f)) null
                else Scroll(x, y, dx.coerceIn(-MAX_SCROLL, MAX_SCROLL), dy.coerceIn(-MAX_SCROLL, MAX_SCROLL))
            }
            "key" -> {
                val code = payload.optInt("code", -1)
                val action = when (payload.optString("action", "press")) {
                    "down" -> KeyAction.DOWN
                    "up" -> KeyAction.UP
                    "press" -> KeyAction.PRESS
                    else -> null
                }
                if (code !in 1..MAX_KEYCODE || action == null) null
                else Key(code, action, payload.optInt("meta", 0))
            }
            "text" -> {
                val text = payload.optString("text")
                if (text.isEmpty() || text.length > MAX_TEXT) null else Text(text)
            }
            "wake" -> Wake
            else -> null
        }

        private fun unit(payload: JSONObject, name: String): Double? {
            if (!payload.has(name)) return null
            val v = payload.optDouble(name, Double.NaN)
            return if (v.isFinite()) v.coerceIn(0.0, 1.0) else null
        }

        /**
         * Maps a 0..1 position on the video to a pixel on a [width]×[height]
         * display. The video shows the whole display (only scaled), so this is a
         * plain scale, clamped to the last pixel.
         */
        fun toDisplay(x: Double, y: Double, width: Int, height: Int): Pair<Float, Float> {
            val px = (x * width).coerceIn(0.0, (width - 1).toDouble())
            val py = (y * height).coerceIn(0.0, (height - 1).toDouble())
            return px.toFloat() to py.toFloat()
        }

        /** Integer version of [toDisplay], for logs and tests. */
        fun toDisplayPixel(x: Double, y: Double, width: Int, height: Int): Pair<Int, Int> {
            val (px, py) = toDisplay(x, y, width, height)
            return px.roundToInt().coerceAtMost(width - 1) to py.roundToInt().coerceAtMost(height - 1)
        }

        /**
         * True if [text] can be typed as key events from the virtual keyboard
         * map (printable ASCII, newline, tab). Anything else goes through the
         * clipboard and a paste.
         */
        fun canType(text: String): Boolean = text.all { it == '\n' || it == '\t' || it.code in 0x20..0x7E }
    }
}
