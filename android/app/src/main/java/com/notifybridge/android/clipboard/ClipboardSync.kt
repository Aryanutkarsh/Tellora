package com.notifybridge.android.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.notifybridge.android.networking.BridgeClient
import com.notifybridge.android.networking.Protocol
import org.json.JSONObject

/**
 * Clipboard text between the phone and the Mac.
 *
 * Android 10+ lets an app read the clipboard only while it has focus, so
 * phone → Mac happens from NotifyBridge's own screens (the app, "Send to
 * Mac" in the text-selection menu, Share, the notification button). Writing
 * is allowed in the background, so Mac → phone is automatic.
 */
object ClipboardSync {

    private const val TAG = "NotifyBridge"
    /** Larger text is not synced. */
    const val MAX_CHARS = 200_000

    /** The last text that crossed in either direction, to avoid echoes. */
    @Volatile
    private var lastSynced: String? = null

    /** Puts text from the Mac on the phone's clipboard. Returns an error or null. */
    fun applyFromMac(context: Context, text: String): String? {
        if (text.length > MAX_CHARS) return "Text is too long to sync."
        lastSynced = text
        ClipboardWatcher.lastOwnWrite = System.currentTimeMillis()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        Handler(Looper.getMainLooper()).post {
            clipboard.setPrimaryClip(ClipData.newPlainText("From Mac", text))
        }
        Log.i(TAG, "Clipboard set from Mac (${text.length} chars)")
        return null
    }

    /**
     * Sends text to the Mac. [onlyIfNew] skips text that just came from the
     * Mac or was already sent. Returns a message for the user.
     */
    fun send(text: String, onlyIfNew: Boolean = false): String {
        if (text.isBlank()) return "Nothing to send."
        if (text.length > MAX_CHARS) return "Text is too long to send."
        if (onlyIfNew && text == lastSynced) return "Already on the Mac."
        if (BridgeClient.state.value !is BridgeClient.State.Connected) return "Your Mac isn't connected."
        lastSynced = text
        BridgeClient.sendIfConnected(Protocol.Type.CLIPBOARD_UPDATE, JSONObject().put("text", text))
        Log.i(TAG, "Clipboard sent to Mac (${text.length} chars)")
        return "Sent to Mac"
    }

    /** Reads the clipboard. Only works while one of our windows has focus. */
    fun readClipboard(context: Context): String? {
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }
}
