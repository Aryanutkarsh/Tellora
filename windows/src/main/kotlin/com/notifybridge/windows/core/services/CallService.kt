package com.notifybridge.windows.core.services

import com.notifybridge.windows.core.CallAccessPayload
import com.notifybridge.windows.core.CallActionPayload
import com.notifybridge.windows.core.CallActionResultPayload
import com.notifybridge.windows.core.CallMessage
import com.notifybridge.windows.core.Envelope
import com.notifybridge.windows.core.Feature
import com.notifybridge.windows.core.Log
import com.notifybridge.windows.core.MessageCodec
import com.notifybridge.windows.core.PhoneCall
import com.notifybridge.windows.core.PhoneLink
import com.notifybridge.windows.core.Prefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * CallBridge on the PC: tracks the phone's current call, keeps a short
 * history, and sends answer / decline / end. The UI shows the floating call
 * panel from [current].
 */
class CallService(
    private val prefs: Prefs,
    private val link: PhoneLink,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
) : Feature {

    data class HistoryEntry(
        val call: PhoneCall,
        /** Epoch ms, PC clock. */
        val endedAt: Long,
        /** How long the call was connected, in seconds, if it was. */
        val durationSeconds: Long?,
    ) {
        val id: String get() = call.callId
    }

    /** The ringing, dialing or active call, if any. */
    private val _current = MutableStateFlow<PhoneCall?>(null)
    val current: StateFlow<PhoneCall?> = _current.asStateFlow()

    /** When `current` became active, by the PC's clock (avoids phone/PC clock skew). */
    private val _activeSince = MutableStateFlow<Long?>(null)
    val activeSince: StateFlow<Long?> = _activeSince.asStateFlow()

    /** Ended calls this session, newest first. */
    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    /** What the phone is allowed to do. Null until the phone says. */
    private val _access = MutableStateFlow<CallAccessPayload?>(null)
    val access: StateFlow<CallAccessPayload?> = _access.asStateFlow()

    /** An action sent and not yet answered, to show progress on the buttons. */
    private val _pendingAction = MutableStateFlow<String?>(null)
    val pendingAction: StateFlow<String?> = _pendingAction.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** Bumped when the call panel is clicked; the main window shows CallBridge. */
    private val _showCallBridgeRequest = MutableStateFlow(0)
    val showCallBridgeRequest: StateFlow<Int> = _showCallBridgeRequest.asStateFlow()

    var onMissedCall: ((PhoneCall) -> Unit)? = null

    private val photos = ConcurrentHashMap<String, ByteArray>()

    // MARK: - From the phone

    override fun handle(message: Envelope): Boolean {
        try {
            when (message.type) {
                CallMessage.ACCESS -> _access.value = message.decode<CallAccessPayload>()
                CallMessage.STATE -> apply(message.decode<PhoneCall>())
                CallMessage.ACTION_RESULT -> {
                    val result = message.decode<CallActionResultPayload>()
                    _pendingAction.value = null
                    if (!result.ok) _lastError.value = result.message ?: "The phone couldn't do that."
                }
                else -> return false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Bad ${message.type} message", e)
        }
        return true
    }

    private fun apply(call: PhoneCall) {
        Log.i(TAG, "Call ${call.state} (${call.direction})")
        call.photo?.let { base64 ->
            if (!photos.containsKey(call.callId)) {
                runCatching { Base64.getMimeDecoder().decode(base64) }.getOrNull()?.let { photos[call.callId] = it }
            }
        }
        when (call.state) {
            PhoneCall.State.RINGING, PhoneCall.State.DIALING -> {
                _current.value = call
                _activeSince.value = null
            }
            PhoneCall.State.ACTIVE -> {
                val before = _current.value
                if (before?.state != PhoneCall.State.ACTIVE || before.callId != call.callId) {
                    _activeSince.value = System.currentTimeMillis()
                }
                _current.value = call
            }
            PhoneCall.State.ENDED -> {
                // A second "ended" for the same call carries the call-log talk time.
                val existing = _history.value.indexOfFirst { it.call.callId == call.callId }
                if (existing >= 0) {
                    _history.value = _history.value.toMutableList().also {
                        val old = it[existing]
                        it[existing] = HistoryEntry(call, old.endedAt, call.talkSeconds?.toLong() ?: old.durationSeconds)
                    }
                    return
                }
                // Prefer the phone's call log: it counts from pickup, which we
                // can't see live for outgoing calls.
                val duration = call.talkSeconds?.toLong()
                    ?: _activeSince.value?.let { (System.currentTimeMillis() - it) / 1000 }
                _history.value = (listOf(HistoryEntry(call, System.currentTimeMillis(), duration)) + _history.value).take(50)
                if (call.endedReason == PhoneCall.EndedReason.MISSED) onMissedCall?.invoke(call)
                _current.value = null
                _activeSince.value = null
                _pendingAction.value = null
            }
        }
    }

    override fun phoneDisconnected() {
        // We can't know what happens to a call while disconnected.
        if (_current.value != null) {
            _current.value = null
            _activeSince.value = null
            _pendingAction.value = null
        }
    }

    // MARK: - To the phone

    fun answer() = send("answer")
    fun decline() = send("decline")
    fun end() = send("end")

    fun clearError() {
        _lastError.value = null
    }

    fun setPanelEnabled(enabled: Boolean) = prefs.update { it.copy(callPanelEnabled = enabled) }

    fun requestShowCallBridge() {
        _showCallBridgeRequest.value++
    }

    private fun send(action: String) {
        _pendingAction.value = action
        scope.launch(dispatcher) {
            try {
                link.send(CallMessage.ACTION, MessageCodec.toJson(CallActionPayload(action)))
            } catch (e: Exception) {
                _pendingAction.value = null
                _lastError.value = e.message
            }
        }
    }

    /** The caller's contact photo (JPEG bytes), if the phone sent one. */
    fun photo(call: PhoneCall): ByteArray? = photos[call.callId]

    private companion object {
        const val TAG = "Calls"
    }
}
