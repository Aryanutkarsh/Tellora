package com.notifybridge.android.networking

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.notifybridge.android.calls.CallMonitor
import com.notifybridge.android.clipboard.ClipboardSync
import com.notifybridge.android.files.FileTransfers
import com.notifybridge.android.findphone.FindPhone
import com.notifybridge.android.mirror.ScreenMirror
import com.notifybridge.android.status.DeviceStatus
import com.notifybridge.android.notifications.NotifyListener
import com.notifybridge.android.pairing.PairingOffer
import com.notifybridge.android.pairing.PairingStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.min

/**
 * Keeps the phone connected to its paired Mac. The Mac runs the WebSocket
 * server; the phone finds it on the hotspot ([MacLocator]) and connects.
 *
 * Each connection: `hello` both ways (with fresh nonces), then `auth`
 * (first-time pairing with the QR secret, or reconnect with the stored key),
 * the Mac's `auth_ok`, and from then on only encrypted `sealed` messages.
 */
object BridgeClient {

    private const val TAG = "NotifyBridge"
    private const val HANDSHAKE_TIMEOUT_MS = 8_000L
    private const val MAX_RETRY_DELAY_MS = 15_000L

    sealed interface State {
        data object Stopped : State
        /** No paired Mac and no QR code scanned. */
        data class NotPaired(val reason: String? = null) : State
        data object Searching : State
        data class Connecting(val host: String, val pairing: Boolean) : State
        data class Connected(val host: String, val macName: String, val macModel: String) : State
        data class Waiting(val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Stopped)
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null
    private var appContext: Context? = null
    private var scope: CoroutineScope? = null
    /** Wakes the loop early (a QR code was scanned, permission granted). */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Messages from features (notifications, …) waiting to go to the Mac. */
    private val outbox = Channel<Pair<String, JSONObject>>(512, BufferOverflow.DROP_OLDEST)

    /** Sealed messages carry sequence numbers, so sends must not interleave. */
    private val sendLock = Mutex()

    /** The authenticated connection, for features that send with back-pressure (files). */
    @Volatile private var activeSession: DefaultClientWebSocketSession? = null
    @Volatile private var activeChannel: SecureChannel? = null

    class NotConnectedException : Exception("Your Mac isn't connected.")

    /** Sends a sealed JSON message now, waiting until it's written. */
    suspend fun sendJson(type: String, payload: JSONObject) {
        val session = activeSession ?: throw NotConnectedException()
        val channel = activeChannel ?: throw NotConnectedException()
        session.sendSealed(channel, type, payload)
    }

    /** Sends an encrypted binary frame (file data), waiting until it's written. */
    suspend fun sendBinary(header: ByteArray, payload: ByteArray, length: Int) {
        val session = activeSession ?: throw NotConnectedException()
        val channel = activeChannel ?: throw NotConnectedException()
        sendLock.withLock {
            session.send(Frame.Binary(true, BinaryFrame.seal(header, payload, length, channel)))
        }
    }

    /** The server said the pairing is gone or the code is unusable. */
    private class PairingRejected(val code: String, message: String) : Exception(message)

    private val http by lazy {
        HttpClient(CIO) {
            install(HttpTimeout) { connectTimeoutMillis = 5_000 }
            install(WebSockets) {
                pingIntervalMillis = 15_000
                maxFrameSize = 16L * 1024 * 1024
            }
        }
    }

    // MARK: Permissions

    /** Android 17+ blocks local-network connections without this ("Nearby devices"). */
    const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    /** Runtime permissions the bridge needs on this Android version. */
    fun requiredPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 37) add(ACCESS_LOCAL_NETWORK)
        addAll(CallMonitor.permissions)
    }

    private fun hasLocalNetworkPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < 37 ||
            ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    // MARK: Control

    fun start(context: Context, scope: CoroutineScope) {
        if (job?.isActive == true) return
        val ctx = context.applicationContext
        appContext = ctx
        this.scope = scope
        PairingStore.init(ctx)
        job = scope.launch { run(ctx) }
    }

    fun stop() {
        job?.cancel()
        job = null
        _state.value = State.Stopped
    }

    /**
     * Queues a message for the Mac if connected; otherwise drops it (the
     * Mac gets a full snapshot when the phone reconnects).
     */
    fun sendIfConnected(type: String, payload: JSONObject) {
        if (_state.value is State.Connected) outbox.trySend(type to payload)
    }

    /** Try again now instead of waiting out the backoff. */
    fun wakeUp() {
        wake.trySend(Unit)
    }

    /** Drop the current connection (if any) and start over, e.g. after forgetting the Mac. */
    fun restart() {
        val ctx = appContext ?: return
        val s = scope ?: return
        job?.cancel()
        job = s.launch { run(ctx) }
    }

    // MARK: Loop

    private suspend fun run(context: Context) {
        var failures = 0
        while (true) {
            if (!hasLocalNetworkPermission(context)) {
                _state.value = State.Waiting("Allow the Nearby devices permission for NotifyBridge so it can reach your Mac.")
                pause(3_000)
                continue
            }

            val offer = PairingStore.pending.value
            val paired = PairingStore.paired.value
            if (offer == null && paired == null) {
                if (_state.value !is State.NotPaired) _state.value = State.NotPaired()
                pause(Long.MAX_VALUE)
                continue
            }

            // A QR code names the Mac's address; otherwise find the paired Mac.
            _state.value = State.Searching
            val host = if (offer != null) {
                if (MacLocator.isReachable(offer.host)) offer.host else MacLocator.find(null)
            } else {
                MacLocator.find(paired?.lastHost)
            }

            val reason = if (host == null) {
                "Mac not found. Open NotifyBridge on the Mac and join this phone's hotspot."
            } else {
                try {
                    if (session(context, host, offer)) failures = 0
                    "Connection to the Mac closed."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PairingRejected) {
                    Log.w(TAG, "Pairing rejected: ${e.code} ${e.message}")
                    if (offer != null) {
                        // A bad QR code doesn't affect an existing pairing.
                        PairingStore.clearPending()
                        val why = "That QR code expired or was already used. Show a new one on the Mac."
                        if (PairingStore.paired.value == null) _state.value = State.NotPaired(why)
                        else _state.value = State.Waiting(why)
                    } else {
                        PairingStore.forget()
                        _state.value = State.NotPaired("The Mac no longer has this phone paired. Pair again.")
                    }
                    pause(1_000)
                    continue
                } catch (e: Exception) {
                    Log.w(TAG, "Session with $host failed: $e")
                    e.message ?: e.javaClass.simpleName
                }
            }

            failures++
            val delayMs = min(MAX_RETRY_DELAY_MS, 1000L shl min(failures - 1, 4))
            Log.i(TAG, "$reason Retrying in ${delayMs / 1000}s")
            _state.value = State.Waiting(reason)
            pause(delayMs)
        }
    }

    /** Waits up to [ms], or until [wakeUp] is called. */
    private suspend fun pause(ms: Long) {
        withTimeoutOrNull(ms) { wake.receive() }
    }

    // MARK: Session

    /** One connection. Returns true if authentication completed. */
    private suspend fun session(context: Context, host: String, offer: PairingOffer?): Boolean {
        val pairingMode = offer != null
        val key: ByteArray = offer?.secret ?: PairingStore.key()
            ?: throw PairingRejected(Protocol.ErrorCode.NOT_PAIRED, "The pairing key is missing.")
        val expectedMacId = offer?.macId ?: PairingStore.paired.value?.macId
        val phoneId = PairingStore.phoneId
        val phoneNonce = SecureChannel.randomBytes(32)

        var channel: SecureChannel? = null
        var connected = false

        _state.value = State.Connecting(host, pairingMode)
        Log.i(TAG, "Connecting to ws://$host:${NetworkConfig.PORT}${NetworkConfig.SERVER_PATH} (${if (pairingMode) "pairing" else "reconnect"})")

        try {
        http.webSocket(host = host, port = offer?.port ?: NetworkConfig.PORT, path = NetworkConfig.SERVER_PATH) {
            send(Protocol.encode(Protocol.Type.HELLO, Protocol.helloPayload(
                deviceId = phoneId,
                deviceName = deviceName(context),
                model = "${Build.MANUFACTURER} ${Build.MODEL}",
                appVersion = appVersion(context),
                nonce = Base64.encodeToString(phoneNonce, Base64.NO_WRAP),
            )))

            val handshakeTimer = launch {
                delay(HANDSHAKE_TIMEOUT_MS)
                if (!connected) {
                    Log.w(TAG, "Mac didn't authenticate in time")
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Handshake timeout"))
                }
            }

            var macNonce: ByteArray? = null
            var macName = "Mac"
            var macModel = ""

            for (frame in incoming) {
                if (frame is Frame.Binary) {
                    // File data; only valid after authentication.
                    val ch = channel ?: throw SecureChannel.ChannelException("Binary frame before authentication")
                    val (header, payload) = BinaryFrame.open(frame.data, ch)
                    FileTransfers.handleBinary(JSONObject(String(header, Charsets.UTF_8)), payload)
                    continue
                }
                if (frame !is Frame.Text) continue
                val message = try {
                    Protocol.decode(frame.readText())
                } catch (e: JSONException) {
                    Log.w(TAG, "Ignoring malformed message")
                    continue
                }
                if (message.v != Protocol.VERSION) {
                    close(CloseReason(CloseReason.Codes.PROTOCOL_ERROR, "Unsupported protocol version ${message.v}"))
                    break
                }

                val active = channel
                if (active != null) {
                    // After authentication only sealed messages are accepted.
                    if (message.type != Protocol.Type.SEALED) {
                        throw SecureChannel.ChannelException("Unencrypted message after authentication")
                    }
                    val inner = Protocol.decode(active.open(message.payload.getLong("seq"), message.payload.getString("box")))
                    handleAuthenticated(context, inner, active)
                    continue
                }

                when (message.type) {
                    Protocol.Type.HELLO -> {
                        val macId = message.payload.optString("deviceId")
                        if (expectedMacId != null && macId != expectedMacId) {
                            throw IllegalStateException("A different Mac answered at $host.")
                        }
                        macNonce = Base64.decode(message.payload.optString("nonce"), Base64.DEFAULT)
                        macName = message.payload.optString("deviceName", "Mac")
                        macModel = message.payload.optString("model", "")
                        val proof = SecureChannel.proof(key, "nb-auth-phone", macNonce!!, phoneNonce, phoneId)
                        send(Protocol.encode(Protocol.Type.AUTH, Protocol.authPayload(
                            deviceId = phoneId,
                            mode = if (pairingMode) "pair" else "reconnect",
                            proof = Base64.encodeToString(proof, Base64.NO_WRAP),
                        )))
                    }

                    Protocol.Type.AUTH_OK -> {
                        val nonce = macNonce ?: throw IllegalStateException("auth_ok before hello")
                        val macProof = Base64.decode(message.payload.optString("proof"), Base64.DEFAULT)
                        val macId = expectedMacId ?: ""
                        if (!SecureChannel.verify(macProof, key, "nb-auth-mac", phoneNonce, nonce, macId)) {
                            throw SecureChannel.ChannelException("The Mac couldn't prove it holds the pairing key.")
                        }
                        channel = SecureChannel(key, nonce, phoneNonce)
                        connected = true
                        handshakeTimer.cancel()
                        if (offer != null) {
                            PairingStore.completePairing(offer, macName)
                            Log.i(TAG, "Paired with $macName")
                        }
                        PairingStore.updateMac(macName, host)

                        // Start in sync: drop anything queued for an earlier
                        // connection, send the current notifications, then
                        // forward live updates.
                        while (outbox.tryReceive().isSuccess) { /* drain */ }
                        val authed = channel!!
                        sendSealed(authed, Protocol.Type.NOTIFICATION_LIST, NotifyListener.snapshot(context))
                        sendSealed(authed, Protocol.Type.CALL_ACCESS, CallMonitor.accessJson())
                        CallMonitor.current?.let { sendSealed(authed, Protocol.Type.CALL_STATE, it.toJson()) }
                        sendSealed(authed, DeviceStatus.TYPE, DeviceStatus.snapshot())
                        launch {
                            for ((type, payload) in outbox) sendSealed(authed, type, payload)
                        }

                        activeSession = this
                        activeChannel = authed
                        _state.value = State.Connected(host, macName, macModel)
                        FileTransfers.onConnected()
                        Log.i(TAG, "Connected to $macName ($macModel) at $host, encrypted")
                    }

                    Protocol.Type.ERROR -> {
                        val code = message.payload.optString("code")
                        val text = message.payload.optString("message")
                        Log.w(TAG, "Mac reported error: $code $text")
                        if (code == Protocol.ErrorCode.NOT_PAIRED || code == Protocol.ErrorCode.NOT_PAIRING ||
                            code == Protocol.ErrorCode.AUTH_FAILED
                        ) {
                            throw PairingRejected(code, text)
                        }
                    }

                    else -> Log.w(TAG, "Ignoring ${message.type} before authentication")
                }
            }
            handshakeTimer.cancel()
            Log.i(TAG, "WebSocket closed: ${closeReason.await()}")
        }
        } finally {
            if (activeSession != null) {
                activeSession = null
                activeChannel = null
                FileTransfers.onDisconnected()
            }
        }
        return connected
    }

    private suspend fun DefaultClientWebSocketSession.handleAuthenticated(
        context: Context,
        message: Protocol.Envelope,
        channel: SecureChannel,
    ) {
        when (message.type) {
            Protocol.Type.PING -> sendSealed(channel, Protocol.Type.PONG, re = message.id)
            Protocol.Type.PONG -> Unit
            Protocol.Type.ERROR -> Log.w(TAG, "Mac reported error: ${message.payload}")

            Protocol.Type.NOTIFICATION_DISMISS -> {
                val key = message.payload.optString("key")
                NotifyListener.dismiss(key)?.let { error ->
                    sendSealed(channel, Protocol.Type.NOTIFICATION_ACTION_RESULT, JSONObject()
                        .put("key", key).put("actionIndex", -1).put("ok", false).put("message", error), re = message.id)
                }
            }

            Protocol.Type.NOTIFICATION_ACTION -> {
                val key = message.payload.optString("key")
                val index = message.payload.optInt("actionIndex", -1)
                val text = if (message.payload.has("text") && !message.payload.isNull("text"))
                    message.payload.getString("text") else null
                val error = NotifyListener.perform(key, index, text)
                Log.i(TAG, "Action $index on $key: ${error ?: "ok"}")
                sendSealed(channel, Protocol.Type.NOTIFICATION_ACTION_RESULT, JSONObject()
                    .put("key", key).put("actionIndex", index).put("ok", error == null)
                    .put("message", error ?: JSONObject.NULL), re = message.id)
            }

            Protocol.Type.CLIPBOARD_UPDATE -> {
                val error = ClipboardSync.applyFromMac(context, message.payload.optString("text"))
                sendSealed(channel, Protocol.Type.CLIPBOARD_ACK, JSONObject()
                    .put("ok", error == null).put("message", error ?: JSONObject.NULL), re = message.id)
            }

            Protocol.Type.CLIPBOARD_ACK -> Unit

            in FileTransfers.MESSAGE_TYPES -> FileTransfers.handleJson(message.type, message.payload)

            FindPhone.RING -> FindPhone.handle(message.payload)

            in ScreenMirror.MESSAGE_TYPES -> ScreenMirror.handle(message.type, message.payload)

            Protocol.Type.CALL_ACTION -> {
                val action = message.payload.optString("action")
                val error = CallMonitor.perform(action)
                Log.i(TAG, "Call action $action: ${error ?: "ok"}")
                sendSealed(channel, Protocol.Type.CALL_ACTION_RESULT, JSONObject()
                    .put("action", action).put("ok", error == null)
                    .put("message", error ?: JSONObject.NULL), re = message.id)
            }

            else -> Log.i(TAG, "Unhandled message type '${message.type}'")
        }
    }

    private suspend fun DefaultClientWebSocketSession.sendSealed(
        channel: SecureChannel,
        type: String,
        payload: JSONObject = JSONObject(),
        re: String? = null,
    ) {
        sendLock.withLock {
            val sealed = channel.seal(Protocol.encode(type, payload, re))
            send(Protocol.encode(Protocol.Type.SEALED, Protocol.sealedPayload(sealed.seq, sealed.box)))
        }
    }

    /** The name set in Settings → About phone, e.g. "Galaxy S24". */
    private fun deviceName(context: Context): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    private fun appVersion(context: Context): String =
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "dev"
        } catch (e: Exception) {
            "dev"
        }
}
