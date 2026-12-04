package com.tellora.android.mirror

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameHeaderTest {

    private fun json(bytes: ByteArray) = JSONObject(String(bytes, Charsets.UTF_8))

    @Test
    fun headerHasTheMirrorFrameFields() {
        val h = json(VideoEncoder.frameHeader(true, 123_456, 592, 1280))
        assertEquals("mirror_frame", h.getString("type"))
        assertTrue(h.getBoolean("key"))
        assertEquals(123_456L, h.getLong("pts"))
        assertEquals(592, h.getInt("w"))
        assertEquals(1280, h.getInt("h"))
        assertFalse(h.has("sn"))
    }

    @Test
    fun extraFieldsGoInsideTheObject() {
        val h = json(VideoEncoder.frameHeader(false, 1, 16, 32, ",\"n\":7,\"tc\":5"))
        assertEquals(7, h.getInt("n"))
        assertEquals(5L, h.getLong("tc"))
        assertFalse(h.getBoolean("key"))
    }

    @Test
    fun appendAddsFieldsBeforeTheClosingBrace() {
        val base = VideoEncoder.frameHeader(true, 9, 16, 32)
        val h = json(VideoEncoder.appendToHeader(base, ",\"sn\":42,\"tw\":1000"))
        assertEquals(42L, h.getLong("sn"))
        assertEquals(1000L, h.getLong("tw"))
        assertEquals(9L, h.getLong("pts"))
        // Appending twice keeps it valid JSON.
        val again = json(VideoEncoder.appendToHeader(VideoEncoder.appendToHeader(base, ",\"a\":1"), ",\"b\":2"))
        assertEquals(1, again.getInt("a"))
        assertEquals(2, again.getInt("b"))
    }

    @Test
    fun appendLeavesNonObjectsAlone() {
        val notJson = "abc".toByteArray()
        assertEquals("abc", String(VideoEncoder.appendToHeader(notJson, ",\"x\":1")))
    }
}
