package com.tellora.android.clipboard

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardLimitTest {

    private val emoji = "😀"   // 😀, 2 UTF-16 units

    @Test
    fun limitIsCountedInUtf16Units() {
        assertNull(ClipboardSync.tooLongMessage(emoji.repeat(100_000)))       // 200,000 units
        val refused = ClipboardSync.tooLongMessage(emoji.repeat(100_001))     // 200,002 units
        assertNotNull(refused)
        assertTrue(refused!!.contains("too long"))
    }

    @Test
    fun plainTextAtTheLimit() {
        assertNull(ClipboardSync.tooLongMessage("a".repeat(200_000)))
        assertNotNull(ClipboardSync.tooLongMessage("a".repeat(200_001)))
    }
}
