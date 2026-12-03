package com.notifybridge.windows

import com.notifybridge.windows.core.bestEffort
import com.notifybridge.windows.core.BinaryFrame
import com.notifybridge.windows.core.Envelope
import com.notifybridge.windows.core.ErrorPayload
import com.notifybridge.windows.core.HelloPayload
import com.notifybridge.windows.core.MessageCodec
import com.notifybridge.windows.core.MessageType
import com.notifybridge.windows.core.SealedPayload
import com.notifybridge.windows.core.SecureChannel
import com.notifybridge.windows.core.string
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Acts as the Android app for the tests. The handshake mirrors Android's
 * BridgeClient.session(): hello with a fresh nonce, check the PC's id, auth
 * with the proof, verify the PC's proof, then only sealed messages. Pings
 * from the PC are answered automatically (unless [answerPings] is false).
 */
class TestPhone(
    private val port: Int,
    val phoneId: String = UUID.randomUUID().toString(),
    val deviceName: String = "Test Phone",
    var answerPings: Boolean = true,
) {
    sealed interface AuthResult {
        data class Ok(val pcHello: HelloPayload) : AuthResult
        data class Error(val code: String, val message: String) : AuthResult
        data object Closed : AuthResult
    }

    private val client = HttpClient(CIO) {
        install(WebSockets) { maxFrameSize = 16L * 1024 * 1024 }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var ws: DefaultClientWebSocketSession
    private var channel: SecureChannel? = null
    private val sendLock = Mutex()
    private var reader: Job? = null

    /** Sealed messages from the PC (pings excluded), in order. */
    private val messages = Channel<Envelope>(Channel.UNLIMITED)
    /** Messages skipped by [expect], kept for later calls. */
    private val skipped = ArrayDeque<Envelope>()
    /** Binary frames from the PC: header JSON and payload. */
    val binaries = Channel<Pair<String, ByteArray>>(Channel.UNLIMITED)
    val pingsAnswered = AtomicInteger()
    @Volatile var isClosed = false
        private set

    /** Connects and authenticates. `pcId` is the id from the QR code (or the paired PC's). */
    suspend fun connect(key: ByteArray, mode: String, pcId: String?, path: String = "/notifybridge"): AuthResult {
        ws = client.webSocketSession(host = "127.0.0.1", port = port, path = path)
        val phoneNonce = SecureChannel.randomBytes(32)
        ws.send(Frame.Text(MessageCodec.encode(MessageType.HELLO, MessageCodec.toJson(HelloPayload(
            deviceId = phoneId,
            deviceName = deviceName,
            model = "Test SM-T001",
            platform = "android",
            appVersion = "1.0.10",
            nonce = Base64.getEncoder().encodeToString(phoneNonce),
        )))))

        var pcNonce: ByteArray? = null
        var pcHello: HelloPayload? = null
        return withTimeout(10_000) {
            for (frame in ws.incoming) {
                if (frame !is Frame.Text) error("Unexpected ${frame.frameType} before authentication")
                val message = MessageCodec.decode(frame.readText())
                when (message.type) {
                    MessageType.HELLO -> {
                        val hello = message.decode<HelloPayload>()
                        if (pcId != null && hello.deviceId != pcId) error("A different PC answered: ${hello.deviceId}")
                        pcHello = hello
                        val nonce = Base64.getDecoder().decode(hello.nonce)
                        pcNonce = nonce
                        val proof = SecureChannel.proof(key, "nb-auth-phone", nonce, phoneNonce, phoneId)
                        ws.send(Frame.Text(MessageCodec.encode(MessageType.AUTH, JsonObject(mapOf(
                            "deviceId" to kotlinx.serialization.json.JsonPrimitive(phoneId),
                            "mode" to kotlinx.serialization.json.JsonPrimitive(mode),
                            "proof" to kotlinx.serialization.json.JsonPrimitive(Base64.getEncoder().encodeToString(proof)),
                        )))))
                    }
                    MessageType.AUTH_OK -> {
                        val nonce = pcNonce ?: error("auth_ok before hello")
                        val pcProof = Base64.getDecoder().decode(message.payload.string("proof"))
                        val expectedId = pcId ?: pcHello!!.deviceId
                        check(SecureChannel.verify(pcProof, key, "nb-auth-mac", phoneNonce, nonce, expectedId)) {
                            "The PC couldn't prove it holds the pairing key."
                        }
                        channel = SecureChannel(key, nonce, phoneNonce, SecureChannel.Role.PHONE)
                        startReader()
                        return@withTimeout AuthResult.Ok(pcHello!!)
                    }
                    MessageType.ERROR -> {
                        val error = message.decode<ErrorPayload>()
                        return@withTimeout AuthResult.Error(error.code, error.message)
                    }
                    else -> error("Unexpected ${message.type} before authentication")
                }
            }
            isClosed = true
            AuthResult.Closed
        }
    }

    private fun startReader() {
        reader = scope.launch {
            try {
                for (frame in ws.incoming) {
                    val ch = channel!!
                    when (frame) {
                        is Frame.Binary -> {
                            val (header, payload) = BinaryFrame.open(frame.data, ch)
                            binaries.send(String(header, Charsets.UTF_8) to payload)
                        }
                        is Frame.Text -> {
                            val outer = MessageCodec.decode(frame.readText())
                            check(outer.type == MessageType.SEALED) { "Unencrypted ${outer.type} after authentication" }
                            val sealed = outer.decode<SealedPayload>()
                            val inner = MessageCodec.decode(ch.open(sealed.seq, sealed.box))
                            if (inner.type == MessageType.PING) {
                                if (answerPings) {
                                    send(MessageType.PONG, re = inner.id)
                                    pingsAnswered.incrementAndGet()
                                }
                            } else {
                                messages.send(inner)
                            }
                        }
                        else -> Unit
                    }
                }
            } catch (e: Exception) {
                // The connection ended.
            } finally {
                isClosed = true
            }
        }
    }

    /** Sends a sealed message; returns its id. */
    suspend fun send(type: String, payload: JsonObject = JsonObject(emptyMap()), re: String? = null): String {
        val envelope = Envelope.create(type, payload, re)
        sendLock.withLock {
            val sealed = channel!!.seal(MessageCodec.encode(envelope))
            ws.send(Frame.Text(MessageCodec.encode(MessageType.SEALED, MessageCodec.toJson(SealedPayload(sealed.seq, sealed.box)))))
        }
        return envelope.id
    }

    suspend fun sendBinary(header: String, payload: ByteArray, length: Int = payload.size) {
        sendLock.withLock {
            ws.send(Frame.Binary(true, BinaryFrame.seal(header.toByteArray(Charsets.UTF_8), payload, channel!!, length)))
        }
    }

    /** Waits for the next message of [type], keeping others for later. */
    suspend fun expect(type: String, timeoutMs: Long = 5_000): Envelope {
        skipped.firstOrNull { it.type == type }?.let { skipped.remove(it); return it }
        return withTimeout(timeoutMs) {
            while (true) {
                val message = messages.receive()
                if (message.type == type) return@withTimeout message
                skipped.addLast(message)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    /** True if a message of [type] arrives within [timeoutMs]. */
    suspend fun receivesWithin(type: String, timeoutMs: Long): Boolean =
        runCatching { expect(type, timeoutMs) }.isSuccess

    suspend fun disconnect() {
        bestEffort { ws.close() }
        reader?.join()
        isClosed = true
    }

    fun shutdown() {
        scope.cancel()
        client.close()
    }
}
