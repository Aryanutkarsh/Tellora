package com.tellora.android.clipboard

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ClipboardImageRulesTest {

    @get:Rule val temp = TemporaryFolder()

    // MARK: Size limits

    @Test
    fun fitsAtFullSizeWhenSmallEnough() {
        val sizes = mutableListOf<Pair<Int, Int>>()
        val fitted = ClipboardImageRules.fit(800, 600) { w, h -> sizes += w to h; ByteArray(1_000) }
        assertNotNull(fitted)
        assertEquals(800, fitted!!.width)
        assertEquals(600, fitted.height)
        assertEquals(listOf(800 to 600), sizes)
    }

    @Test
    fun exactlyAtTheLimitIsNotDownscaled() {
        assertNull(ClipboardImageRules.nextSize(100, 100, ClipboardImageRules.MAX_BYTES))
        assertNotNull(ClipboardImageRules.nextSize(100, 100, ClipboardImageRules.MAX_BYTES + 1))
    }

    @Test
    fun downscalesUntilItFits() {
        // Fake encoder: 4 bytes per pixel, like noise that PNG can't compress.
        val sizes = mutableListOf<Pair<Int, Int>>()
        val fitted = ClipboardImageRules.fit(6000, 6000) { w, h ->
            sizes += w to h
            ByteArray(w * h * 4)
        }
        assertNotNull(fitted)
        assertTrue(fitted!!.png.size <= ClipboardImageRules.MAX_BYTES)
        assertTrue(sizes.size >= 2)
        assertEquals(6000 to 6000, sizes.first())
        // Aspect ratio kept, each attempt smaller than the last.
        sizes.zipWithNext().forEach { (a, b) -> assertTrue(b.first < a.first) }
        assertEquals(fitted.width, fitted.height)
    }

    @Test
    fun keepsAspectRatioWhenDownscaling() {
        val next = ClipboardImageRules.nextSize(4000, 1000, ClipboardImageRules.MAX_BYTES * 4)!!
        assertEquals(4.0, next.first.toDouble() / next.second, 0.01)
        assertTrue(next.first < 4000)
    }

    @Test
    fun givesUpWhenItNeverFits() {
        var attempts = 0
        val fitted = ClipboardImageRules.fit(100, 100) { _, _ -> attempts++; ByteArray(ClipboardImageRules.MAX_BYTES + 1) }
        assertNull(fitted)
        assertEquals(ClipboardImageRules.MAX_ATTEMPTS, attempts)
    }

    @Test
    fun hugeSourcesAreDecodedSmaller() {
        assertEquals(4000 to 3000, ClipboardImageRules.decodeSize(4000, 3000))
        val (w, h) = ClipboardImageRules.decodeSize(12_000, 9_000)
        assertTrue(w.toLong() * h <= ClipboardImageRules.MAX_DECODE_PIXELS)
        assertEquals(12_000.0 / 9_000, w.toDouble() / h, 0.01)
        val (tw, th) = ClipboardImageRules.decodeSize(20_000, 500)
        assertTrue(tw <= ClipboardImageRules.MAX_DECODE_SIDE)
        assertTrue(th < 500)
    }

    @Test
    fun recognisesPng() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0)
        assertTrue(ClipboardImageRules.isPng(png))
        assertFalse(ClipboardImageRules.isPng(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0, 0, 0, 0, 0, 0)))
        assertFalse(ClipboardImageRules.isPng(ByteArray(0)))
    }

    // MARK: Echo

    @Test
    fun sha256IsHex() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ClipboardImageRules.sha256("abc".toByteArray()),
        )
    }

    @Test
    fun echoGuardRemembersOnlyTheLastImage() {
        val guard = ClipboardImageRules.EchoGuard()
        val a = ClipboardImageRules.sha256(byteArrayOf(1))
        val b = ClipboardImageRules.sha256(byteArrayOf(2))
        val c = ClipboardImageRules.sha256(byteArrayOf(3))
        assertFalse(guard.isEcho(a))
        guard.crossed(a)
        assertTrue(guard.isEcho(a))
        // Source bytes and re-encoded PNG both count as the same image.
        guard.crossed(b, c)
        assertFalse(guard.isEcho(a))
        assertTrue(guard.isEcho(b))
        assertTrue(guard.isEcho(c))
        // Text crossing clears it.
        guard.crossed()
        assertFalse(guard.isEcho(b))
    }

    // MARK: Cache

    @Test
    fun cacheNamesCountUp() {
        val dir = temp.newFolder("clipboard")
        assertEquals("clip-1.png", ClipboardImageRules.nextCacheFile(dir).name)
        File(dir, "clip-1.png").writeText("x")
        File(dir, "clip-9.png").writeText("x")
        File(dir, "other.png").writeText("x")
        assertEquals("clip-10.png", ClipboardImageRules.nextCacheFile(dir).name)
    }

    @Test
    fun cacheKeepsTheNewestThree() {
        val dir = temp.newFolder("clipboard")
        repeat(5) { ClipboardImageRules.nextCacheFile(dir).writeText("x") }
        File(dir, "keep-me.txt").writeText("x")
        ClipboardImageRules.pruneCache(dir)
        assertEquals(
            setOf("clip-3.png", "clip-4.png", "clip-5.png", "keep-me.txt"),
            dir.listFiles()!!.map { it.name }.toSet(),
        )
        // Numeric, not alphabetical, order: clip-10 is newer than clip-9.
        File(dir, "clip-9.png").writeText("x")
        File(dir, "clip-10.png").writeText("x")
        ClipboardImageRules.pruneCache(dir)
        assertEquals(
            setOf("clip-5.png", "clip-9.png", "clip-10.png", "keep-me.txt"),
            dir.listFiles()!!.map { it.name }.toSet(),
        )
    }

    // MARK: Capabilities

    @Test
    fun parsesCapabilities() {
        val mac = JSONObject().put("capabilities", JSONArray(listOf("clipboard_image", "other")))
        assertTrue(ClipboardImageRules.supportsImages(ClipboardImageRules.capabilities(mac)))
        // The Windows app sends an empty list; old or odd hellos may omit it or send junk.
        val windows = JSONObject().put("capabilities", JSONArray())
        assertFalse(ClipboardImageRules.supportsImages(ClipboardImageRules.capabilities(windows)))
        assertTrue(ClipboardImageRules.capabilities(JSONObject()).isEmpty())
        assertTrue(ClipboardImageRules.capabilities(JSONObject().put("capabilities", "clipboard_image")).isEmpty())
        val mixed = JSONObject().put("capabilities", JSONArray().put(1).put(JSONObject.NULL).put("clipboard_image"))
        assertEquals(setOf("clipboard_image"), ClipboardImageRules.capabilities(mixed))
    }
}
