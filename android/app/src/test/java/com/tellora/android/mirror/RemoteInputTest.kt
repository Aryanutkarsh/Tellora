package com.tellora.android.mirror

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteInputTest {

    private fun parse(json: String) = RemoteInput.parse(JSONObject(json))

    @Test
    fun parsesTouch() {
        assertEquals(RemoteInput.Touch(RemoteInput.TouchAction.DOWN, 0.25, 0.75),
            parse("""{"kind":"touch","action":"down","x":0.25,"y":0.75}"""))
        assertEquals(RemoteInput.TouchAction.MOVE, (parse("""{"kind":"touch","action":"move","x":0,"y":1}""") as RemoteInput.Touch).action)
        assertEquals(RemoteInput.TouchAction.UP, (parse("""{"kind":"touch","action":"up","x":0,"y":1}""") as RemoteInput.Touch).action)
    }

    @Test
    fun clampsTouchOutsideTheVideo() {
        assertEquals(RemoteInput.Touch(RemoteInput.TouchAction.MOVE, 0.0, 1.0),
            parse("""{"kind":"touch","action":"move","x":-0.2,"y":1.4}"""))
    }

    @Test
    fun rejectsBadTouch() {
        assertNull(parse("""{"kind":"touch","action":"tap","x":0.5,"y":0.5}"""))
        assertNull(parse("""{"kind":"touch","action":"down","x":0.5}"""))
        assertNull(parse("""{"kind":"touch","action":"down","x":"left","y":0.5}"""))
        assertNull(parse("""{"kind":"nope"}"""))
        assertNull(parse("""{}"""))
    }

    @Test
    fun parsesScrollAndClampsSpeed() {
        assertEquals(RemoteInput.Scroll(0.5, 0.5, 0f, 1.5f), parse("""{"kind":"scroll","x":0.5,"y":0.5,"dx":0,"dy":1.5}"""))
        assertEquals(RemoteInput.Scroll(0.5, 0.5, -10f, 10f), parse("""{"kind":"scroll","x":0.5,"y":0.5,"dx":-500,"dy":99}"""))
        assertNull(parse("""{"kind":"scroll","x":0.5,"y":0.5,"dx":0,"dy":0}"""))
    }

    @Test
    fun parsesKeys() {
        assertEquals(RemoteInput.Key(RemoteInput.KEYCODE_HOME, RemoteInput.KeyAction.PRESS, 0), parse("""{"kind":"key","code":3}"""))
        assertEquals(RemoteInput.Key(66, RemoteInput.KeyAction.DOWN, 1), parse("""{"kind":"key","code":66,"action":"down","meta":1}"""))
        assertNull(parse("""{"kind":"key","code":0}"""))
        assertNull(parse("""{"kind":"key","code":5000}"""))
        assertNull(parse("""{"kind":"key","code":3,"action":"hold"}"""))
    }

    @Test
    fun parsesTextAndWake() {
        assertEquals(RemoteInput.Text("héllo"), parse("""{"kind":"text","text":"héllo"}"""))
        assertNull(parse("""{"kind":"text","text":""}"""))
        assertNull(RemoteInput.parse(JSONObject().put("kind", "text").put("text", "x".repeat(RemoteInput.MAX_TEXT + 1))))
        assertEquals(RemoteInput.Wake, parse("""{"kind":"wake"}"""))
    }

    @Test
    fun mapsVideoPositionToDisplayPixels() {
        // Portrait phone, 1080×2340.
        assertEquals(0 to 0, RemoteInput.toDisplayPixel(0.0, 0.0, 1080, 2340))
        assertEquals(540 to 1170, RemoteInput.toDisplayPixel(0.5, 0.5, 1080, 2340))
        assertEquals(1079 to 2339, RemoteInput.toDisplayPixel(1.0, 1.0, 1080, 2340))
        // Turned sideways: the same fraction lands on the rotated size.
        assertEquals(1755 to 270, RemoteInput.toDisplayPixel(0.75, 0.25, 2340, 1080))
        // Desktop display.
        assertEquals(960 to 540, RemoteInput.toDisplayPixel(0.5, 0.5, 1920, 1080))
    }

    @Test
    fun decidesWhatCanBeTyped() {
        assertTrue(RemoteInput.canType("Hello, world! 123\n"))
        assertTrue(RemoteInput.canType("a\tb ~`{}"))
        assertFalse(RemoteInput.canType("héllo"))
        assertFalse(RemoteInput.canType("👋"))
        assertFalse(RemoteInput.canType("日本"))
    }
}
