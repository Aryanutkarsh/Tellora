package com.tellora.android.clipboard

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The parts of image clipboard sync that don't need Android: size limits,
 * downscaling decisions, echo detection, cache rotation and capability
 * parsing. Kept separate so they can be unit-tested on the JVM.
 */
object ClipboardImageRules {

    /** Advertised in `hello.capabilities` by sides that can send and receive images. */
    const val CAPABILITY = "clipboard_image"
    /** Binary frame header type. */
    const val FRAME_TYPE = "clipboard_image"
    const val MIME = "image/png"

    /** Largest PNG payload sent, in bytes (12 MiB, well inside the 16 MiB frame limit). */
    const val MAX_BYTES = 12 * 1024 * 1024
    /** Re-encode at most this many times while shrinking. */
    const val MAX_ATTEMPTS = 6
    /** Decoding target: sources larger than this are decoded smaller to save memory. */
    const val MAX_DECODE_PIXELS = 24_000_000L
    const val MAX_DECODE_SIDE = 8192

    /** Cached copies of images from the computer that are kept (older ones are deleted). */
    const val CACHE_KEEP = 3

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    // MARK: Capabilities

    /** The `capabilities` of a `hello` payload, empty if missing or malformed. */
    fun capabilities(hello: JSONObject): Set<String> {
        val array = hello.optJSONArray("capabilities") ?: return emptySet()
        return buildSet {
            for (i in 0 until array.length()) {
                val value = array.opt(i)
                if (value is String && value.isNotEmpty()) add(value)
            }
        }
    }

    fun supportsImages(capabilities: Set<String>) = CAPABILITY in capabilities

    // MARK: Size limits

    /**
     * Size to decode a [width]×[height] source at: the same, or scaled down so
     * it stays within [MAX_DECODE_PIXELS] and [MAX_DECODE_SIDE].
     */
    fun decodeSize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        val pixels = width.toLong() * height
        var scale = 1.0
        if (pixels > MAX_DECODE_PIXELS) scale = sqrt(MAX_DECODE_PIXELS.toDouble() / pixels)
        val side = max(width, height) * scale
        if (side > MAX_DECODE_SIDE) scale *= MAX_DECODE_SIDE / side
        if (scale >= 1.0) return width to height
        return max(1, (width * scale).toInt()) to max(1, (height * scale).toInt())
    }

    /**
     * After encoding at [width]×[height] gave [bytes] bytes: null if it fits
     * [limit], else the smaller size to try next. PNG size grows roughly with
     * the pixel count, so scale by √(limit/bytes) with a 10% margin.
     */
    fun nextSize(width: Int, height: Int, bytes: Int, limit: Int = MAX_BYTES): Pair<Int, Int>? {
        if (bytes <= limit) return null
        val scale = sqrt(limit.toDouble() / bytes) * 0.9
        val w = max(1, (width * scale).roundToInt())
        val h = max(1, (height * scale).roundToInt())
        // Always make progress, even for tiny images.
        return if (w >= width && h >= height) max(1, width - 1) to max(1, height - 1) else w to h
    }

    /** A PNG that fits the limit, with its pixel size. */
    data class Fitted(val png: ByteArray, val width: Int, val height: Int)

    /**
     * Encodes at [width]×[height] with [encode], shrinking until the PNG is
     * at most [limit] bytes. Null if it still doesn't fit after
     * [MAX_ATTEMPTS] encodes (the caller skips the image).
     */
    fun fit(width: Int, height: Int, limit: Int = MAX_BYTES, encode: (w: Int, h: Int) -> ByteArray): Fitted? {
        var w = width
        var h = height
        repeat(MAX_ATTEMPTS) {
            val png = encode(w, h)
            val next = nextSize(w, h, png.size, limit) ?: return Fitted(png, w, h)
            w = next.first
            h = next.second
        }
        return null
    }

    fun isPng(bytes: ByteArray): Boolean =
        bytes.size > PNG_SIGNATURE.size && PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }

    // MARK: Echo prevention

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * Remembers the last image that crossed in either direction (by SHA-256),
     * under every hash it may show up with: the PNG on the wire and, for
     * images sent from the phone, the bytes of the source before re-encoding.
     */
    class EchoGuard {
        private var hashes: Set<String> = emptySet()

        @Synchronized
        fun crossed(vararg hash: String) {
            hashes = hash.toSet()
        }

        @Synchronized
        fun isEcho(hash: String): Boolean = hash in hashes
    }

    // MARK: Cache rotation

    private val CACHE_NAME = Regex("""clip-(\d+)\.png""")

    private fun indexOf(file: File): Long? = CACHE_NAME.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()

    /** The next `clip-<n>.png` in [dir]: one past the highest existing n. */
    fun nextCacheFile(dir: File): File {
        val highest = dir.listFiles()?.mapNotNull(::indexOf)?.maxOrNull() ?: 0L
        return File(dir, "clip-${highest + 1}.png")
    }

    /** Deletes all but the newest [keep] `clip-<n>.png` files. Other files are left alone. */
    fun pruneCache(dir: File, keep: Int = CACHE_KEEP) {
        val clips = dir.listFiles()?.mapNotNull { f -> indexOf(f)?.let { it to f } } ?: return
        clips.sortedByDescending { it.first }.drop(keep).forEach { it.second.delete() }
    }
}
