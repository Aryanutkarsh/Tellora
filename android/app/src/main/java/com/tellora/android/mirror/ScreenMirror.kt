package com.tellora.android.mirror

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import com.tellora.android.clipboard.ClipboardSync
import com.tellora.android.networking.BridgeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Screen mirroring to the Mac (view only).
 *
 * The Mac sends `mirror_start`. If the remote-control helper is running
 * ([HelperLink], started from the Mac over USB) it captures the screen with no
 * dialog and injects the Mac's input; otherwise the phone asks for
 * screen-capture consent (Android requires this every time) and records the
 * screen into a hardware H.264 encoder. Either way each encoded frame goes
 * to the Mac as an encrypted binary frame (`mirror_frame`). Key frames carry SPS/PPS in front, so the Mac can start
 * decoding at any key frame. When the network falls behind, frames are dropped
 * until the next key frame rather than building up delay.
 */
object ScreenMirror {

    private const val TAG = "Tellora"
    const val START = "mirror_start"
    const val STOP = "mirror_stop"
    const val KEYFRAME = "mirror_keyframe"
    const val STATE = "mirror_state"
    const val INPUT = RemoteInput.TYPE
    const val RESIZE = "mirror_resize"
    const val HELPER = "mirror_helper"
    const val HELPER_STOP = "mirror_helper_stop"
    const val HELPER_STATE = "mirror_helper_state"
    /** Latency measurement: a clock probe, answered at once (BridgeClient). */
    const val CLOCK = "mirror_clock"
    const val ACK = "mirror_ack"
    val MESSAGE_TYPES = setOf(START, STOP, KEYFRAME, ACK, INPUT, RESIZE, HELPER, HELPER_STOP)

    /** Advertised in `hello.capabilities`: this app can take remote control through the helper. */
    const val CAPABILITY_REMOTE = "remote_control"
    /** Advertised when the helper is running and can create a desktop display. */
    const val CAPABILITY_DESKTOP = "desktop_mode"

    private enum class Source(val wire: String) { PROJECTION("projection"), HELPER("helper") }
    @Volatile private var source: Source? = null
    private var mode = "phone"

    private const val ASK_CHANNEL = "mirror"
    private const val ASK_NOTIFICATION_ID = 43

    private lateinit var app: Context
    private lateinit var scope: CoroutineScope

    private val _active = MutableStateFlow(false)
    /** True while the screen is being sent; the service shows it in its notification. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private var maxSize = 1600
    private var bitrate = 8_000_000
    private var fps = 60

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var encoder: VideoEncoder? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var sender: Job? = null
    private var frames = Channel<Frame>(3)
    @Volatile private var waitingForKeyFrame = true

    private class Frame(val header: ByteArray, val data: ByteArray, val key: Boolean, val receivedUs: Long)

    // Flow control with a Mac that acknowledges frames (`mirror_start.ack`, Mac 2.1.2+):
    // each frame gets a number (`sn`), the Mac answers `mirror_ack {sn}` as frames
    // arrive. When the oldest unacknowledged frame is older than [MAX_IN_FLIGHT_MS],
    // the network is behind (Wi-Fi stalls of 100–300 ms are normal and clear by
    // themselves; 99.9 % of frames arrived within 370 ms in testing): frames are
    // dropped, not queued in the socket, and sending restarts at a fresh key
    // frame once the Mac has caught up.
    @Volatile private var acks = false
    private val inFlight = ArrayDeque<Pair<Long, Long>>()   // sn, sent at (ms); guarded by itself
    private var nextSn = 0L
    @Volatile private var lastKeyRequestAt = 0L
    private const val MAX_IN_FLIGHT_MS = 400L

    /** `mirror_start.timing`: add the phone's stage times to frame headers (latency measurement). */
    @Volatile private var timing = false

    fun init(context: Context, scope: CoroutineScope) {
        app = context.applicationContext
        this.scope = scope
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(ASK_CHANNEL, "Screen mirroring", NotificationManager.IMPORTANCE_HIGH)
        )
        HelperLink.onVideo = { header, payload ->
            if (source == Source.HELPER) emitFrame(header, payload, isKeyFrame(header))
        }
        HelperLink.onStream = ::helperStream
        HelperLink.onStateChange = { BridgeClient.sendIfConnected(HELPER_STATE, HelperLink.stateJson()) }
        HelperLink.init(app)
    }

    /** Capabilities for this phone's `hello`. */
    fun capabilities(): List<String> = buildList {
        add(CAPABILITY_REMOTE)
        if ((HelperLink.state.value as? HelperLink.State.Ready)?.desktop == true) add(CAPABILITY_DESKTOP)
    }

    fun handle(type: String, payload: JSONObject) {
        when (type) {
            START -> {
                maxSize = payload.optInt("maxSize", 1600).coerceIn(480, 3840)
                bitrate = payload.optInt("bitrate", 8_000_000).coerceIn(1_000_000, 20_000_000)
                fps = payload.optInt("fps", 60).coerceIn(15, 60)
                timing = payload.optBoolean("timing")
                acks = payload.optBoolean("ack")
                val wantedMode = if (payload.optString("mode") == "desktop") "desktop" else "phone"
                if (HelperLink.ensureConnected()) {
                    // No consent dialog: the helper captures and takes input.
                    if (source == Source.PROJECTION) stop(reportToMac = false)
                    startHelper(wantedMode, payload)
                    return
                }
                if (wantedMode == "desktop") {
                    report("error", message = "Desktop mode needs remote control. Start remote control first.")
                    return
                }
                mode = "phone"
                if (_active.value) {
                    requestKeyFrame()
                    report("active")
                } else {
                    askForConsent()
                }
            }
            STOP -> stop(reportToMac = false)
            KEYFRAME -> requestKeyFrame()
            ACK -> acknowledged(payload.optLong("sn", -1))
            INPUT -> input(payload)
            RESIZE -> if (source == Source.HELPER) HelperLink.send(JSONObject().put("cmd", "resize")
                .put("width", payload.optInt("width")).put("height", payload.optInt("height"))
                .put("dpi", payload.optInt("dpi", 200)))
            HELPER -> {
                val error = HelperLink.configure(payload.optInt("port"), payload.optString("token"))
                if (error != null) BridgeClient.sendIfConnected(HELPER_STATE, JSONObject().put("state", "gone").put("message", error))
            }
            HELPER_STOP -> {
                if (source == Source.HELPER) stop(reportToMac = true)
                HelperLink.shutdown()
            }
        }
    }

    // MARK: Helper (remote control)

    private val TUNING_FIELDS = listOf("keyFrameInterval", "intraRefresh", "bitrateMode")

    private fun startHelper(wantedMode: String, payload: JSONObject) {
        mode = wantedMode
        source = Source.HELPER
        startSender()
        val command = JSONObject().put("cmd", "start").put("mode", wantedMode)
            .put("maxSize", maxSize).put("bitrate", bitrate).put("fps", fps)
            .put("width", payload.optInt("width", 1920)).put("height", payload.optInt("height", 1080))
            .put("dpi", payload.optInt("dpi", 200)).put("timing", timing)
        // Optional encoder settings, passed through as given.
        for (name in TUNING_FIELDS) if (payload.has(name)) command.put(name, payload.get(name))
        val sent = HelperLink.send(command)
        if (!sent) stopHelper(reportToMac = true, message = "Remote control stopped. Plug in the phone and start it again.")
    }

    /** Stream events from the helper. */
    private fun helperStream(event: JSONObject) {
        if (source != Source.HELPER) return
        when (event.optString("state")) {
            "active" -> {
                _active.value = true
                report("active", event.optInt("width") to event.optInt("height"))
            }
            "stopped" -> stopHelper(reportToMac = true)
            "error" -> stopHelper(reportToMac = true, message = event.optString("message", "The phone couldn't capture its screen."))
            "gone" -> stopHelper(reportToMac = true, message = "Remote control stopped. Plug in the phone and start it again.")
        }
    }

    private fun stopHelper(reportToMac: Boolean, message: String? = null) {
        if (source != Source.HELPER) return
        HelperLink.send(JSONObject().put("cmd", "stop"))
        source = null
        sender?.cancel()
        sender = null
        _active.value = false
        Log.i(TAG, "Stopped remote control mirroring")
        if (reportToMac) report(if (message == null) "stopped" else "error", message = message, source = Source.HELPER)
    }

    /** `mirror_input`: forwarded to the helper; text it can't type goes through the clipboard and a paste. */
    private fun input(payload: JSONObject) {
        if (!HelperLink.isReady) return
        val input = RemoteInput.parse(payload) ?: return
        if (input is RemoteInput.Text && !RemoteInput.canType(input.text)) {
            ClipboardSync.applyFromMac(app, input.text)
            scope.launch {
                delay(150)   // the clipboard is set on the main thread
                HelperLink.send(JSONObject().put("cmd", "input").put("input", JSONObject()
                    .put("kind", "key").put("code", RemoteInput.KEYCODE_PASTE).put("action", "press")))
            }
            return
        }
        val command = JSONObject().put("cmd", "input").put("input", payload)
        if (payload.has("id")) command.put("ar", VideoEncoder.nowUs())
        HelperLink.send(command)
    }

    private fun isKeyFrame(header: ByteArray): Boolean =
        String(header, Charsets.UTF_8).contains("\"key\":true")

    // MARK: Consent

    /** Opens Android's "Start recording or casting?" dialog, with a notification as a fallback. */
    private fun askForConsent() {
        report("asking")
        val intent = Intent(app, MirrorConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // If Android blocks opening it from the background, the notification still works.
        val tap = PendingIntent.getActivity(app, 4, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = android.app.Notification.Builder(app, ASK_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setContentTitle("Mirror this screen to your computer?")
            .setContentText("Tap to allow screen mirroring.")
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .build()
        app.getSystemService(NotificationManager::class.java).notify(ASK_NOTIFICATION_ID, notification)
        runCatching { app.startActivity(intent) }
    }

    fun consentShown() {
        app.getSystemService(NotificationManager::class.java).cancel(ASK_NOTIFICATION_ID)
    }

    fun consentDenied() {
        Log.i(TAG, "Screen mirroring not allowed")
        report("denied", message = "Screen mirroring wasn't allowed on the phone.")
    }

    // MARK: Capture

    /**
     * Starts capturing with the consent result. Called by BridgeService once it is
     * running as a media-projection foreground service (Android requires that first).
     */
    fun begin(resultCode: Int, data: Intent) {
        if (projection != null) return
        val manager = app.getSystemService(MediaProjectionManager::class.java)
        val projection = try {
            manager.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start screen capture: $e")
            null
        }
        if (projection == null) {
            report("error", message = "The phone couldn't start screen capture.")
            _active.value = false
            return
        }
        this.projection = projection
        source = Source.PROJECTION

        val thread = HandlerThread("Tellora-mirror").also { it.start() }
        val handler = Handler(thread.looper)
        this.thread = thread
        this.handler = handler

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                handler.post { stop(reportToMac = true) }
            }

            override fun onCapturedContentResize(width: Int, height: Int) {
                // Rotation, or a single shared app changing size.
                handler.post { if (this@ScreenMirror.projection === projection) resize(width, height) }
            }
        }, handler)

        startSender()
        handler.post {
            val (width, height) = screenSize()
            val size = scaled(width, height)
            val encoder = try {
                newEncoder(size.first, size.second)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't start the video encoder: $e")
                stop(reportToMac = true, message = "The phone's video encoder couldn't start.")
                return@post
            }
            this.encoder = encoder
            display = projection.createVirtualDisplay(
                "Tellora", size.first, size.second, densityDpi(),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, encoder.surface, null, handler
            )
            if (Build.VERSION.SDK_INT < 34) watchRotation(handler)
            _active.value = true
            Log.i(TAG, "Mirroring the screen at ${size.first}x${size.second}")
            report("active", size)
        }
    }

    /** Stops capturing (from the Mac, Android's own Stop, the notification, or a disconnect). */
    fun stop(reportToMac: Boolean = true, message: String? = null) {
        if (source == Source.HELPER) {
            stopHelper(reportToMac, message)
            return
        }
        val handler = handler
        if (handler != null && Thread.currentThread() != handler.looper.thread) {
            handler.post { stop(reportToMac, message) }
            return
        }
        val projection = projection ?: return
        this.projection = null
        source = null
        displayListener?.let { app.getSystemService(DisplayManager::class.java).unregisterDisplayListener(it) }
        displayListener = null
        display?.release()
        display = null
        encoder?.release()
        encoder = null
        runCatching { projection.stop() }
        sender?.cancel()
        sender = null
        thread?.quitSafely()
        thread = null
        this.handler = null
        _active.value = false
        Log.i(TAG, "Stopped mirroring")
        if (reportToMac) report(if (message == null) "stopped" else "error", message = message)
    }

    private fun resize(width: Int, height: Int) {
        val display = display ?: return
        val size = scaled(width, height)
        val old = encoder ?: return
        if (old.width == size.first && old.height == size.second) return
        val encoder = try {
            newEncoder(size.first, size.second)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't restart the video encoder: $e")
            return
        }
        display.resize(size.first, size.second, densityDpi())
        display.surface = encoder.surface
        this.encoder = encoder
        old.release()
        Log.i(TAG, "Mirror size now ${size.first}x${size.second}")
        report("active", size)
    }

    /** Before Android 14 there's no resize callback: follow the display's rotation. */
    private fun watchRotation(handler: Handler) {
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY) return
                val (w, h) = screenSize()
                resize(w, h)
            }
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
        }
        app.getSystemService(DisplayManager::class.java).registerDisplayListener(listener, handler)
        displayListener = listener
    }

    fun requestKeyFrame() {
        if (source == Source.HELPER) HelperLink.send(JSONObject().put("cmd", "keyframe"))
        else encoder?.requestKeyFrame()
    }

    // MARK: Sending

    private fun startSender() {
        sender?.cancel()
        frames = Channel(3)
        waitingForKeyFrame = true
        synchronized(inFlight) { inFlight.clear() }
        val queue = frames
        sender = scope.launch {
            for (frame in queue) {
                if (acks && oldestInFlightMs() > MAX_IN_FLIGHT_MS) {
                    // Behind: drop this frame rather than add to the delay.
                    if (!waitingForKeyFrame) Log.i(TAG, "Mirroring: the network is behind, skipping frames")
                    waitingForKeyFrame = true
                    continue
                }
                if (waitingForKeyFrame && !frame.key) {
                    requestKeyFrameSoon()
                    continue
                }
                if (frame.key) waitingForKeyFrame = false
                try {
                    send(frame)
                } catch (e: BridgeClient.NotConnectedException) {
                    stop(reportToMac = false)
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't send a mirror frame: $e")
                }
            }
        }
    }

    private suspend fun send(frame: Frame) {
        if (!acks && !timing) {
            BridgeClient.sendBinary(frame.header, frame.data, frame.data.size)
            return
        }
        // Numbered (and, when measuring, stamped) once this frame's turn to be sealed has come.
        BridgeClient.sendBinary(frame.header, frame.data, frame.data.size) { header ->
            val extra = StringBuilder()
            if (acks) {
                val sn = nextSn++
                synchronized(inFlight) { inFlight.addLast(sn to nowMs()) }
                extra.append(",\"sn\":").append(sn)
            }
            if (timing) extra.append(",\"ta\":").append(frame.receivedUs).append(",\"tw\":").append(VideoEncoder.nowUs())
            VideoEncoder.appendToHeader(header, extra.toString())
        }
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000

    private fun oldestInFlightMs(): Long = synchronized(inFlight) {
        inFlight.firstOrNull()?.let { nowMs() - it.second } ?: 0
    }

    /** `mirror_ack`: the Mac has every frame up to [sn]. */
    private fun acknowledged(sn: Long) {
        synchronized(inFlight) { while (inFlight.isNotEmpty() && inFlight.first().first <= sn) inFlight.removeFirst() }
        if (waitingForKeyFrame && _active.value) requestKeyFrameSoon()
    }

    /** Asks for a key frame now, unless one was asked for in the last half second. */
    private fun requestKeyFrameSoon() {
        if (acks && oldestInFlightMs() > MAX_IN_FLIGHT_MS) return
        val now = nowMs()
        if (now - lastKeyRequestAt < 500) return
        lastKeyRequestAt = now
        requestKeyFrame()
    }

    /** From the encoder thread. */
    private fun emit(data: ByteArray, key: Boolean, ptsUs: Long, width: Int, height: Int) {
        emitFrame(VideoEncoder.frameHeader(key, ptsUs, width, height), data, key)
    }

    /** From the encoder thread or the helper link. Drops frames while the network is behind. */
    private fun emitFrame(header: ByteArray, data: ByteArray, key: Boolean) {
        if (waitingForKeyFrame && !key) {
            requestKeyFrameSoon()
            return
        }
        if (!frames.trySend(Frame(header, data, key, VideoEncoder.nowUs())).isSuccess && !waitingForKeyFrame) {
            // Behind: skip ahead to a fresh key frame instead of queueing delay.
            waitingForKeyFrame = true
            requestKeyFrameSoon()
        }
    }

    private fun report(state: String, size: Pair<Int, Int>? = null, message: String? = null, source: Source? = this.source) {
        val payload = JSONObject().put("state", state)
            .put("source", (source ?: Source.PROJECTION).wire)
            .put("mode", if (source == Source.HELPER) mode else "phone")
        size?.let { payload.put("width", it.first).put("height", it.second) }
        message?.let { payload.put("message", it) }
        BridgeClient.sendIfConnected(STATE, payload)
    }

    // MARK: Sizes

    @Suppress("DEPRECATION")
    private fun screenSize(): Pair<Int, Int> {
        val metrics = DisplayMetrics()
        app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }

    private fun densityDpi(): Int = app.resources.displayMetrics.densityDpi

    private fun scaled(width: Int, height: Int): Pair<Int, Int> = VideoEncoder.scaled(width, height, maxSize)

    private fun newEncoder(width: Int, height: Int) =
        VideoEncoder(width, height, bitrate, fps) { data, key, pts -> emit(data, key, pts, width, height) }
}
