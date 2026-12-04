package com.tellora.android.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import com.tellora.android.networking.BridgeClient
import com.tellora.android.networking.Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * Clipboard text and images between the phone and the Mac.
 *
 * Android 10+ lets an app read the clipboard only while it has focus, so
 * phone → Mac happens from Tellora's own screens (the app, "Send to
 * Mac" in the text-selection menu, Share, the notification button). Writing
 * is allowed in the background, so Mac → phone is automatic.
 *
 * Images travel as PNG in a binary frame (see PROTOCOL.md, Clipboard), only
 * to a computer that advertised [ClipboardImageRules.CAPABILITY].
 */
object ClipboardSync {

    private const val TAG = "Tellora"
    /**
     * Larger text is not synced. Counted in UTF-16 code units (Kotlin's
     * `String.length`), the same unit the computer apps count, so an emoji
     * counts as 2.
     */
    const val MAX_CHARS = 200_000

    const val SENT = "Sent to computer"
    private const val ALREADY_SENT = "Already on the computer."
    /** Sources bigger than this aren't even read. */
    private const val MAX_SOURCE_BYTES = 128 * 1024 * 1024

    /** Null if [text] may be synced, else the reason it can't. */
    fun tooLongMessage(text: String): String? =
        if (text.length > MAX_CHARS) {
            "Text is too long to sync: ${text.length} UTF-16 units, the limit is $MAX_CHARS."
        } else {
            null
        }

    /** The last text that crossed in either direction, to avoid echoes. */
    @Volatile
    private var lastSynced: String? = null

    /** The last image that crossed in either direction, by SHA-256. */
    private val imageEcho = ClipboardImageRules.EchoGuard()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** What's on the clipboard. */
    sealed interface Clip {
        data class Text(val text: String) : Clip
        data class Image(val uri: Uri) : Clip
    }

    private fun ownAuthority(context: Context) = "${context.packageName}.clipboard"

    // MARK: Mac → phone

    /** Puts text from the Mac on the phone's clipboard. Returns an error or null. */
    fun applyFromMac(context: Context, text: String): String? {
        tooLongMessage(text)?.let {
            Log.w(TAG, "Clipboard from Mac refused: $it")
            return it
        }
        lastSynced = text
        imageEcho.crossed()
        ClipboardWatcher.lastOwnWrite = System.currentTimeMillis()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        Handler(Looper.getMainLooper()).post {
            clipboard.setPrimaryClip(ClipData.newPlainText("From computer", text))
        }
        Log.i(TAG, "Clipboard set from Mac (${text.length} chars)")
        return null
    }

    /**
     * Puts a PNG from the Mac on the phone's clipboard: saved to
     * `cache/clipboard/clip-<n>.png` (the last 3 are kept) and shared through
     * our FileProvider. Returns an error or null.
     */
    fun applyImageFromMac(context: Context, header: JSONObject, png: ByteArray): String? {
        val error = when {
            png.size > ClipboardImageRules.MAX_BYTES ->
                "Image is too large: ${png.size} bytes, the limit is ${ClipboardImageRules.MAX_BYTES}."
            !ClipboardImageRules.isPng(png) -> "The image isn't a PNG."
            else -> null
        }
        if (error != null) {
            Log.w(TAG, "Clipboard image from Mac refused: $error")
            return error
        }
        val width = header.optInt("width")
        val height = header.optInt("height")
        val uri = try {
            val dir = File(context.cacheDir, "clipboard").apply { mkdirs() }
            val file = ClipboardImageRules.nextCacheFile(dir)
            file.writeBytes(png)
            ClipboardImageRules.pruneCache(dir)
            FileProvider.getUriForFile(context, ownAuthority(context), file)
        } catch (e: Exception) {
            Log.w(TAG, "Clipboard image from Mac not saved: $e")
            return "The phone couldn't save the image: ${e.message}"
        }
        imageEcho.crossed(ClipboardImageRules.sha256(png))
        lastSynced = null
        ClipboardWatcher.lastOwnWrite = System.currentTimeMillis()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        Handler(Looper.getMainLooper()).post {
            ClipboardWatcher.lastOwnWrite = System.currentTimeMillis()
            clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, "Image", uri))
        }
        Log.i(TAG, "Clipboard image set from Mac (${width}x$height, ${png.size} bytes): $uri")
        return null
    }

    // MARK: Phone → Mac

    /**
     * Reads the clipboard and sends it. Must be called while one of our
     * windows has focus. [onResult] gets a message for the user, on the main
     * thread; for images it comes after the image has been encoded and sent.
     */
    fun sendClipboard(context: Context, onlyIfNew: Boolean = false, onResult: (String) -> Unit = {}) {
        when (val clip = readClip(context)) {
            null -> onResult("The clipboard is empty.")
            is Clip.Text -> onResult(send(clip.text, onlyIfNew))
            is Clip.Image -> {
                val app = context.applicationContext
                scope.launch {
                    val result = try {
                        sendImage(app, clip.uri, onlyIfNew)
                    } catch (e: Exception) {
                        Log.w(TAG, "Clipboard image not sent: $e")
                        "Couldn't send the image."
                    }
                    withContext(Dispatchers.Main) { onResult(result) }
                }
            }
        }
    }

    /**
     * Sends text to the Mac. [onlyIfNew] skips text that just came from the
     * Mac or was already sent. Returns a message for the user.
     */
    fun send(text: String, onlyIfNew: Boolean = false): String {
        if (text.isBlank()) return "Nothing to send."
        if (text.length > MAX_CHARS) return "Text is too long to send."
        if (onlyIfNew && text == lastSynced) return ALREADY_SENT
        if (BridgeClient.state.value !is BridgeClient.State.Connected) return "Your computer isn't connected."
        lastSynced = text
        imageEcho.crossed()
        BridgeClient.sendIfConnected(Protocol.Type.CLIPBOARD_UPDATE, JSONObject().put("text", text))
        Log.i(TAG, "Clipboard sent to Mac (${text.length} chars)")
        return SENT
    }

    /** Reads, converts to PNG (shrinking it to fit the limit) and sends an image. */
    private suspend fun sendImage(context: Context, uri: Uri, onlyIfNew: Boolean): String {
        if (BridgeClient.state.value !is BridgeClient.State.Connected) return "Your computer isn't connected."
        if (!BridgeClient.peerSupports(ClipboardImageRules.CAPABILITY)) {
            Log.i(TAG, "Clipboard image not sent: the computer doesn't accept images")
            return "This computer can't receive images."
        }
        // Our own write (an image from the Mac).
        if (onlyIfNew && uri.authority == ownAuthority(context)) return ALREADY_SENT

        val source = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_SOURCE_BYTES) {
                    Log.w(TAG, "Clipboard image not sent: the source is over $MAX_SOURCE_BYTES bytes")
                    return "The image is too large to send."
                }
            }
            out.toByteArray()
        } ?: return "Couldn't read the image."
        val sourceHash = ClipboardImageRules.sha256(source)
        if (onlyIfNew && imageEcho.isEcho(sourceHash)) return ALREADY_SENT

        val fitted = toPng(source) ?: run {
            Log.w(TAG, "Clipboard image skipped: couldn't fit it in ${ClipboardImageRules.MAX_BYTES} bytes")
            return "The image is too large to send."
        }
        val pngHash = ClipboardImageRules.sha256(fitted.png)
        if (onlyIfNew && imageEcho.isEcho(pngHash)) return ALREADY_SENT

        val header = JSONObject()
            .put("type", ClipboardImageRules.FRAME_TYPE)
            .put("mime", ClipboardImageRules.MIME)
            .put("width", fitted.width)
            .put("height", fitted.height)
            .toString().toByteArray(Charsets.UTF_8)
        imageEcho.crossed(sourceHash, pngHash)
        lastSynced = null
        try {
            BridgeClient.sendBinary(header, fitted.png, fitted.png.size)
        } catch (e: BridgeClient.NotConnectedException) {
            return "Your computer isn't connected."
        }
        Log.i(TAG, "Clipboard image sent to Mac (${fitted.width}x${fitted.height}, ${fitted.png.size} bytes)")
        return SENT
    }

    /**
     * The image as PNG within the size limit: a small PNG is sent as is,
     * anything else is decoded (rotated per EXIF), re-encoded and shrunk
     * until it fits. Null if it can't be decoded or made small enough.
     */
    private fun toPng(source: ByteArray): ClipboardImageRules.Fitted? {
        var original = 0 to 0
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(source))) { decoder, info, _ ->
                original = info.size.width to info.size.height
                val (w, h) = ClipboardImageRules.decodeSize(info.size.width, info.size.height)
                if (w != info.size.width || h != info.size.height) decoder.setTargetSize(w, h)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: Exception) {
            Log.w(TAG, "Clipboard image couldn't be decoded: $e")
            return null
        }
        try {
            // Already a PNG of the right size: send the original bytes.
            if (ClipboardImageRules.isPng(source) && source.size <= ClipboardImageRules.MAX_BYTES &&
                original == (bitmap.width to bitmap.height)
            ) {
                return ClipboardImageRules.Fitted(source, bitmap.width, bitmap.height)
            }
            return ClipboardImageRules.fit(bitmap.width, bitmap.height) { w, h ->
                val scaled = if (w == bitmap.width && h == bitmap.height) bitmap
                    else bitmap.scale(w, h)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                if (scaled !== bitmap) scaled.recycle()
                if (out.size() > ClipboardImageRules.MAX_BYTES) {
                    Log.i(TAG, "Clipboard image ${w}x$h is ${out.size()} bytes; downscaling")
                }
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Reads the clipboard: an image if the first item is a content URI with
     * an image type, else text. Only works while one of our windows has focus.
     */
    fun readClip(context: Context): Clip? {
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip ?: return null
        if (clip.itemCount == 0) return null
        val item = clip.getItemAt(0)
        val uri = item.uri
        if (uri != null && uri.scheme == "content") {
            val described = (0 until clip.description.mimeTypeCount).map { clip.description.getMimeType(it) }
            val type = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            if ((described + listOfNotNull(type)).any { it.startsWith("image/") }) return Clip.Image(uri)
        }
        return item.coerceToText(context)?.toString()?.let { Clip.Text(it) }
    }
}
