package com.tellora.android.helper

import android.media.MediaCodecInfo
import android.os.Build
import android.os.Looper
import android.os.Process
import android.util.Log
import com.tellora.android.mirror.RemoteInput
import com.tellora.android.mirror.VideoEncoder
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.system.exitProcess

/**
 * Tellora's remote-control helper: a separate process started over USB with
 * `adb shell`, running as the shell user (see PROTOCOL.md, Remote control).
 *
 * ```
 * CLASSPATH=<Tellora's base.apk> app_process / com.tellora.android.helper.Helper <token hex> <port>
 * ```
 *
 * It listens on 127.0.0.1:<port> for the Tellora app only (HMAC challenge with
 * the token, [HelperProtocol]); it captures the screen without MediaProjection
 * and injects input. It keeps running after USB is unplugged, until the phone
 * restarts or it gets the `exit` command.
 */
object Helper {

    /** Bumped when the app ↔ helper commands change; the app restarts an older helper. */
    const val VERSION = 5

    private const val TAG = ShellEnvironment.TAG
    private const val HANDSHAKE_TIMEOUT_MS = 5_000

    private lateinit var token: ByteArray
    private val random = SecureRandom()
    private val injector = Injector()
    @Volatile private var session: Session? = null

    private val streamer = Streamer(
        onFrame = { header, data -> session?.sendVideo(header, data) },
        onEvent = { event -> session?.send(event) },
    )

    @JvmStatic
    fun main(args: Array<String>) {
        val parsedToken = args.getOrNull(0)?.let(HelperProtocol::parseToken)
        val port = args.getOrNull(1)?.let(HelperProtocol::parsePort)
        if (parsedToken == null || port == null) {
            System.err.println("usage: Helper <64 hex digit token> <port 1024-65535>")
            exitProcess(2)
        }
        token = parsedToken

        val server = try {
            ServerSocket(port, 4, InetAddress.getByName("127.0.0.1"))
        } catch (e: IOException) {
            Log.e(TAG, "Can't listen on 127.0.0.1:$port: $e")
            System.err.println("Can't listen on port $port: $e")
            exitProcess(3)
        }

        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()
        try {
            ShellEnvironment.init()
        } catch (e: Throwable) {
            Log.e(TAG, "Couldn't set up the shell environment", e)
            exitProcess(4)
        }
        Log.i(TAG, "Helper $VERSION listening on 127.0.0.1:$port (pid ${Process.myPid()}, uid ${Process.myUid()}, SDK ${Build.VERSION.SDK_INT})")

        // Only the main thread may end the process; anything else is logged and that thread ends.
        val mainThread = Thread.currentThread()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            Log.e(TAG, "Uncaught in ${thread.name}", e)
            if (thread === mainThread) previous?.uncaughtException(thread, e) ?: exitProcess(10)
        }
        Thread({ acceptLoop(server) }, "Tellora-accept").start()
        Looper.loop()
    }

    private fun acceptLoop(server: ServerSocket) {
        while (true) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                Log.w(TAG, "Accept failed: $e")
                continue
            }
            Thread({ serve(socket) }, "Tellora-client").start()
        }
    }

    private fun serve(socket: Socket) {
        val s = try {
            handshake(socket)
        } catch (e: Exception) {
            Log.w(TAG, "Rejected a client: ${e.message}")
            runCatching { socket.close() }
            return
        } ?: run {
            runCatching { socket.close() }
            return
        }
        // One app at a time: a newer authenticated connection (say, after the app restarted) wins.
        session?.close()
        session = s
        Log.i(TAG, "App connected")
        try {
            s.readLoop()
        } catch (e: IOException) {
            Log.i(TAG, "App disconnected: ${e.message}")
        } finally {
            s.close()
            if (session === s) {
                session = null
                streamer.stop()
            }
        }
    }

    /** Runs the challenge; returns the session, or null if the client didn't prove it knows the token. */
    private fun handshake(socket: Socket): Session? {
        socket.soTimeout = HANDSHAKE_TIMEOUT_MS
        socket.tcpNoDelay = true
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 256 * 1024))
        val serverNonce = ByteArray(HelperProtocol.NONCE_BYTES).also(random::nextBytes)
        output.write(HelperProtocol.MAGIC)
        output.write(serverNonce)
        output.flush()

        val clientNonce = ByteArray(HelperProtocol.NONCE_BYTES)
        val proof = ByteArray(HelperProtocol.PROOF_BYTES)
        input.readFully(clientNonce)
        input.readFully(proof)
        if (!HelperProtocol.proofMatches(HelperProtocol.clientProof(token, serverNonce, clientNonce), proof)) {
            Log.w(TAG, "Rejected a client: wrong proof")
            return null
        }
        output.write(HelperProtocol.serverProof(token, clientNonce, serverNonce))
        output.flush()
        socket.soTimeout = 0
        return Session(socket, input, output)
    }

    /** Optional encoder settings from the `start` command (for measuring); absent ones stay automatic. */
    private fun tuning(command: JSONObject) = VideoEncoder.Tuning(
        keyFrameIntervalSec = if (command.has("keyFrameInterval")) command.optDouble("keyFrameInterval").toFloat() else null,
        intraRefreshFrames = if (command.has("intraRefresh")) command.optInt("intraRefresh").coerceIn(0, 600) else null,
        bitrateMode = when (command.optString("bitrateMode")) {
            "vbr" -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            "cbr" -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            else -> null
        },
    )

    private class Session(val socket: Socket, val input: DataInputStream, val output: DataOutputStream) {

        fun send(json: JSONObject) {
            val bytes = json.toString().toByteArray(Charsets.UTF_8)
            synchronized(output) {
                try {
                    HelperProtocol.writeFrame(output, HelperProtocol.KIND_JSON, bytes)
                    output.flush()
                } catch (e: IOException) {
                    close()
                }
            }
        }

        fun sendVideo(header: ByteArray, data: ByteArray) {
            synchronized(output) {
                try {
                    HelperProtocol.writeVideo(output, header, data)
                    output.flush()
                } catch (e: IOException) {
                    close()
                }
            }
        }

        fun close() {
            runCatching { socket.close() }
        }

        fun readLoop() {
            while (true) {
                val frame = HelperProtocol.readFrame(input)
                if (frame.kind != HelperProtocol.KIND_JSON) continue
                val command = try {
                    JSONObject(String(frame.body, Charsets.UTF_8))
                } catch (e: Exception) {
                    continue
                }
                try {
                    handle(command)
                } catch (e: Exception) {
                    // A failed command must never take the helper down.
                    Log.w(TAG, "Command ${command.optString("cmd")} failed", e)
                }
            }
        }

        private fun handle(command: JSONObject) {
            when (command.optString("cmd")) {
                "hello" -> send(JSONObject().put("event", "hello")
                    .put("version", VERSION).put("sdk", Build.VERSION.SDK_INT)
                    .put("pid", Process.myPid())
                    .put("desktop", runCatching { ShellEnvironment.canCreateDesktop() }.getOrDefault(false)))
                "ping" -> send(JSONObject().put("event", "pong").put("streaming", streamer.isActive))
                "start" -> {
                    val mode = if (command.optString("mode") == "desktop") Streamer.Mode.DESKTOP else Streamer.Mode.PHONE
                    streamer.start(Streamer.Config(
                        mode = mode,
                        maxSize = command.optInt("maxSize", 1600).coerceIn(480, 3840),
                        bitrate = command.optInt("bitrate", 8_000_000).coerceIn(1_000_000, 40_000_000),
                        fps = command.optInt("fps", 60).coerceIn(15, 60),
                        width = command.optInt("width", 1920),
                        height = command.optInt("height", 1080),
                        dpi = command.optInt("dpi", 200),
                        tuning = tuning(command),
                        timing = command.optBoolean("timing"),
                    ))
                }
                "stop" -> streamer.stop()
                "keyframe" -> streamer.requestKeyFrame()
                "resize" -> streamer.resize(command.optInt("width", 1920), command.optInt("height", 1080), command.optInt("dpi", 200))
                "input" -> {
                    val payload = command.optJSONObject("input") ?: JSONObject()
                    val input = RemoteInput.parse(payload) ?: return
                    injector.handle(input, streamer.target)
                    if (payload.has("id")) {
                        streamer.inputInjected(payload.optLong("id"), command.optLong("ar"), VideoEncoder.nowUs())
                    }
                }
                "exit" -> {
                    Log.i(TAG, "Exiting on request")
                    streamer.stop()
                    send(JSONObject().put("event", "exiting"))
                    exitProcess(0)
                }
            }
        }
    }
}
