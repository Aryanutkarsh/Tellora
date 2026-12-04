package com.tellora.android.helper

import android.hardware.display.VirtualDisplay
import android.util.Log
import com.tellora.android.mirror.VideoEncoder
import org.json.JSONObject

/**
 * Captures a display into H.264 in the helper process: the phone's own
 * screen (display 0, mirrored without MediaProjection), or a new desktop
 * display. Thread-safe: every method locks.
 */
internal class Streamer(
    private val onFrame: (header: ByteArray, data: ByteArray) -> Unit,
    private val onEvent: (JSONObject) -> Unit,
) {
    enum class Mode(val wire: String) { PHONE("phone"), DESKTOP("desktop") }

    class Config(
        val mode: Mode,
        val maxSize: Int,
        val bitrate: Int,
        val fps: Int,
        /** Desktop mode: the display size and density. */
        val width: Int,
        val height: Int,
        val dpi: Int,
        val tuning: VideoEncoder.Tuning = VideoEncoder.Tuning(),
        /** Add capture/encode times to each frame header (latency measurement). */
        val timing: Boolean = false,
    ) {
        fun resized(width: Int, height: Int, dpi: Int) =
            Config(mode, maxSize, bitrate, fps, width, height, dpi, tuning, timing)
    }

    private val lock = Object()
    private var config: Config? = null
    private var display: VirtualDisplay? = null
    private var encoder: VideoEncoder? = null
    /** The captured display's id and logical size while capturing. */
    @Volatile private var activeTarget: Injector.Target? = null

    /** Where input goes: the captured display, or the phone's screen when not capturing. */
    val target: Injector.Target
        get() = activeTarget ?: ShellEnvironment.displaySize(0)
            ?.let { Injector.Target(0, it.width, it.height) } ?: Injector.Target(0, 1080, 2340)
    private var watcher: Thread? = null

    val isActive: Boolean get() = synchronized(lock) { display != null }

    fun start(config: Config) = synchronized(lock) {
        stopLocked(report = false)
        this.config = config
        try {
            when (config.mode) {
                Mode.PHONE -> startPhone(config)
                Mode.DESKTOP -> startDesktop(config)
            }
        } catch (e: Throwable) {
            Log.w(ShellEnvironment.TAG, "Couldn't start capture", e)
            stopLocked(report = false)
            onEvent(JSONObject().put("event", "stream").put("state", "error")
                .put("mode", config.mode.wire).put("message", "The phone couldn't capture its screen: ${e.cause ?: e}"))
            return
        }
        if (config.mode == Mode.PHONE) watchRotation()
    }

    fun stop() = synchronized(lock) { stopLocked(report = true) }

    fun requestKeyFrame() = synchronized(lock) { encoder?.requestKeyFrame() }

    /** Desktop mode: resize the display (the Mac window was resized). */
    fun resize(width: Int, height: Int, dpi: Int) = synchronized(lock) {
        val config = config ?: return
        val display = display ?: return
        if (config.mode != Mode.DESKTOP) return
        val (w, h, scaledDpi) = desktopSize(width, height, dpi, config.maxSize)
        val current = activeTarget ?: return
        if (w == current.width && h == current.height) return
        val old = encoder
        val (vw, vh) = VideoEncoder.scaled(w, h, config.maxSize)
        val newEncoder = newEncoder(vw, vh, config)
        display.resize(w, h, scaledDpi)
        display.surface = newEncoder.surface
        encoder = newEncoder
        old?.release()
        this.config = config.resized(w, h, scaledDpi)
        activeTarget = Injector.Target(current.displayId, w, h)
        Log.i(ShellEnvironment.TAG, "Desktop display resized to ${w}x$h/$scaledDpi, video ${vw}x$vh")
        report(vw, vh)
    }

    // MARK: Phone screen

    private fun startPhone(config: Config) {
        val size = ShellEnvironment.displaySize(0) ?: throw IllegalStateException("No display 0")
        val (vw, vh) = VideoEncoder.scaled(size.width, size.height, config.maxSize)
        val encoder = newEncoder(vw, vh, config)
        this.encoder = encoder
        display = ShellEnvironment.mirrorDisplay("Tellora", vw, vh, 0, encoder.surface)
        activeTarget = Injector.Target(0, size.width, size.height)
        Log.i(ShellEnvironment.TAG, "Mirroring display 0 (${size.width}x${size.height}) at ${vw}x$vh")
        report(vw, vh)
    }

    /** Recreates the capture when the phone rotates or its resolution changes. */
    private fun watchRotation() {
        val thread = Thread({
            try {
                while (!Thread.currentThread().isInterrupted) {
                    Thread.sleep(400)
                    synchronized(lock) {
                        val config = config ?: return@Thread
                        if (config.mode != Mode.PHONE || display == null) return@Thread
                        val size = ShellEnvironment.displaySize(0) ?: return@synchronized
                        val current = activeTarget
                        if (current == null || size.width != current.width || size.height != current.height) {
                            Log.i(ShellEnvironment.TAG, "Display 0 is now ${size.width}x${size.height}")
                            releaseCapture()
                            try {
                                startPhone(config)
                            } catch (e: Throwable) {
                                Log.w(ShellEnvironment.TAG, "Couldn't restart capture", e)
                                stopLocked(report = true)
                                return@Thread
                            }
                        }
                    }
                }
            } catch (_: InterruptedException) {
            }
        }, "Tellora-rotation")
        watcher = thread
        thread.start()
    }

    // MARK: Desktop

    /**
     * The desktop display's size and density for a Mac window of [width]×[height].
     *
     * The display must be exactly as big as the video: a separate display is
     * not scaled into a smaller encoder surface, it's cropped (in full screen
     * the taskbar disappeared off the bottom). So when the window is bigger
     * than the quality allows, the display shrinks to fit (its density stays,
     * so things look a little larger on the Mac).
     */
    private fun desktopSize(width: Int, height: Int, dpi: Int, maxSize: Int): Triple<Int, Int, Int> {
        val w0 = width.coerceIn(640, 3840)
        val h0 = height.coerceIn(480, 2160)
        val scale = minOf(1.0, maxSize.toDouble() / maxOf(w0, h0))
        // Multiples of 16, like the encoder's, so the video isn't stretched.
        val w = ((w0 * scale).toInt() / 16) * 16
        val h = ((h0 * scale).toInt() / 16) * 16
        // Keep the density as asked: Samsung's DeX launcher drops its taskbar
        // at lower densities (it vanished at 179-188 dpi in full screen and
        // came back at 240). A shrunk display just shows things a bit larger.
        return Triple(w, h, dpi.coerceIn(120, 480))
    }

    private fun startDesktop(config: Config) {
        val (w, h, dpi) = desktopSize(config.width, config.height, config.dpi.coerceIn(120, 480), config.maxSize)
        val (vw, vh) = VideoEncoder.scaled(w, h, config.maxSize)
        val encoder = newEncoder(vw, vh, config)
        this.encoder = encoder
        val display = ShellEnvironment.newDisplay("Tellora Desktop", w, h, dpi, encoder.surface, ShellEnvironment.DESKTOP_FLAGS)
        this.display = display
        val id = display.display.displayId
        activeTarget = Injector.Target(id, w, h)
        Log.i(ShellEnvironment.TAG, "Desktop display $id: ${w}x$h/$dpi, video ${vw}x$vh")
        Desktop.prepare(id)
        report(vw, vh)
    }

    // MARK: Common

    private fun newEncoder(width: Int, height: Int, config: Config) =
        VideoEncoder(width, height, config.bitrate, config.fps, config.tuning, frameSink(width, height, config.timing))

    // Latency measurement: frame numbers, and the last input waiting for the frame that shows it.
    private var frameNumber = 0L
    private class PendingInput(val id: Long, val appReceivedUs: Long, val injectedUs: Long)
    @Volatile private var pendingInput: PendingInput? = null

    /** An input with a measurement id was injected; tag the next changed frame with it. */
    fun inputInjected(id: Long, appReceivedUs: Long, injectedUs: Long) {
        pendingInput = PendingInput(id, appReceivedUs, injectedUs)
    }

    private fun frameSink(width: Int, height: Int, timing: Boolean): (ByteArray, Boolean, Long) -> Unit = { data, key, pts ->
        val extra = if (timing) {
            val encodedUs = VideoEncoder.nowUs()
            val sb = StringBuilder(",\"n\":").append(frameNumber++)
                .append(",\"tc\":").append(pts).append(",\"te\":").append(encodedUs)
            val input = pendingInput
            // The first frame captured after the input that isn't a repeat of the last (those are tiny).
            if (input != null && pts >= input.injectedUs && data.size > CHANGED_FRAME_BYTES) {
                pendingInput = null
                sb.append(",\"in\":").append(input.id).append(",\"ar\":").append(input.appReceivedUs)
                    .append(",\"ij\":").append(input.injectedUs)
            } else if (input != null && encodedUs - input.injectedUs > 2_000_000) {
                pendingInput = null
            }
            sb.toString()
        } else {
            ""
        }
        onFrame(VideoEncoder.frameHeader(key, pts, width, height, extra), data)
    }

    private companion object {
        /** Repeated frames of a still screen encode to a few hundred bytes. */
        const val CHANGED_FRAME_BYTES = 1200
    }

    private fun report(videoWidth: Int, videoHeight: Int) {
        onEvent(JSONObject().put("event", "stream").put("state", "active")
            .put("mode", config?.mode?.wire ?: "phone")
            .put("width", videoWidth).put("height", videoHeight)
            .put("displayId", activeTarget?.displayId ?: 0))
    }

    private fun releaseCapture() {
        display?.release()
        display = null
        encoder?.release()
        encoder = null
    }

    private fun stopLocked(report: Boolean) {
        watcher?.interrupt()
        watcher = null
        val wasActive = display != null
        releaseCapture()
        val mode = config?.mode
        config = null
        activeTarget = null
        if (wasActive) Log.i(ShellEnvironment.TAG, "Capture stopped")
        if (report && wasActive) {
            onEvent(JSONObject().put("event", "stream").put("state", "stopped").put("mode", mode?.wire ?: "phone"))
        }
    }
}
