package com.tellora.android.networking

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.tellora.android.calls.CallMonitor
import com.tellora.android.clipboard.ClipboardImageRules
import com.tellora.android.clipboard.ClipboardSync
import com.tellora.android.files.FileTransfers
import com.tellora.android.findphone.FindPhone
import com.tellora.android.mirror.HelperLink
import com.tellora.android.mirror.ScreenMirror
import com.tellora.android.mirror.VideoEncoder
import com.tellora.android.status.DeviceStatus
import com.tellora.android.notifications.NotifyListener
import com.tellora.android.pairing.PairingOffer
import com.tellora.android.pairing.PairingStore
import com.tellora.android.update.AppUpdate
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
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
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * Keeps the phone connected to its paired computer. The computer runs the
 * WebSocket server; the phone finds it on the Wi-Fi or its hotspot
 * ([MacLocator]) and connects.
 *
 * Each connection: the computer's `hello` first (its id and a fresh nonce),
 * checked against the paired computer before the phone says anything about
 * itself; then the phone's `hello` and `auth` (first-time pairing with the QR
 * secret, or reconnect with the stored key), the computer's `auth_ok`, and
 * from then on only encrypted `sealed` messages.
 */
object BridgeClient {

    private const val TAG = "Tellora"
    private const val HANDSHAKE_TIMEOUT_MS = 8_000L
    private const val MAX_RETRY_DELAY_MS = 15_000L

    sealed interface State {
        data object Stopped : State
        /** No paired Mac and no QR code scanned. */
        data class NotPaired(val reason: String? = null) : State
        data object Searching : State
        data class Connecting(val host: String, val pairing: Boolean) : State
        data class Connected(val host: String, val macName: String, val macModel: String) : State
        /** A working connection was lost; finding the Mac again. */
        data class Reconnecting(val reason: String) : State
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

    // MARK: Liveness
    //
    // A connection can die without either side being told (the Mac changed
    // network, Wi-Fi went away under it). TCP then takes minutes to notice, and
    // the phone would show Connected all that time. So the phone watches for
    // silence: the Mac pings every 15 s; after a few quiet seconds, or a
    // network change, the phone pings too, and that must be answered quickly.
    // So a Mac that left the network is noticed in about 12 s, not 35.

    /** No frame from the Mac for this long means the connection is dead. */
    private const val SILENCE_TIMEOUT_MS = 35_000L
    /** Quiet this long, the phone checks the Mac is still there. */
    private const val IDLE_PROBE_AFTER_MS = 6_000L
    /** The Mac must answer the phone's ping within this. */
    private const val PROBE_TIMEOUT_MS = 6_000L

    @Volatile private var lastFrameAt = 0L
    @Volatile private var probeSentAt = 0L
    /** Asks the running session to check the Mac is still there. */
    private val livenessCheck = Channel<Unit>(Channel.CONFLATED)

    /** The connection was authenticated, then stopped working. */
    private class ConnectionLost(message: String) : Exception(message)

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var hotspotReceiver: BroadcastReceiver? = null

    /** Sealed messages carry sequence numbers, so sends must not interleave. */
    private val sendLock = Mutex()

    /** The authenticated connection, for features that send with back-pressure (files). */
    @Volatile private var activeSession: DefaultClientWebSocketSession? = null
    @Volatile private var activeChannel: SecureChannel? = null

    class NotConnectedException : Exception("Your computer isn't connected.")

    /** The connected computer's `hello.capabilities` (empty for computers that list none, e.g. Windows). */
    @Volatile private var peerCapabilities: Set<String> = emptySet()

    /** Whether the connected computer advertised [capability] in its `hello`. */
    fun peerSupports(capability: String): Boolean = capability in peerCapabilities

    /** Sends a sealed JSON message now, waiting until it's written. */
    suspend fun sendJson(type: String, payload: JSONObject) {
        val session = activeSession ?: throw NotConnectedException()
        val channel = activeChannel ?: throw NotConnectedException()
        session.sendSealed(channel, type, payload)
    }

    /** Sends an encrypted binary frame (file data), waiting until it's written. */
    suspend fun sendBinary(
        header: ByteArray,
        payload: ByteArray,
        length: Int,
        /** Changes the header just before sealing (latency measurement stamps it). */
        stamp: ((ByteArray) -> ByteArray)? = null,
    ) {
        val session = activeSession ?: throw NotConnectedException()
        val channel = activeChannel ?: throw NotConnectedException()
        sendLock.withLock {
            val h = stamp?.invoke(header) ?: header
            session.send(Frame.Binary(true, BinaryFrame.seal(h, payload, length, channel)))
        }
    }

    /**
     * The computer at [host] isn't the one we're paired with (its `hello`
     * named [seenId]). Nothing about the phone was sent to it.
     */
    private class WrongComputer(val host: String, val seenId: String) :
        Exception("A different computer answered at $host.")

    /** [host] accepted the connection but its `hello` never came. */
    private class Unresponsive(val host: String) :
        Exception("The computer at $host didn't answer.")

    /** The server said the pairing is gone or the code is unusable. */
    private class PairingRejected(val code: String, message: String) : Exception(message)

    /** Local only: the stored pairing key can't be decrypted (its Keystore key is gone). */
    private const val KEY_UNREADABLE = "key_unreadable"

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
        watchNetworks(ctx)
        job = scope.launch { run(ctx) }
    }

    fun stop() {
        job?.cancel()
        job = null
        appContext?.let { unwatchNetworks(it) }
        MacBrowser.stop()
        _state.value = State.Stopped
    }

    /**
     * Wi-Fi or the hotspot turning on or off can strand the connection on a
     * path that no longer works, or make the Mac reachable again: check the
     * live connection, or retry now instead of waiting out the backoff.
     *
     * A network that goes away is acted on at once. A network that comes up
     * is acted on when it is really usable: when it has a local IPv4 address
     * (Wi-Fi: its LinkProperties; hotspot: the swlan/ap interface), or after
     * [NetworkReadiness.MAX_WAIT_MS] at the latest.
     */
    private fun watchNetworks(context: Context) {
        if (networkCallback != null) return
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            /** Each network's usable IPv4 addresses, to react only when they change. */
            private val known = ConcurrentHashMap<Network, Set<String>>()

            override fun onAvailable(network: Network) {
                known[network] = usableIpv4(cm.getLinkProperties(network))
                networkUp("network available") { networkReady(cm, network) }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val now = usableIpv4(linkProperties)
                val before = known.put(network, now)
                if (!before.isNullOrEmpty() && before != now && now.isNotEmpty()) {
                    // An established network got a new address (e.g. a new DHCP lease).
                    networkUp("addresses changed on ${linkProperties.interfaceName}") { networkReady(cm, network) }
                } else {
                    // Maybe the address a waiting networkUp is looking for.
                    readinessPoke.trySend(Unit)
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                // e.g. Wi-Fi validated and became the default network.
                readinessPoke.trySend(Unit)
            }

            override fun onLost(network: Network) {
                known.remove(network)
                networkDown("network lost")
            }
        }
        val request = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        try {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't watch network changes: $e")
        }
        // The hotspot isn't a "network" to apps; its on/off broadcast still arrives.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.getIntExtra(EXTRA_WIFI_AP_STATE, -1)) {
                    WIFI_AP_STATE_ENABLED -> networkUp("hotspot on") { hotspotReady() }
                    WIFI_AP_STATE_DISABLED -> networkDown("hotspot off")
                    else -> Unit   // enabling/disabling: wait for the final state
                }
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(WIFI_AP_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        hotspotReceiver = receiver
    }

    private fun unwatchNetworks(context: Context) {
        networkCallback?.let { runCatching { context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        networkCallback = null
        hotspotReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        hotspotReceiver = null
    }

    // android.net.wifi.WifiManager's hotspot broadcast (hidden API constants).
    private const val WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    private const val EXTRA_WIFI_AP_STATE = "wifi_state"
    private const val WIFI_AP_STATE_DISABLED = 11
    private const val WIFI_AP_STATE_ENABLED = 13

    /** When a local network last became ready (elapsedRealtime); 0 if never. */
    @Volatile private var lastNetworkUpAt = 0L
    /** When a network last started coming up (elapsedRealtime); 0 if never. */
    @Volatile private var lastNetworkEventAt = 0L
    /** Re-check readiness now (link properties changed) instead of at the next poll. */
    private val readinessPoke = Channel<Unit>(Channel.CONFLATED)

    /** The usable local IPv4 addresses on [lp] (Wi-Fi, not mobile data or VPNs). */
    private fun usableIpv4(lp: LinkProperties?): Set<String> {
        val name = lp?.interfaceName ?: return emptySet()
        if (!MacLocator.isLocalInterface(name)) return emptySet()
        return lp.linkAddresses
            .filter { MacLocator.isUsableAddress(it.address, it.prefixLength) }
            .mapNotNull { la -> la.address.hostAddress?.let { "$it/${la.prefixLength}" } }
            .toSet()
    }

    /**
     * Null while [network] is a local network that can't carry the
     * connection yet; otherwise what to log (empty for networks that don't
     * matter here, like mobile data, or one that's gone).
     *
     * Ready means it has a local IPv4 address *and* is the default network:
     * the phone's sockets aren't bound to a network, so until Wi-Fi has
     * been validated and replaced mobile data as the default, connections
     * to addresses on it fail even though it has an address.
     */
    private fun networkReady(cm: ConnectivityManager, network: Network): String? {
        val lp = cm.getLinkProperties(network) ?: return ""
        val name = lp.interfaceName ?: return ""
        if (!MacLocator.isLocalInterface(name)) return ""
        val addresses = usableIpv4(lp)
        if (addresses.isEmpty() || cm.activeNetwork != network) return null
        return "$name ${addresses.joinToString()}"
    }

    /** Like [networkReady], for the hotspot: its swlan/ap interface has an IPv4 address. */
    private fun hotspotReady(): String? =
        MacLocator.localSubnets().firstOrNull { it.subnet.isHotspot }
            ?.let { "${it.name} ${Ipv4.format(it.subnet.address)}/${it.subnet.prefix}" }

    /** A network went away: check the connection now. */
    private fun networkDown(why: String) {
        DeviceStatus.networksChanged()
        val s = scope ?: return
        s.launch {
            Log.i(TAG, "Network change ($why): checking the connection")
            if (_state.value is State.Connected) livenessCheck.trySend(Unit) else wakeUp()
        }
    }

    /**
     * A network came up: wait until [ready] says it's usable (see
     * [networkReady]), at most [NetworkReadiness.MAX_WAIT_MS], then check
     * the connection or retry now.
     */
    private fun networkUp(why: String, ready: () -> String?) {
        DeviceStatus.networksChanged()
        val s = scope ?: return
        lastNetworkEventAt = SystemClock.elapsedRealtime()
        s.launch {
            val start = SystemClock.elapsedRealtime()
            var detail: String?
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - start
                detail = runCatching(ready).getOrNull()
                when (NetworkReadiness.decide(elapsed, detail != null)) {
                    NetworkReadiness.Decision.READY -> {
                        if (!detail.isNullOrEmpty()) {
                            lastNetworkUpAt = SystemClock.elapsedRealtime()
                            Log.i(TAG, "Network ready after $elapsed ms ($why: $detail)")
                        }
                        break
                    }
                    NetworkReadiness.Decision.TIMED_OUT -> {
                        lastNetworkUpAt = SystemClock.elapsedRealtime()
                        Log.i(TAG, "Network not ready after $elapsed ms ($why); going ahead anyway")
                        break
                    }
                    NetworkReadiness.Decision.WAIT ->
                        withTimeoutOrNull(READINESS_POLL_MS) { readinessPoke.receive() }
                }
            }
            if (detail == "") {
                // Not a local network (mobile data, VPN): just check, as before.
                Log.i(TAG, "Network change ($why): checking the connection")
            }
            if (_state.value is State.Connected) livenessCheck.trySend(Unit) else wakeUp()
        }
    }

    private const val READINESS_POLL_MS = 200L

    /** True if a network came up recently, so the locator should try its quick pass twice. */
    private fun networkJustChanged(): Boolean =
        NetworkReadiness.shouldRetryQuickPass(SystemClock.elapsedRealtime(), maxOf(lastNetworkUpAt, lastNetworkEventAt))

    /** What the locator needs to know about network changes. */
    private val networkEvents = object : MacLocator.NetworkEvents {
        override fun justChanged() = networkJustChanged()
        override fun lastReadyAt() = lastNetworkUpAt
    }

    /** True while an authenticated connection is up. */
    val isConnected: Boolean get() = _state.value is State.Connected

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
        /** Set after a working connection ends, so the UI says "Reconnecting". */
        var lostReason: String? = null
        while (true) {
            if (!hasLocalNetworkPermission(context)) {
                _state.value = State.Waiting("Allow the Nearby devices permission for Tellora so it can reach your computer.")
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
            _state.value = lostReason?.let { State.Reconnecting(it) } ?: State.Searching
            val expectedId = offer?.macId ?: paired?.macId
            // Hear the computer announce itself; cut a backoff pause short when it does.
            MacBrowser.start(context) { if (!isConnected) wakeUp() }
            val host = if (offer != null) {
                if (MacLocator.isReachable(offer.host, expectedId)) offer.host
                else MacLocator.find(null, expectedId, useMemory = false, events = networkEvents)
            } else {
                MacLocator.find(paired?.lastHost, expectedId, events = networkEvents)
            }

            val reason = if (host == null) {
                NOT_FOUND_MESSAGE
            } else {
                try {
                    if (session(context, host, offer)) {
                        failures = 0
                        lostReason = "Connection to the computer closed."
                    }
                    "Connection to the computer closed."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: WrongComputer) {
                    // Not a failure: skip that address and look again now.
                    MacLocator.markWrongComputer(e.host, e.seenId)
                    continue
                } catch (e: Unresponsive) {
                    // Something there took the connection but never answered
                    // (often another computer, asleep): skip it, look again now.
                    if (MacLocator.isUsb(e.host)) MacLocator.usbFailed() else MacLocator.markSilent(e.host)
                    continue
                } catch (e: ConnectionLost) {
                    // It was working: look again straight away.
                    Log.w(TAG, "Connection lost: ${e.message}")
                    failures = 0
                    lostReason = e.message
                    e.message ?: "Connection lost."
                } catch (e: PairingRejected) {
                    Log.w(TAG, "Pairing rejected: ${e.code} ${e.message}")
                    if (offer != null) {
                        // A bad QR code doesn't affect an existing pairing.
                        PairingStore.clearPending()
                        val why = "That QR code expired or was already used. Show a new one on the computer."
                        if (PairingStore.paired.value == null) _state.value = State.NotPaired(why)
                        else _state.value = State.Waiting(why)
                    } else {
                        PairingStore.forget()
                        _state.value = State.NotPaired(
                            if (e.code == KEY_UNREADABLE) "This phone can't read its pairing key. Pair again."
                            else "The computer no longer has this phone paired. Pair again."
                        )
                    }
                    pause(1_000)
                    continue
                } catch (e: Exception) {
                    Log.w(TAG, "Session with $host failed: $e")
                    // The cable answered but didn't lead to the Mac: use Wi-Fi for now.
                    if (MacLocator.isUsb(host)) MacLocator.usbFailed()
                    e.message ?: e.javaClass.simpleName
                }
            }

            failures++
            val delayMs = min(MAX_RETRY_DELAY_MS, 1000L shl min(failures - 1, 4))
            Log.i(TAG, "$reason Retrying in ${delayMs / 1000}s")
            // Right after losing a working connection, keep saying "Reconnecting"
            // through the first quick retry; after that, "Not connected".
            val recent = lostReason
            _state.value = if (recent != null && failures <= 1) State.Reconnecting(recent) else State.Waiting(reason)
            if (failures > 1) lostReason = null
            pause(delayMs)
        }
    }

    /** Shown while the computer can't be found, on Wi-Fi or the hotspot alike. */
    private const val NOT_FOUND_MESSAGE =
        "Computer not found. Open Tellora on your computer and connect it to the same Wi-Fi or to this phone's hotspot."

    /** Waits up to [ms], or until [wakeUp] is called. */
    private suspend fun pause(ms: Long) {
        withTimeoutOrNull(ms) { wake.receive() }
    }

    // MARK: Session

    /** One connection. Returns true if authentication completed. */
    private suspend fun session(context: Context, host: String, offer: PairingOffer?): Boolean {
        val pairingMode = offer != null
        val key: ByteArray = offer?.secret ?: PairingStore.key()
            ?: throw PairingRejected(KEY_UNREADABLE, "This phone can't read its pairing key.")
        val expectedMacId = offer?.macId ?: PairingStore.paired.value?.macId
        val phoneId = PairingStore.phoneId
        val phoneNonce = SecureChannel.randomBytes(32)

        var channel: SecureChannel? = null
        var connected = false

        peerCapabilities = emptySet()
        _state.value = State.Connecting(host, pairingMode)
        Log.i(TAG, "Connecting to ws://$host:${NetworkConfig.PORT}${NetworkConfig.SERVER_PATH} (${if (pairingMode) "pairing" else "reconnect"})")

        var lost: String? = null
        /** The computer's hello arrived (the connection opened and it answered). */
        var helloSeen = false
        var silent = false
        try {
        coroutineScope {
        val socket = launch {
        http.webSocket(host = host, port = offer?.port ?: NetworkConfig.PORT, path = NetworkConfig.SERVER_PATH) {
            // Identity first: the server (Mac and Windows alike) sends its
            // hello as soon as the connection opens. The phone sends its own
            // only after checking that hello names the paired computer.
            val handshakeTimer = launch {
                delay(HANDSHAKE_TIMEOUT_MS)
                if (!connected) {
                    Log.w(TAG, "Mac didn't authenticate in time")
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Handshake timeout"))
                }
            }

            var macNonce: ByteArray? = null
            var macName = "Computer"
            var macModel = ""

            for (frame in incoming) {
                lastFrameAt = SystemClock.elapsedRealtime()
                if (frame is Frame.Binary) {
                    // File data; only valid after authentication.
                    val ch = channel ?: throw SecureChannel.ChannelException("Binary frame before authentication")
                    val (header, payload) = BinaryFrame.open(frame.data, ch)
                    val headerJson = JSONObject(String(header, Charsets.UTF_8))
                    if (headerJson.optString("type") == ClipboardImageRules.FRAME_TYPE) {
                        val error = ClipboardSync.applyImageFromMac(context, headerJson, payload)
                        sendSealed(ch, Protocol.Type.CLIPBOARD_ACK, JSONObject()
                            .put("kind", "image").put("ok", error == null)
                            .put("message", error ?: JSONObject.NULL))
                    } else {
                        FileTransfers.handleBinary(headerJson, payload)
                    }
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
                        if (macNonce != null) throw IllegalStateException("The computer said hello twice.")
                        helloSeen = true
                        val macId = message.payload.optString("deviceId")
                        if (expectedMacId != null && macId != expectedMacId) {
                            Log.w(TAG, "Rejected $host: a different computer answered (id ${macId.take(8)}…); " +
                                "closed without sending this phone's hello")
                            runCatching { close(CloseReason(CloseReason.Codes.NORMAL, "Wrong computer")) }
                            throw WrongComputer(host, macId)
                        }
                        val nonceBytes = Base64.decode(message.payload.optString("nonce"), Base64.DEFAULT)
                        macNonce = nonceBytes
                        macName = message.payload.optString("deviceName", "Computer")
                        macModel = message.payload.optString("model", "")
                        peerCapabilities = ClipboardImageRules.capabilities(message.payload)
                        send(Protocol.encode(Protocol.Type.HELLO, Protocol.helloPayload(
                            deviceId = phoneId,
                            deviceName = deviceName(context),
                            model = "${Build.MANUFACTURER} ${Build.MODEL}",
                            appVersion = appVersion(context),
                            nonce = Base64.encodeToString(phoneNonce, Base64.NO_WRAP),
                            capabilities = listOf(ClipboardImageRules.CAPABILITY, AppUpdate.CAPABILITY) +
                                ScreenMirror.capabilities(),
                        )))
                        val proof = SecureChannel.proof(key, "nb-auth-phone", nonceBytes, phoneNonce, phoneId)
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
                            throw SecureChannel.ChannelException("The computer couldn't prove it holds the pairing key.")
                        }
                        channel = SecureChannel(key, nonce, phoneNonce)
                        connected = true
                        handshakeTimer.cancel()
                        if (offer != null) {
                            PairingStore.completePairing(offer, macName)
                            Log.i(TAG, "Paired with $macName")
                        }
                        if (MacLocator.isUsb(host)) {
                            // Keep the Wi-Fi address: it's what to try once the cable is out.
                            PairingStore.updateMac(macName, PairingStore.paired.value?.lastHost ?: host, null)
                            Log.i(TAG, "Connected over the USB cable")
                        } else {
                            val networkKey = MacLocator.networkKeyFor(host)
                            PairingStore.updateMac(macName, host, networkKey)
                            if (networkKey != null) Log.i(TAG, "Remembered $host for $networkKey")
                        }

                        // Start in sync: drop anything queued for an earlier
                        // connection, send the current notifications, then
                        // forward live updates.
                        while (outbox.tryReceive().isSuccess) { /* drain */ }
                        val authed = channel!!
                        sendSealed(authed, Protocol.Type.NOTIFICATION_LIST, NotifyListener.snapshot(context))
                        sendSealed(authed, Protocol.Type.CALL_ACCESS, CallMonitor.accessJson())
                        CallMonitor.current?.let { sendSealed(authed, Protocol.Type.CALL_STATE, it.toJson()) }
                        sendSealed(authed, DeviceStatus.TYPE, DeviceStatus.snapshot())
                        sendSealed(authed, ScreenMirror.HELPER_STATE, HelperLink.stateJson())
                        launch {
                            for ((type, payload) in outbox) sendSealed(authed, type, payload)
                        }

                        lastFrameAt = SystemClock.elapsedRealtime()
                        probeSentAt = 0L
                        while (livenessCheck.tryReceive().isSuccess) { /* stale */ }
                        activeSession = this
                        activeChannel = authed
                        _state.value = State.Connected(host, macName, macModel)
                        MacBrowser.stop()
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
        }

        // Counts from the start, not from when the WebSocket opens: something
        // can accept the connection and never finish opening it, and nothing
        // else would end that wait.
        val helloDeadline = launch {
            delay(HANDSHAKE_TIMEOUT_MS)
            if (!helloSeen) {
                Log.w(TAG, "$host took the connection but didn't say hello in ${HANDSHAKE_TIMEOUT_MS / 1000}s")
                silent = true
                socket.cancel()
            }
        }
        // Ends the connection when the Mac has gone quiet (see Liveness).
        val watchdog = launch {
            while (true) {
                val asked = withTimeoutOrNull(2_000) { livenessCheck.receive() } != null
                val session = activeSession
                val ch = activeChannel
                if (!connected || session == null || ch == null) continue
                val now = SystemClock.elapsedRealtime()
                if ((asked || now - lastFrameAt > IDLE_PROBE_AFTER_MS) && probeSentAt == 0L) {
                    probeSentAt = now
                    // Don't let a stuck send hold up the watchdog.
                    launch { withTimeoutOrNull(PROBE_TIMEOUT_MS) { runCatching { session.sendSealed(ch, Protocol.Type.PING) } } }
                }
                val probe = probeSentAt
                if (probe != 0L && lastFrameAt >= probe) probeSentAt = 0L
                lost = when {
                    session.outgoing.isClosedForSend -> "The connection to the computer dropped."
                    now - lastFrameAt > SILENCE_TIMEOUT_MS -> "The computer stopped answering."
                    probe != 0L && lastFrameAt < probe && now - probe > PROBE_TIMEOUT_MS ->
                        "The computer stopped answering."
                    else -> null
                }
                if (lost != null) {
                    socket.cancel()
                    break
                }
            }
        }
        // USB mode: when the cable is plugged in while connected over Wi-Fi,
        // move to the cable, but only between transfers and screen sharing.
        val usbSwitch = if (MacLocator.isUsb(host)) null else launch(Dispatchers.IO) {
            while (true) {
                delay(3_000)
                if (!connected) continue
                val busy = ScreenMirror.active.value || FileTransfers.transfers.value.any {
                    it.status is FileTransfers.Status.Preparing ||
                        it.status is FileTransfers.Status.Transferring ||
                        it.status is FileTransfers.Status.Verifying
                }
                if (!busy && MacLocator.usbAvailable() && cableLeadsTo(expectedMacId)) {
                    Log.i(TAG, "USB cable available: moving the connection to it")
                    lost = "Switching to the USB cable."
                    socket.cancel()
                    break
                }
            }
        }
        socket.join()
        helloDeadline.cancel()
        watchdog.cancel()
        usbSwitch?.cancel()
        }
        } finally {
            if (activeSession != null) {
                activeSession = null
                activeChannel = null
                FileTransfers.onDisconnected()
            }
            probeSentAt = 0L
        }
        if (silent) throw Unresponsive(host)
        lost?.let { throw ConnectionLost(it) }
        return connected
    }

    /**
     * True if the cable leads to the computer [expectedId]: opens a connection
     * over it, reads the computer's `hello` and closes, sending nothing. Checked
     * before leaving a working Wi-Fi connection, so a cable that leads nowhere
     * useful (Tellora closed, another computer, a port that never answers)
     * doesn't break it. On failure the cable is left alone for a while.
     */
    private suspend fun cableLeadsTo(expectedId: String?): Boolean {
        val id = withTimeoutOrNull(3_000) {
            runCatching {
                var seen: String? = null
                http.webSocket(host = MacLocator.USB_HOST, port = NetworkConfig.PORT, path = NetworkConfig.SERVER_PATH) {
                    val first = incoming.receive() as? Frame.Text
                    val message = first?.let { Protocol.decode(it.readText()) }
                    if (message?.type == Protocol.Type.HELLO) seen = message.payload.optString("deviceId")
                    close(CloseReason(CloseReason.Codes.NORMAL, "Checking the cable"))
                }
                seen
            }.getOrNull()
        }
        val ok = id != null && (expectedId == null || id == expectedId)
        if (!ok) {
            Log.i(TAG, "The USB cable doesn't lead to the computer; staying on Wi-Fi")
            MacLocator.usbFailed()
        }
        return ok
    }

    private suspend fun DefaultClientWebSocketSession.handleAuthenticated(
        context: Context,
        message: Protocol.Envelope,
        channel: SecureChannel,
    ) {
        when (message.type) {
            // Answered without holding up this loop: the send may wait behind a video frame,
            // and input for the helper must not wait behind the answer.
            Protocol.Type.PING -> launch { sendSealed(channel, Protocol.Type.PONG, re = message.id) }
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

            Protocol.Type.CLIPBOARD_ACK -> {
                if (message.payload.optString("kind") == "image") {
                    if (message.payload.optBoolean("ok")) Log.i(TAG, "Mac set its clipboard to the image")
                    else Log.w(TAG, "Mac refused the clipboard image: ${message.payload.optString("message")}")
                }
            }

            in FileTransfers.MESSAGE_TYPES -> FileTransfers.handleJson(message.type, message.payload)

            FindPhone.RING -> FindPhone.handle(message.payload)

            // Latency measurement: answer at once with this phone's clock, so the Mac can line up the times.
            ScreenMirror.CLOCK -> {
                val reply = JSONObject().put("n", message.payload.optLong("n")).put("t", VideoEncoder.nowUs())
                launch { sendSealed(channel, ScreenMirror.CLOCK, reply) }
            }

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
