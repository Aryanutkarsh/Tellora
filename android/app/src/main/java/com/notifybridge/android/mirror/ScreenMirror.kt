package com.notifybridge.android.mirror

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import com.notifybridge.android.networking.BridgeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Screen mirroring to the Mac (view only).
 *
 * The Mac sends `mirror_start`; the phone asks for screen-capture consent
 * (Android requires this every time), records the screen into a hardware H.264
 * encoder, and sends each encoded frame as an encrypted binary frame
 * (`mirror_frame`). Key frames carry SPS/PPS in front, so the Mac can start
 * decoding at any key frame. When the network falls behind, frames are dropped
 * until the next key frame rather than building up delay.
 */
object ScreenMirror {

    private const val TAG = "NotifyBridge"
    const val START = "mirror_start"
    const val STOP = "mirror_stop"
    const val KEYFRAME = "mirror_keyframe"
    const val STATE = "mirror_state"
    val MESSAGE_TYPES = setOf(START, STOP, KEYFRAME)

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
    private var encoder: Encoder? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var sender: Job? = null
    private var frames = Channel<Frame>(3)
    @Volatile private var waitingForKeyFrame = true

    private class Frame(val header: ByteArray, val data: ByteArray)

    fun init(context: Context, scope: CoroutineScope) {
        app = context.applicationContext
        this.scope = scope
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(ASK_CHANNEL, "Screen mirroring", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    fun handle(type: String, payload: JSONObject) {
        when (type) {
            START -> {
                maxSize = payload.optInt("maxSize", 1600).coerceIn(480, 2400)
                bitrate = payload.optInt("bitrate", 8_000_000).coerceIn(1_000_000, 20_000_000)
                fps = payload.optInt("fps", 60).coerceIn(15, 60)
                if (_active.value) {
                    requestKeyFrame()
                    report("active")
                } else {
                    askForConsent()
                }
            }
            STOP -> stop(reportToMac = false)
            KEYFRAME -> requestKeyFrame()
        }
    }

    // MARK: Consent

    /** Opens Android's "Start recording or casting?" dialog, with a notification as a fallback. */
    private fun askForConsent() {
        report("asking")
        val intent = Intent(app, MirrorConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // If Android blocks opening it from the background, the notification still works.
        val tap = PendingIntent.getActivity(app, 4, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = android.app.Notification.Builder(app, ASK_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setContentTitle("Mirror this screen to your Mac?")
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

        val thread = HandlerThread("NotifyBridge-mirror").also { it.start() }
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
                Encoder(size.first, size.second)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't start the video encoder: $e")
                stop(reportToMac = true, message = "The phone's video encoder couldn't start.")
                return@post
            }
            this.encoder = encoder
            display = projection.createVirtualDisplay(
                "NotifyBridge", size.first, size.second, densityDpi(),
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
        val handler = handler
        if (handler != null && Thread.currentThread() != handler.looper.thread) {
            handler.post { stop(reportToMac, message) }
            return
        }
        val projection = projection ?: return
        this.projection = null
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
            Encoder(size.first, size.second)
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
        encoder?.requestKeyFrame()
    }

    // MARK: Sending

    private fun startSender() {
        frames = Channel(3)
        waitingForKeyFrame = true
        val queue = frames
        sender = scope.launch {
            for (frame in queue) {
                try {
                    BridgeClient.sendBinary(frame.header, frame.data, frame.data.size)
                } catch (e: BridgeClient.NotConnectedException) {
                    stop(reportToMac = false)
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't send a mirror frame: $e")
                }
            }
        }
    }

    /** From the encoder thread. Drops frames while the network is behind. */
    private fun emit(data: ByteArray, key: Boolean, ptsUs: Long, width: Int, height: Int) {
        if (waitingForKeyFrame && !key) return
        val header = JSONObject()
            .put("type", "mirror_frame")
            .put("key", key)
            .put("pts", ptsUs)
            .put("w", width)
            .put("h", height)
            .toString().toByteArray(Charsets.UTF_8)
        if (frames.trySend(Frame(header, data)).isSuccess) {
            if (key) waitingForKeyFrame = false
        } else if (!waitingForKeyFrame) {
            // Behind: skip ahead to a fresh key frame instead of queueing delay.
            waitingForKeyFrame = true
            requestKeyFrame()
        }
    }

    private fun report(state: String, size: Pair<Int, Int>? = null, message: String? = null) {
        val payload = JSONObject().put("state", state)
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

    /** Fits the long side into [maxSize]; encoders want sizes in multiples of 16. */
    private fun scaled(width: Int, height: Int): Pair<Int, Int> {
        val scale = minOf(1.0, maxSize.toDouble() / max(width, height))
        fun align(v: Int) = max(16, (v * scale / 16).roundToInt() * 16)
        return align(width) to align(height)
    }

    // MARK: Encoder

    /** A hardware H.264 encoder fed by the virtual display's surface. */
    private class Encoder(val width: Int, val height: Int) {
        private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val surface: Surface
        @Volatile private var running = true
        private var config: ByteArray? = null
        private val drain: Thread

        init {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 5)
                // Keep sending the last frame while the screen is still, so the Mac stays current.
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 250_000)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface = codec.createInputSurface()
                codec.start()
            } catch (e: Exception) {
                codec.release()
                throw e
            }
            drain = Thread({ drainLoop() }, "NotifyBridge-encoder").also { it.start() }
        }

        private fun drainLoop() {
            val info = MediaCodec.BufferInfo()
            while (running) {
                val index = try {
                    codec.dequeueOutputBuffer(info, 100_000)
                } catch (e: IllegalStateException) {
                    break
                }
                if (index < 0) continue
                try {
                    val buffer = codec.getOutputBuffer(index)
                    if (buffer != null && info.size > 0) {
                        val bytes = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.get(bytes, 0, info.size)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            config = bytes   // SPS + PPS: sent in front of every key frame
                        } else {
                            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            val data = if (key) (config ?: ByteArray(0)) + bytes else bytes
                            emit(data, key, info.presentationTimeUs, width, height)
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                } catch (e: IllegalStateException) {
                    break
                }
            }
        }

        fun requestKeyFrame() {
            runCatching {
                codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
            }
        }

        fun release() {
            running = false
            drain.join(500)
            runCatching { codec.stop() }
            runCatching { codec.release() }
            surface.release()
        }
    }
}
