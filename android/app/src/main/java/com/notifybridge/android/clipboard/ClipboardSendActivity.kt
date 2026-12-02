package com.notifybridge.android.clipboard

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Invisible activity that sends text to the Mac and closes. Handles:
 * - "Send to Mac" in the text-selection menu (ACTION_PROCESS_TEXT)
 * - Share → NotifyBridge (ACTION_SEND, text/plain)
 * - "Send clipboard" in NotifyBridge's notification ([ACTION_SEND_CLIPBOARD]):
 *   Android only allows reading the clipboard once this window has focus.
 */
class ClipboardSendActivity : Activity() {

    companion object {
        const val ACTION_SEND_CLIPBOARD = "com.notifybridge.android.SEND_CLIPBOARD"
        /** From [ClipboardWatcher]: send if new, no toast. */
        const val ACTION_SEND_CLIPBOARD_AUTO = "com.notifybridge.android.SEND_CLIPBOARD_AUTO"
    }

    private val readsClipboard get() =
        intent?.action == ACTION_SEND_CLIPBOARD || intent?.action == ACTION_SEND_CLIPBOARD_AUTO

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = when (intent?.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            Intent.ACTION_SEND -> intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            else -> null
        }
        if (!readsClipboard) {
            finishWith(if (text != null) ClipboardSync.send(text) else "Nothing to send.")
        }
        // Clipboard reads continue in onWindowFocusChanged.
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !readsClipboard || isFinishing) return
        val text = ClipboardSync.readClipboard(this)
        if (intent?.action == ACTION_SEND_CLIPBOARD_AUTO) {
            if (text != null) ClipboardSync.send(text, onlyIfNew = true)
            finish()
            overridePendingTransition(0, 0)
        } else {
            finishWith(if (text != null) ClipboardSync.send(text) else "The clipboard is empty.")
        }
    }

    private fun finishWith(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        finish()
        overridePendingTransition(0, 0)
    }
}
