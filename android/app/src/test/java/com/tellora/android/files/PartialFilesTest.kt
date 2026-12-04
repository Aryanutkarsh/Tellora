package com.tellora.android.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PartialFilesTest {

    @get:Rule val tmp = TemporaryFolder()

    private val day = PartialFiles.MAX_AGE_MS
    private val now = 10 * day

    @Test
    fun ageCheck() {
        assertFalse(PartialFiles.isStale(now, now))
        assertFalse(PartialFiles.isStale(now - day, now))     // exactly 24 h: kept
        assertTrue(PartialFiles.isStale(now - day - 1, now))
    }

    private fun part(dir: File, name: String, bytes: Int, modified: Long) =
        File(dir, name).apply { writeBytes(ByteArray(bytes)); setLastModified(modified) }

    @Test
    fun purgesOnlyStalePartFiles() {
        val dir = tmp.newFolder("partial")
        val old1 = part(dir, "a.part", 1000, now - 2 * day)
        val old2 = part(dir, "b.part", 24, now - day - 60_000)
        val recent = part(dir, "c.part", 500, now - 60_000)
        val other = part(dir, "notes.txt", 10, now - 5 * day)

        val purged = PartialFiles.purgeStale(dir, now)

        assertEquals(PartialFiles.Purged(files = 2, bytes = 1024), purged)
        assertFalse(old1.exists())
        assertFalse(old2.exists())
        assertTrue(recent.exists())   // may still resume
        assertTrue(other.exists())
    }

    @Test
    fun missingDirectoryPurgesNothing() {
        val purged = PartialFiles.purgeStale(File(tmp.root, "nope"), now)
        assertEquals(PartialFiles.Purged(0, 0), purged)
    }
}
