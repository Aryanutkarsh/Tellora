package com.notifybridge.windows.core.services

import com.notifybridge.windows.core.bestEffort
import com.notifybridge.windows.core.ClipboardAckPayload
import com.notifybridge.windows.core.ClipboardMessage
import com.notifybridge.windows.core.ClipboardUpdatePayload
import com.notifybridge.windows.core.Envelope
import com.notifybridge.windows.core.Feature
import com.notifybridge.windows.core.Log
import com.notifybridge.windows.core.MessageCodec
import com.notifybridge.windows.core.PhoneLink
import com.notifybridge.windows.core.Prefs
import com.notifybridge.windows.core.newId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The PC's clipboard. The app uses AWT; tests use a fake. */
interface ClipboardAccess {
    /** The clipboard's text, or null if it holds no text (or can't be read right now). */
    fun readText(): String?
    fun writeText(text: String)
    /** True if the current item asks not to be synced (password managers). */
    fun isPrivate(): Boolean = false
}

/**
 * Clipboard text between the PC and the phone.
 *
 * PC → phone: polls the clipboard every 0.5 s while the phone is connected
 * (Windows has no prompt for this) and sends text that changed. Phone → PC:
 * text from the phone goes straight onto the clipboard.
 */
class ClipboardService(
    private val prefs: Prefs,
    private val link: PhoneLink,
    private val clipboard: ClipboardAccess,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
) : Feature {

    data class Entry(
        val id: String,
        val direction: Direction,
        val text: String,
        /** Epoch ms. */
        val date: Long,
        val status: Status,
    ) {
        enum class Direction { TO_PHONE, FROM_PHONE }
        sealed interface Status {
            data object Sending : Status
            data object Delivered : Status
            data class Failed(val reason: String) : Status
        }
    }

    /** Newest first. */
    private val _history = MutableStateFlow<List<Entry>>(emptyList())
    val history: StateFlow<List<Entry>> = _history.asStateFlow()

    /**
     * What the clipboard held at the last poll. AWT has no change counter like
     * NSPasteboard's, so a change is "the text differs from last time".
     */
    private var lastSeen: String? = null
    /** The last text that crossed in either direction, to avoid echoes. */
    private var lastSynced: String? = null
    private var pollJob: Job? = null

    // MARK: - Lifecycle

    /** Starts watching the clipboard. Text already on it isn't sent. */
    override fun phoneConnected() {
        pollJob?.cancel()
        pollJob = scope.launch(dispatcher) {
            lastSeen = read()
            while (isActive) {
                delay(POLL_MS)
                poll()
            }
        }
    }

    override fun phoneDisconnected() {
        pollJob?.cancel()
        pollJob = null
        _history.value = _history.value.map {
            if (it.status == Entry.Status.Sending) it.copy(status = Entry.Status.Failed("Phone disconnected")) else it
        }
    }

    private suspend fun poll() {
        val text = read()
        if (text == null || text == lastSeen) return
        lastSeen = text
        if (!prefs.value.clipboardAutoSend) return
        sendText(text, manual = false)
    }

    private suspend fun read(): String? = withContext(Dispatchers.IO) {
        try {
            clipboard.readText()
        } catch (e: Exception) {
            null   // another app has the clipboard open; try again next time
        }
    }

    // MARK: - PC → phone

    /** Sends the PC's clipboard text. Manual sends go even if unchanged. */
    fun sendClipboard(manual: Boolean = true) = scope.launch(dispatcher) {
        read()?.let { sendText(it, manual) }
    }

    private suspend fun sendText(text: String, manual: Boolean) {
        if (text.isEmpty()) return
        if (withContext(Dispatchers.IO) { runCatching { clipboard.isPrivate() }.getOrDefault(false) }) {
            Log.i(TAG, "Skipped a private clipboard item")
            return
        }
        if (text.length > MAX_CHARS) {
            Log.i(TAG, "Clipboard text too long to sync")
            return
        }
        if (!manual && text == lastSynced) return
        if (!link.isConnected) return
        lastSynced = text
        val entry = Entry(newId(), Entry.Direction.TO_PHONE, text, System.currentTimeMillis(), Entry.Status.Sending)
        record(entry)
        try {
            link.send(ClipboardMessage.UPDATE, MessageCodec.toJson(ClipboardUpdatePayload(text)))
            Log.i(TAG, "Sent clipboard to phone (${text.length} chars)")
        } catch (e: Exception) {
            update(entry.id, Entry.Status.Failed(e.message ?: "Couldn't send"))
        }
    }

    // MARK: - Phone → PC

    override fun handle(message: Envelope): Boolean {
        try {
            when (message.type) {
                ClipboardMessage.UPDATE -> {
                    val text = message.decode<ClipboardUpdatePayload>().text
                    val error = receive(text)
                    scope.launch(dispatcher) {
                        bestEffort {
                            link.send(ClipboardMessage.ACK, MessageCodec.toJson(ClipboardAckPayload(error == null, error)), re = message.id)
                        }
                    }
                }
                ClipboardMessage.ACK -> {
                    val ack = message.decode<ClipboardAckPayload>()
                    // Acks arrive in order, and history is newest first: match the oldest pending send.
                    val pending = _history.value.lastOrNull { it.status == Entry.Status.Sending && it.direction == Entry.Direction.TO_PHONE }
                    if (pending != null) {
                        update(pending.id, if (ack.ok) Entry.Status.Delivered
                            else Entry.Status.Failed(ack.message ?: "The phone couldn't set its clipboard."))
                    }
                }
                else -> return false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Bad ${message.type} message", e)
        }
        return true
    }

    /** Puts the phone's text on the clipboard. Returns an error message, or null. */
    private fun receive(text: String): String? {
        lastSynced = text
        return try {
            clipboard.writeText(text)
            // Our own write must not be sent back to the phone.
            lastSeen = text
            record(Entry(newId(), Entry.Direction.FROM_PHONE, text, System.currentTimeMillis(), Entry.Status.Delivered))
            Log.i(TAG, "Clipboard set from phone (${text.length} chars)")
            null
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't set the clipboard", e)
            "The PC couldn't set its clipboard."
        }
    }

    // MARK: - History

    /** Copies an earlier item back onto the PC's clipboard (it'll sync as usual). */
    fun copyAgain(entry: Entry) = scope.launch(dispatcher) {
        withContext(Dispatchers.IO) { bestEffort { clipboard.writeText(entry.text) } }
    }

    fun clearHistory() {
        _history.value = emptyList()
    }

    fun setAutoSend(enabled: Boolean) = prefs.update { it.copy(clipboardAutoSend = enabled) }

    private fun record(entry: Entry) {
        _history.value = (listOf(entry) + _history.value).take(30)
    }

    private fun update(id: String, status: Entry.Status) {
        _history.value = _history.value.map { if (it.id == id) it.copy(status = status) else it }
    }

    companion object {
        const val MAX_CHARS = 200_000
        private const val POLL_MS = 500L
        private const val TAG = "Clipboard"
    }
}
