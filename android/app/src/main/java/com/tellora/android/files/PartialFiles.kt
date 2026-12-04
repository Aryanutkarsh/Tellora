package com.tellora.android.files

import java.io.File

/**
 * Partial files of incoming transfers (`cacheDir/partial/<id>.part`). A
 * recent one is kept so a transfer can resume after reconnecting; one that
 * hasn't grown for [MAX_AGE_MS] belongs to a transfer the computer gave up on.
 */
object PartialFiles {

    /** Partials untouched for this long are deleted when the service starts. */
    const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    data class Purged(val files: Int, val bytes: Long)

    /** True if a partial last written at [lastModified] is old enough to delete. */
    fun isStale(lastModified: Long, now: Long, maxAgeMs: Long = MAX_AGE_MS): Boolean =
        now - lastModified > maxAgeMs

    /** Deletes the stale `.part` files in [dir]. Anything else is left alone. */
    fun purgeStale(dir: File, now: Long, maxAgeMs: Long = MAX_AGE_MS): Purged {
        var files = 0
        var bytes = 0L
        val parts = dir.listFiles { f -> f.isFile && f.name.endsWith(".part") }.orEmpty()
        for (file in parts) {
            if (!isStale(file.lastModified(), now, maxAgeMs)) continue
            val size = file.length()
            if (file.delete()) {
                files++
                bytes += size
            }
        }
        return Purged(files, bytes)
    }
}
