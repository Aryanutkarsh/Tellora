package com.notifybridge.windows.platform

import com.notifybridge.windows.core.Log
import com.notifybridge.windows.core.Platform
import com.notifybridge.windows.core.services.ClipboardAccess
import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

/** The system clipboard through AWT (text only). */
class AwtClipboard : ClipboardAccess {
    private val clipboard get() = Toolkit.getDefaultToolkit().systemClipboard

    override fun readText(): String? {
        val contents = clipboard.getContents(null) ?: return null
        if (!contents.isDataFlavorSupported(DataFlavor.stringFlavor)) return null
        return contents.getTransferData(DataFlavor.stringFlavor) as? String
    }

    override fun writeText(text: String) {
        val selection = StringSelection(text)
        clipboard.setContents(selection, selection)
    }

    /**
     * Password managers mark secrets with formats clipboard tools should
     * skip ("ExcludeClipboardContentFromMonitorProcessing", and KeePass's
     * "Clipboard Viewer Ignore"). AWT can't see custom formats, so ask
     * Windows directly. The Mac checks the matching NSPasteboard markers.
     */
    override fun isPrivate(): Boolean {
        val user32 = privacyApi ?: return false
        return privateFormats.any { it != 0 && user32.IsClipboardFormatAvailable(it) }
    }

    @Suppress("FunctionName")
    private interface User32Clipboard : StdCallLibrary {
        fun RegisterClipboardFormat(name: WString): Int
        fun IsClipboardFormatAvailable(format: Int): Boolean
    }

    private companion object {
        val privacyApi: User32Clipboard? by lazy {
            if (!Platform.isWindows) return@lazy null
            runCatching { Native.load("user32", User32Clipboard::class.java, W32APIOptions.DEFAULT_OPTIONS) }
                .onFailure { Log.w("Clipboard", "Couldn't load user32: $it") }
                .getOrNull()
        }
        val privateFormats: List<Int> by lazy {
            val api = privacyApi ?: return@lazy emptyList()
            listOf("ExcludeClipboardContentFromMonitorProcessing", "Clipboard Viewer Ignore")
                .map { runCatching { api.RegisterClipboardFormat(WString(it)) }.getOrDefault(0) }
        }
    }
}
