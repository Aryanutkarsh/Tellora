package com.notifybridge.windows.core

import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.origin
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.net.BindException
import java.util.Base64
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The PC's side of the connection. The PC runs the server; the phone finds it and connects. */
sealed interface ConnectionState {
    /** Server not running (stopped, or not started). */
    data object Idle : ConnectionState
    /** Opening the listening port. */
    data object Starting : ConnectionState
    /** Listening; no phone connected. */
    data object WaitingForPhone : ConnectionState
    /** A phone connected and is authenticating. */
    data class Handshaking(override val host: String) : ConnectionState
    /** Authenticated and encrypted. */
    data class Connected(override val host: String) : ConnectionState
    /** The server couldn't start; it tries again at [retryAt] (epoch ms). */
    data class Failed(val reason: String, val retryAt: Long) : ConnectionState

    val isConnected: Boolean get() = this is Connected
    val isInProgress: Boolean get() = this is Starting || this is WaitingForPhone || this is Handshaking

    val title: String
        get() = when (this) {
            Idle -> "Stopped"
            Starting -> "Starting…"
            WaitingForPhone -> "Waiting for phone"
            is Handshaking -> "Handshaking…"
            is Connected -> "Connected"
            is Failed -> "Not available"
        }

    /** The phone's address while it's connecting or connected. */
    val host: String? get() = null
}

/** Heartbeat and handshake timing (PROTOCOL.md, "Connection lifecycle"). Tests shorten them. */
data class Timing(
    val authTimeout: Duration = 8.seconds,
    val pingInterval: Duration = 15.seconds,
    val pongTimeout: Duration = 10.seconds,
    val listenerRetryDelay: Duration = 5.seconds,
)

/** What features use to talk to the connected phone. */
interface PhoneLink {
    val isConnected: Boolean
    /** Sends a sealed message. Throws [NotConnected] if no phone is connected. */
    suspend fun send(type: String, payload: JsonObject = JsonObject(emptyMap()), re: String? = null)
    /** Sends an encrypted binary frame (file data). Completes when the frame is queued on the socket. */
    suspend fun sendBinary(header: ByteArray, payload: ByteArray, length: Int = payload.size)
}

/** A feature (notifications, calls, …) that handles its own message types. */
interface Feature {
    /** Handles a message. Returns false if `message.type` isn't one of this feature's. */
    fun handle(message: Envelope): Boolean
    /** A binary frame (file data). Returns false if it isn't this feature's. */
    fun handleBinary(header: ByteArray, payload: ByteArray): Boolean = false
    fun phoneConnected() {}
    fun phoneDisconnected() {}
}

class NotConnected : Exception("The phone isn't connected.")

/**
 * Runs the PC's WebSocket server and manages the phone's connection:
 * `hello`, authentication (or first-time pairing), encryption, heartbeats,
 * and replacing a stale connection when the phone reconnects.
 *
 * The PC is the server because the phone's hotspot firewall blocks
 * connections from hotspot clients to the phone, but allows the phone to
 * connect to them.
 *
 * All session logic runs on [dispatcher], a single-threaded view, so state
 * needs no locks (the Mac does the same on the main actor).
 */
class ConnectionManager(
    private val pairing: PairingStore,
    private val port: Int,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val timing: Timing = Timing(),
) : PhoneLink {

    data class ActivityEntry(val time: Long, val text: String)

    // MARK: Observed state

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    /** The authenticated phone's `hello`, present while connected. */
    private val _phone = MutableStateFlow<HelloPayload?>(null)
    val phone: StateFlow<HelloPayload?> = _phone.asStateFlow()

    /** Epoch ms when the current phone connected. */
    private val _connectedSince = MutableStateFlow<Long?>(null)
    val connectedSince: StateFlow<Long?> = _connectedSince.asStateFlow()

    /** The connected phone's battery and network, from `device_status`. */
    private val _phoneStatus = MutableStateFlow<DeviceStatus?>(null)
    val phoneStatus: StateFlow<DeviceStatus?> = _phoneStatus.asStateFlow()

    /** True while the phone is ringing because of "Ring Phone". */
    private val _phoneRinging = MutableStateFlow(false)
    val phoneRinging: StateFlow<Boolean> = _phoneRinging.asStateFlow()

    private val _activity = MutableStateFlow<List<ActivityEntry>>(emptyList())
    val activity: StateFlow<List<ActivityEntry>> = _activity.asStateFlow()

    override val isConnected: Boolean get() = _state.value.isConnected

    /** Called with each `device_status` (battery alerts). */
    var onDeviceStatus: ((DeviceStatus, String) -> Unit)? = null

    var features: List<Feature> = emptyList()

    // MARK: Private

    /** One accepted connection and what it has proven so far. */
    private class Session(val ws: DefaultWebSocketServerSession, val host: String, val job: Job) {
        val pcNonce: ByteArray = SecureChannel.randomBytes(32)
        var hello: HelloPayload? = null
        var channel: SecureChannel? = null
        /** Sealed messages carry sequence numbers, so sends must not interleave. */
        val sendLock = Mutex()
        val pongs = Channel<Unit>(Channel.CONFLATED)
    }

    private var server: EmbeddedServer<*, *>? = null
    private var running = false
    private var retryJob: Job? = null
    /** The authenticated session. */
    private var current: Session? = null
    /** Every open session, including ones not yet authenticated. */
    private val sessions = mutableSetOf<Session>()

    // MARK: - Control

    fun start() = scope.launch(dispatcher) {
        if (running) return@launch
        running = true
        startListener()
    }

    fun stop() = scope.launch(dispatcher) { stopNow() }

    fun restart() = scope.launch(dispatcher) {
        stopNow()
        running = true
        startListener()
    }

    suspend fun stopAndWait() = withContext(dispatcher) { stopNow() }

    private suspend fun stopNow() {
        running = false
        retryJob?.cancel()
        retryJob = null
        endAllSessions()
        server?.let { s -> withContext(Dispatchers.IO) { s.stop(200, 1_000) } }
        server = null
        _state.value = ConnectionState.Idle
    }

    /** Unpairs a phone and drops its connection if it's connected. */
    fun forget(deviceId: String) = scope.launch(dispatcher) {
        pairing.remove(deviceId)
        val session = current
        if (session != null && session.hello?.deviceId == deviceId) {
            record("Removed ${session.hello?.deviceName ?: "the phone"}; disconnected it.")
            session.job.cancel()
        }
    }

    /** Makes the phone ring loudly (even on silent) so you can find it, or stops it. */
    fun ringPhone(ring: Boolean) = scope.launch(dispatcher) {
        try {
            send(MessageType.FIND_PHONE, MessageCodec.toJson(FindPhoneRingPayload(ring)))
            _phoneRinging.value = ring
        } catch (e: Exception) {
            record("Couldn't reach the phone: ${e.message}")
        }
    }

    // MARK: - Listener

    private suspend fun startListener() {
        _state.value = ConnectionState.Starting
        try {
            val engine = embeddedServer(CIO, port = port, host = "0.0.0.0") {
                install(WebSockets) {
                    // No server-side WebSocket pings: the protocol has its own
                    // (sealed ping/pong). Ktor still answers the phone's pings.
                    pingPeriod = null
                    maxFrameSize = ProtocolInfo.MAX_FRAME
                    masking = false
                }
                routing {
                    // The phone uses /notifybridge; like the Mac, accept any path.
                    webSocket("{path...}") { accept(this) }
                }
            }
            withContext(Dispatchers.IO) { engine.start(wait = false) }
            server = engine
            Log.i(TAG, "Listening on port $port")
            record("Waiting for the phone on port $port.")
            if (current == null) _state.value = ConnectionState.WaitingForPhone
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            listenerFailed(e)
        }
    }

    private fun listenerFailed(error: Throwable) {
        server = null
        if (!running) return
        val reason = if (error is BindException || error.cause is BindException) {
            "Port $port is in use. Is another copy of NotifyBridge running?"
        } else {
            "Couldn't start the server: ${error.message ?: error.javaClass.simpleName}"
        }
        Log.e(TAG, reason)
        record(reason)
        _state.value = ConnectionState.Failed(reason, System.currentTimeMillis() + timing.listenerRetryDelay.inWholeMilliseconds)
        retryJob = scope.launch(dispatcher) {
            delay(timing.listenerRetryDelay)
            if (running && server == null) startListener()
        }
    }

    // MARK: - Sessions

    /**
     * A connection arrived. It doesn't replace the current phone until it
     * authenticates, so port probes and stray clients can't knock out a
     * working session; they time out instead.
     */
    private suspend fun accept(ws: DefaultWebSocketServerSession) = withContext(dispatcher) {
        val host = ws.call.request.origin.remoteAddress.substringBefore('%')
        val session = Session(ws, host, coroutineContext.job)
        sessions += session
        try {
            runSession(session)
        } finally {
            sessions -= session
        }
    }

    private fun endAllSessions() {
        for (session in sessions.toList()) session.job.cancel()
        sessions.clear()
        if (current != null) {
            current = null
            clearPhone()
        }
    }

    private suspend fun runSession(session: Session) {
        val host = session.host
        if (current == null) _state.value = ConnectionState.Handshaking(host)
        Log.i(TAG, "Connection from $host")

        val reason = try {
            sendPlain(session, MessageType.HELLO, MessageCodec.toJson(thisPc(session.pcNonce)))
            coroutineScope {
                val heartbeat = launch { heartbeatLoop(session) }
                try {
                    receiveLoop(session)
                } finally {
                    heartbeat.cancel()
                }
            }
            "The phone disconnected."
        } catch (e: CancellationException) {
            if (current === session) {
                // Forgotten, replaced or stopped: still tidy up below.
                "The phone disconnected."
            } else {
                throw e
            }
        } catch (e: Exception) {
            describe(e)
        } finally {
            // Must not throw here (a cancelled session can't suspend): the cleanup below has to run.
            try {
                session.ws.close(CloseReason(CloseReason.Codes.NORMAL, "Bye"))
            } catch (e: Throwable) {
                // already closed or cancelled; Ktor closes the socket when the handler returns
            }
        }

        if (current !== session) {
            // Never authenticated (a probe, a stray or unpaired client), or
            // replaced by a newer connection.
            Log.i(TAG, "Connection from $host closed before authenticating: $reason")
            // Port probes never say hello; only report real phones that failed.
            val hello = session.hello
            if (hello != null && session.channel == null) record("${hello.deviceName} couldn't connect: $reason")
            if (current == null && server != null && running) _state.value = ConnectionState.WaitingForPhone
            return
        }
        current = null
        clearPhone()
        record(reason)
        Log.i(TAG, "Session with $host ended: $reason")
        _state.value = if (server != null && running) ConnectionState.WaitingForPhone else ConnectionState.Idle
    }

    private fun clearPhone() {
        _phone.value = null
        _connectedSince.value = null
        _phoneStatus.value = null
        _phoneRinging.value = false
        features.forEach { bestEffort { it.phoneDisconnected() } }
    }

    private suspend fun receiveLoop(session: Session) {
        for (frame in session.ws.incoming) {
            when (frame) {
                is Frame.Binary -> {
                    // Binary frames are only valid after authentication (file data).
                    val channel = session.channel ?: throw ConnectionError("The phone sent a message before authenticating.")
                    val (header, payload) = BinaryFrame.open(frame.data, channel)
                    if (features.none { it.handleBinary(header, payload) }) Log.i(TAG, "Ignoring a binary frame")
                }
                is Frame.Text -> handleText(session, frame.readText())
                else -> Unit   // ping/pong/close are handled by Ktor
            }
        }
    }

    private suspend fun handleText(session: Session, text: String) {
        val message = try {
            MessageCodec.decode(text)
        } catch (e: UnsupportedVersion) {
            bestEffort {
                sendPlain(session, MessageType.ERROR, MessageCodec.toJson(
                    ErrorPayload(ErrorCode.UNSUPPORTED_VERSION, "PC supports protocol v${ProtocolInfo.VERSION}")))
            }
            throw e
        } catch (e: MalformedMessage) {
            // Not an envelope: say so, and keep the connection.
            Log.w(TAG, "Ignoring message: ${e.message}")
            val error = MessageCodec.toJson(ErrorPayload(ErrorCode.BAD_MESSAGE, "That wasn't a valid message."))
            bestEffort { if (session.channel != null) sendSealed(session, MessageType.ERROR, error) else sendPlain(session, MessageType.ERROR, error) }
            return
        }

        val channel = session.channel
        if (channel != null) {
            // After authentication only sealed messages are accepted.
            if (message.type != MessageType.SEALED) {
                throw ConnectionError("The phone sent an unencrypted message after authenticating.")
            }
            val sealed = message.decode<SealedPayload>()
            val inner = MessageCodec.decode(channel.open(sealed.seq, sealed.box))
            handleAuthenticated(session, inner)
        } else {
            handleBeforeAuth(session, message)
        }
    }

    /** `hello` then `auth`. Anything else before authentication closes the connection. */
    private suspend fun handleBeforeAuth(session: Session, message: Envelope) {
        when (message.type) {
            MessageType.HELLO -> {
                val hello = runCatching { message.decode<HelloPayload>() }.getOrNull()
                    ?: throw MalformedMessage("bad hello payload")
                if (hello.platform != "android") {
                    bestEffort {
                        sendPlain(session, MessageType.ERROR, MessageCodec.toJson(
                            ErrorPayload(ErrorCode.NOT_A_PHONE, "Only the Android app can connect to the PC")))
                    }
                    throw ConnectionError("A ${hello.platform} client tried to connect as the phone.")
                }
                val nonce = decodeBase64(hello.nonce)
                if (nonce == null || nonce.size != 32) throw MalformedMessage("hello without a valid nonce")
                session.hello = hello
            }

            MessageType.AUTH -> {
                val auth = runCatching { message.decode<AuthPayload>() }.getOrNull()
                val hello = session.hello
                val phoneNonce = hello?.let { decodeBase64(it.nonce) }
                val proof = auth?.let { decodeBase64(it.proof) }
                if (auth == null || hello == null || hello.deviceId != auth.deviceId || phoneNonce == null || proof == null) {
                    throw MalformedMessage("auth before hello")
                }

                // The key depends on the mode: the QR secret to pair, the stored key to reconnect.
                val key: ByteArray = if (auth.mode == "pair") {
                    pairing.activePairingSecret ?: run {
                        sendError(session, ErrorCode.NOT_PAIRING, "The QR code expired or was already used. Show a new one on the PC.")
                        throw ConnectionError("Authentication failed: pairing attempt without an active QR code.")
                    }
                } else {
                    pairing.key(auth.deviceId) ?: run {
                        sendError(session, ErrorCode.NOT_PAIRED, "This phone isn't paired with this PC.")
                        throw ConnectionError("Authentication failed: ${hello.deviceName} isn't paired.")
                    }
                }

                if (!SecureChannel.verify(proof, key, "nb-auth-phone", session.pcNonce, phoneNonce, auth.deviceId)) {
                    sendError(session, ErrorCode.AUTH_FAILED, "Authentication failed.")
                    throw ConnectionError("Authentication failed: wrong key from ${hello.deviceName}.")
                }

                if (auth.mode == "pair") {
                    pairing.completePairing(hello, key)
                    record("Paired with ${hello.deviceName}.")
                } else {
                    pairing.touch(hello)
                }

                val pcProof = SecureChannel.proof(key, "nb-auth-mac", phoneNonce, session.pcNonce, pairing.pcId)
                sendPlain(session, MessageType.AUTH_OK, MessageCodec.toJson(AuthOkPayload(Base64.getEncoder().encodeToString(pcProof))))
                session.channel = SecureChannel(key, session.pcNonce, phoneNonce, SecureChannel.Role.MAC)
                becomeCurrent(session, hello)
            }

            MessageType.ERROR -> {
                val error = runCatching { message.decode<ErrorPayload>() }.getOrNull()
                record("Phone reported an error: ${error?.message} (${error?.code}).")
            }

            else -> throw ConnectionError("The phone sent a message before authenticating.")
        }
    }

    private fun becomeCurrent(session: Session, hello: HelloPayload) {
        // The newest authenticated connection wins; close the one it replaces.
        val old = current
        if (old != null && old !== session) {
            current = null
            old.job.cancel()
            clearPhone()
        }
        current = session
        _phone.value = hello
        _connectedSince.value = System.currentTimeMillis()
        _state.value = ConnectionState.Connected(session.host)
        features.forEach { bestEffort { it.phoneConnected() } }
        record("Connected to ${hello.deviceName} at ${session.host} (encrypted).")
        Log.i(TAG, "Authenticated ${hello.deviceName} (${hello.model})")
    }

    private suspend fun handleAuthenticated(session: Session, message: Envelope) {
        when (message.type) {
            MessageType.PING -> sendSealed(session, MessageType.PONG, re = message.id)
            MessageType.PONG -> session.pongs.trySend(Unit)
            MessageType.ERROR -> {
                val error = runCatching { message.decode<ErrorPayload>() }.getOrNull()
                record("Phone reported an error: ${error?.message} (${error?.code}).")
            }
            MessageType.DEVICE_STATUS -> {
                val status = runCatching { message.decode<DeviceStatus>() }.getOrNull()
                _phoneStatus.value = status
                if (status != null) onDeviceStatus?.invoke(status, _phone.value?.deviceName ?: "Your phone")
            }
            MessageType.FIND_PHONE_STATE ->
                _phoneRinging.value = runCatching { message.decode<FindPhoneStatePayload>().ringing }.getOrDefault(false)
            else -> {
                // Unknown types are ignored, so a newer phone won't break this PC
                // (mirror_* lands here too: no screen mirroring on Windows).
                if (features.none { it.handle(message) }) Log.i(TAG, "Unhandled message type ${message.type}")
            }
        }
    }

    private suspend fun heartbeatLoop(session: Session) {
        delay(timing.authTimeout)
        if (session.channel == null) throw ConnectionError("The phone connected but didn't authenticate in time.")

        while (true) {
            delay(timing.pingInterval)
            if (current !== session) throw ConnectionError("A newer connection from the phone replaced this one.")
            while (session.pongs.tryReceive().isSuccess) { /* stale */ }
            // A dead socket can block the send itself, so time the whole round trip.
            val answered = withTimeoutOrNull(timing.pongTimeout) {
                sendSealed(session, MessageType.PING)
                session.pongs.receive()
            }
            if (answered == null) throw ConnectionError("The phone stopped responding.")
        }
    }

    // MARK: - Sending

    private suspend fun sendPlain(session: Session, type: String, payload: JsonObject, re: String? = null) {
        session.sendLock.withLock { session.ws.send(Frame.Text(MessageCodec.encode(type, payload, re))) }
    }

    private suspend fun sendError(session: Session, code: String, message: String) {
        bestEffort { sendPlain(session, MessageType.ERROR, MessageCodec.toJson(ErrorPayload(code, message))) }
    }

    /** Seals and queues the frame under the session's lock, so sequence numbers go out in order. */
    private suspend fun sendSealed(session: Session, type: String, payload: JsonObject = JsonObject(emptyMap()), re: String? = null) {
        val channel = session.channel ?: throw NotConnected()
        val inner = MessageCodec.encode(type, payload, re)
        session.sendLock.withLock {
            val sealed = channel.seal(inner)
            val outer = MessageCodec.encode(MessageType.SEALED, MessageCodec.toJson(SealedPayload(sealed.seq, sealed.box)))
            session.ws.send(Frame.Text(outer))
        }
    }

    override suspend fun send(type: String, payload: JsonObject, re: String?) {
        val session = withContext(dispatcher) { current } ?: throw NotConnected()
        sendSealed(session, type, payload, re)
    }

    override suspend fun sendBinary(header: ByteArray, payload: ByteArray, length: Int) {
        val session = withContext(dispatcher) { current } ?: throw NotConnected()
        val channel = session.channel ?: throw NotConnected()
        session.sendLock.withLock {
            session.ws.send(Frame.Binary(true, BinaryFrame.seal(header, payload, channel, length)))
        }
    }

    // MARK: - Helpers

    private fun thisPc(nonce: ByteArray) = HelloPayload(
        deviceId = pairing.pcId,
        deviceName = Platform.computerName,
        model = Platform.model,
        platform = "windows",
        appVersion = Platform.APP_VERSION,
        capabilities = emptyList(),
        nonce = Base64.getEncoder().encodeToString(nonce),
    )

    private fun record(text: String) {
        Log.i(TAG, text)
        _activity.update { (it + ActivityEntry(System.currentTimeMillis(), text)).takeLast(50) }
    }

    private fun describe(error: Throwable): String = when (error) {
        is ConnectionError, is SecureChannel.ChannelException, is UnsupportedVersion, is MalformedMessage ->
            error.message ?: "The connection failed."
        is java.io.IOException, is kotlinx.coroutines.channels.ClosedReceiveChannelException,
        is kotlinx.coroutines.channels.ClosedSendChannelException -> "The phone disconnected."
        else -> error.message ?: error.javaClass.simpleName
    }

    private fun decodeBase64(text: String): ByteArray? = try {
        Base64.getMimeDecoder().decode(text)
    } catch (e: IllegalArgumentException) {
        null
    }

    private class ConnectionError(message: String) : Exception(message)

    private companion object {
        const val TAG = "Connection"
    }
}

/** For log lines and ids. */
internal fun newId(): String = UUID.randomUUID().toString().uppercase()
