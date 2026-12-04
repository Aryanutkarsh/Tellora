package com.tellora.android.mirror

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.view.Surface
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A hardware H.264 encoder fed by a surface (a virtual display draws into it).
 * Used by the app's MediaProjection path and by the helper process.
 *
 * [onFrame] runs on the encoder's own thread with each encoded frame as Annex
 * B; key frames carry SPS and PPS in front, so a decoder can start at any key frame.
 */
class VideoEncoder(
    val width: Int,
    val height: Int,
    bitrate: Int,
    fps: Int,
    private val onFrame: (data: ByteArray, key: Boolean, ptsUs: Long) -> Unit,
) {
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
        drain = Thread({ drainLoop() }, "Tellora-encoder").also { it.start() }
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
                        if (running) onFrame(data, key, info.presentationTimeUs)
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

    companion object {
        /** Fits the long side into [maxSize]; encoders want sizes in multiples of 16. */
        fun scaled(width: Int, height: Int, maxSize: Int): Pair<Int, Int> {
            val scale = minOf(1.0, maxSize.toDouble() / max(width, height))
            fun align(v: Int) = max(16, (v * scale / 16).roundToInt() * 16)
            return align(width) to align(height)
        }

        /** The `mirror_frame` binary-frame header (PROTOCOL.md, Screen mirroring). */
        fun frameHeader(key: Boolean, ptsUs: Long, width: Int, height: Int): ByteArray =
            "{\"type\":\"mirror_frame\",\"key\":$key,\"pts\":$ptsUs,\"w\":$width,\"h\":$height}"
                .toByteArray(Charsets.UTF_8)
    }
}
