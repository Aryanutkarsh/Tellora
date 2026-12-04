package com.tellora.android.mirror

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import com.tellora.android.helper.Helper
import com.tellora.android.helper.HelperProtocol
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app's connection to the remote-control helper (see [Helper]), which
 * the Mac starts over USB and announces with `mirror_helper {port, token}`.
 * The port and token are kept so the app finds the helper again after it
 * restarts; the helper itself lives until the phone reboots.
 */
object HelperLink {

    private const val TAG = "Tellora"
    private const val PREFS = "remote_control"
    private const val CONNECT_TIMEOUT_MS = 2_000

    sealed interface State {
        /** The Mac never started a helper for this phone. */
        data object None : State
        data object Connecting : State
        data class Ready(val desktop: Boolean) : State
        /** There was a helper, but it's gone (phone restarted, stopped) or outdated. */
        data class Gone(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.None)
    val state: StateFlow<State> = _state.asStateFlow()

    val isReady: Boolean get() = _state.value is State.Ready

    /** Video frames and stream events from the helper (set by ScreenMirror). */
    @Volatile var onVideo: (header: ByteArray, payload: ByteArray) -> Unit = { _, _ -> }
    @Volatile var onStream: (JSONObject) -> Unit = {}
    /** Called whenever [state] changes, to tell the Mac. */
    @Volatile var onStateChange: (State) -> Unit = {}

    private lateinit var prefs: SharedPreferences
    private val random = SecureRandom()
    private val lock = Object()
    private var socket: Socket? = null
    private var output: DataOutputStream? = null
    private var generation = 0

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains("port")) connectAsync()
    }

    /** The Mac started a helper (`mirror_helper`). */
    fun configure(port: Int, tokenHex: String): String? {
        if (HelperProtocol.parsePort(port.toString()) == null || HelperProtocol.parseToken(tokenHex) == null) {
            return "Bad helper port or token."
        }
        prefs.edit { putInt("port", port).putString("token", tokenHex) }
        // The helper was just launched: its runtime takes a second or two to start listening.
        connectAsync(retryForMs = 10_000)
        return null
    }

    /** Try again if the helper isn't connected (e.g. before mirroring starts). Blocks up to a few seconds. */
    fun ensureConnected(): Boolean {
        if (isReady) return true
        if (!prefs.contains("port")) return false
        connect()
        return isReady
    }

    fun send(command: JSONObject): Boolean {
        val bytes = command.toString().toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            val out = output ?: return false
            return try {
                HelperProtocol.writeFrame(out, HelperProtocol.KIND_JSON, bytes)
                out.flush()
                true
            } catch (e: IOException) {
                Log.w(TAG, "Couldn't reach the helper: $e")
                runCatching { socket?.close() }
                false
            }
        }
    }

    /** Ends the helper process (the Mac's "Stop remote control"). */
    fun shutdown() {
        send(JSONObject().put("cmd", "exit"))
        prefs.edit { clear() }
        disconnect()
        setState(State.None)
    }

    private fun connectAsync(retryForMs: Long = 0) {
        Thread({ connect(retryForMs) }, "Tellora-helper-link").start()
    }

    /**
     * Connects and authenticates; on success a reader thread takes over the
     * socket. A refused connection is retried for [retryForMs].
     */
    private fun connect(retryForMs: Long = 0) {
        val port = prefs.getInt("port", 0)
        val token = HelperProtocol.parseToken(prefs.getString("token", "") ?: "") ?: return
        val myGeneration: Int
        synchronized(lock) {
            disconnectLocked()
            myGeneration = ++generation
        }
        setState(State.Connecting)
        var s = Socket()
        try {
            val giveUpAt = System.currentTimeMillis() + retryForMs
            while (true) {
                try {
                    s.connect(InetSocketAddress("127.0.0.1", port), CONNECT_TIMEOUT_MS)
                    break
                } catch (e: java.net.ConnectException) {
                    if (System.currentTimeMillis() > giveUpAt || synchronized(lock) { generation != myGeneration }) throw e
                    runCatching { s.close() }
                    Thread.sleep(250)
                    s = Socket()
                }
            }
            s.tcpNoDelay = true
            s.soTimeout = 5_000
            val input = DataInputStream(BufferedInputStream(s.getInputStream(), 256 * 1024))
            val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
            val magic = ByteArray(4).also(input::readFully)
            if (!magic.contentEquals(HelperProtocol.MAGIC)) throw IOException("Not the Tellora helper")
            val serverNonce = ByteArray(HelperProtocol.NONCE_BYTES).also(input::readFully)
            val clientNonce = ByteArray(HelperProtocol.NONCE_BYTES).also(random::nextBytes)
            out.write(clientNonce)
            out.write(HelperProtocol.clientProof(token, serverNonce, clientNonce))
            out.flush()
            val proof = ByteArray(HelperProtocol.PROOF_BYTES).also(input::readFully)
            if (!HelperProtocol.proofMatches(HelperProtocol.serverProof(token, clientNonce, serverNonce), proof)) {
                throw IOException("The helper couldn't prove it has the token")
            }
            HelperProtocol.writeFrame(out, HelperProtocol.KIND_JSON, JSONObject().put("cmd", "hello").toString().toByteArray())
            out.flush()
            val hello = HelperProtocol.readFrame(input)
            val event = JSONObject(String(hello.body, Charsets.UTF_8))
            val version = event.optInt("version")
            if (version != Helper.VERSION) {
                Log.i(TAG, "The remote-control helper is version $version, this app needs ${Helper.VERSION}")
                ended(s, myGeneration, "Tellora was updated. Start remote control again.")
                return
            }
            s.soTimeout = 0
            synchronized(lock) {
                if (generation != myGeneration) {
                    runCatching { s.close() }
                    return
                }
                socket = s
                output = out
            }
            Log.i(TAG, "Connected to the remote-control helper (pid ${event.optInt("pid")}, desktop ${event.optBoolean("desktop")})")
            setState(State.Ready(event.optBoolean("desktop")))
            val connected = s
            Thread({
                try {
                    readLoop(input)
                } catch (e: Exception) {
                    Log.i(TAG, "Remote-control helper disconnected: ${e.message}")
                } finally {
                    ended(connected, myGeneration, STOPPED)
                }
            }, "Tellora-helper-read").start()
        } catch (e: Exception) {
            Log.i(TAG, "Remote-control helper not reachable: ${e.message}")
            ended(s, myGeneration, STOPPED)
        }
    }

    private const val STOPPED = "Remote control stopped. Plug in the phone and start it again."

    /** The connection [s] is over; if it was the current one, report the helper as gone. */
    private fun ended(s: Socket, myGeneration: Int, message: String) {
        runCatching { s.close() }
        val current = synchronized(lock) {
            if (generation == myGeneration) {
                socket = null
                output = null
                true
            } else {
                false
            }
        }
        if (current) {
            onStream(JSONObject().put("event", "stream").put("state", "gone"))
            setState(State.Gone(message))
        }
    }

    private fun readLoop(input: DataInputStream) {
        while (true) {
            val frame = HelperProtocol.readFrame(input)
            when (frame.kind) {
                HelperProtocol.KIND_VIDEO -> {
                    val (header, payload) = HelperProtocol.splitVideo(frame.body)
                    onVideo(header, payload)
                }
                HelperProtocol.KIND_JSON -> {
                    val event = JSONObject(String(frame.body, Charsets.UTF_8))
                    if (event.optString("event") == "stream") onStream(event)
                }
            }
        }
    }

    private fun disconnect() = synchronized(lock) { disconnectLocked() }

    private fun disconnectLocked() {
        generation++
        runCatching { socket?.close() }
        socket = null
        output = null
    }

    private fun setState(state: State) {
        if (_state.value == state) return
        _state.value = state
        onStateChange(state)
    }

    /** `mirror_helper_state` payload for the Mac. */
    fun stateJson(): JSONObject {
        val json = JSONObject()
        when (val s = _state.value) {
            State.None -> json.put("state", "none")
            State.Connecting -> json.put("state", "connecting")
            is State.Ready -> json.put("state", "ready").put("desktop", s.desktop)
            is State.Gone -> json.put("state", "gone").put("message", s.message)
        }
        return json
    }
}
