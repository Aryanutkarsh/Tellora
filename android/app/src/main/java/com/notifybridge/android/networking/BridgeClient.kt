package com.notifybridge.android.networking

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.min

/**
 * Keeps the phone connected to the Mac. The Mac runs the WebSocket server;
 * the phone finds it on the hotspot ([MacLocator]) and connects, then speaks
 * protocol v1 (see [Protocol]): `hello` both ways, `ping`/`pong`, `error`.
 */
object BridgeClient {

    private const val TAG = "NotifyBridge"
    private const val PREFS = "bridge"
    private const val KEY_LAST_HOST = "lastMacHost"
    private const val HANDSHAKE_TIMEOUT_MS = 8_000L
    private const val MAX_RETRY_DELAY_MS = 15_000L

    sealed interface State {
        data object Stopped : State
        data object Searching : State
        data class Connecting(val host: String) : State
        data class Connected(val host: String, val macName: String, val macModel: String) : State
        data class Waiting(val reason: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Stopped)
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    private val http by lazy {
        HttpClient(CIO) {
            install(HttpTimeout) { connectTimeoutMillis = 5_000 }
            install(WebSockets) {
                pingIntervalMillis = 15_000
                maxFrameSize = 16L * 1024 * 1024
            }
        }
    }

    /** Android 17+ blocks local-network connections without this ("Nearby devices"). */
    const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    /** Runtime permissions the bridge needs on this Android version. */
    fun requiredPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 37) add(ACCESS_LOCAL_NETWORK)
    }

    private fun hasLocalNetworkPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < 37 ||
            ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    fun start(context: Context, scope: CoroutineScope) {
        if (job?.isActive == true) return
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hello = Protocol.helloPayload(
            deviceName = deviceName(appContext),
            model = "${Build.MANUFACTURER} ${Build.MODEL}",
            appVersion = appVersion(appContext),
        )

        job = scope.launch {
            var failures = 0
            while (isActive) {
                if (!hasLocalNetworkPermission(appContext)) {
                    _state.value = State.Waiting(
                        "Allow the Nearby devices permission for NotifyBridge so it can reach your Mac."
                    )
                    delay(3_000)
                    continue
                }
                _state.value = State.Searching
                val host = MacLocator.find(prefs.getString(KEY_LAST_HOST, null))
                val reason = if (host == null) {
                    "Mac not found. Open NotifyBridge on the Mac and join this phone's hotspot."
                } else {
                    try {
                        val connected = session(host, hello) { prefs.edit().putString(KEY_LAST_HOST, host).apply() }
                        if (connected) failures = 0
                        "Connection to the Mac closed."
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Session with $host failed: $e")
                        e.message ?: e.javaClass.simpleName
                    }
                }
                failures++
                val delayMs = min(MAX_RETRY_DELAY_MS, 1000L shl min(failures - 1, 4))
                Log.i(TAG, "$reason Retrying in ${delayMs / 1000}s")
                _state.value = State.Waiting(reason)
                delay(delayMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _state.value = State.Stopped
    }

    /** One connection. Returns true if the handshake completed. */
    private suspend fun session(host: String, hello: JSONObject, onConnected: () -> Unit): Boolean {
        var connected = false
        _state.value = State.Connecting(host)
        Log.i(TAG, "Connecting to ws://$host:${NetworkConfig.PORT}${NetworkConfig.SERVER_PATH}")

        http.webSocket(host = host, port = NetworkConfig.PORT, path = NetworkConfig.SERVER_PATH) {
            send(Protocol.encode(Protocol.Type.HELLO, hello))

            val handshakeTimer = launch {
                delay(HANDSHAKE_TIMEOUT_MS)
                if (!connected) {
                    Log.w(TAG, "Mac didn't say hello in time")
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "No hello"))
                }
            }

            for (frame in incoming) {
                if (frame !is Frame.Text) continue
                val text = frame.readText()
                Log.d(TAG, "Received: $text")

                val message = try {
                    Protocol.decode(text)
                } catch (e: JSONException) {
                    send(Protocol.encode(Protocol.Type.ERROR,
                        Protocol.errorPayload(Protocol.ErrorCode.BAD_MESSAGE, "Not a valid envelope: ${e.message}")))
                    continue
                }

                if (message.v != Protocol.VERSION) {
                    send(Protocol.encode(Protocol.Type.ERROR,
                        Protocol.errorPayload(Protocol.ErrorCode.UNSUPPORTED_VERSION,
                            "Phone supports protocol v${Protocol.VERSION}"), re = message.id))
                    close(CloseReason(CloseReason.Codes.PROTOCOL_ERROR, "Unsupported protocol version ${message.v}"))
                    break
                }

                when (message.type) {
                    Protocol.Type.HELLO -> {
                        val name = message.payload.optString("deviceName", "Mac")
                        val model = message.payload.optString("model", "")
                        connected = true
                        handshakeTimer.cancel()
                        onConnected()
                        _state.value = State.Connected(host, name, model)
                        Log.i(TAG, "Connected to $name ($model) at $host")
                    }

                    Protocol.Type.PING ->
                        send(Protocol.encode(Protocol.Type.PONG, re = message.id))

                    Protocol.Type.PONG -> Unit

                    Protocol.Type.ERROR ->
                        Log.w(TAG, "Mac reported error: ${message.payload}")

                    else -> send(Protocol.encode(Protocol.Type.ERROR,
                        Protocol.errorPayload(Protocol.ErrorCode.UNKNOWN_TYPE,
                            "Unknown message type '${message.type}'"), re = message.id))
                }
            }
            handshakeTimer.cancel()
            Log.i(TAG, "WebSocket closed: ${closeReason.await()}")
        }
        return connected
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
