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
    tuning: Tuning = Tuning(),
    private val onFrame: (data: ByteArray, key: Boolean, ptsUs: Long) -> Unit,
) {
    /**
     * Key-frame and rate-control settings. Null means automatic: with an
     * encoder that supports intra refresh, the picture is refreshed a slice at
     * a time over about a second and there are no periodic key frames (no
     * 100–200 KB spikes on the network); otherwise a key frame every 10 s.
     * Key frames still come on request (start, after a drop, after a decode error).
     */
    data class Tuning(
        /** Seconds between periodic key frames; negative: only the first. */
        val keyFrameIntervalSec: Float? = null,
        /** Frames over which intra refresh renews the whole picture; 0 = off. */
        val intraRefreshFrames: Int? = null,
        /** MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_*; null = the encoder's default (VBR). */
        val bitrateMode: Int? = null,
    )

    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    val surface: Surface
    @Volatile private var running = true
    private var config: ByteArray? = null
    private val drain: Thread

    init {
        val intraRefresh = tuning.intraRefreshFrames ?: if (supportsIntraRefresh(codec)) fps else 0
        val keyFrameInterval = tuning.keyFrameIntervalSec ?: if (intraRefresh > 0) -1f else 10f
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, keyFrameInterval)
            if (intraRefresh > 0) setInteger(MediaFormat.KEY_INTRA_REFRESH_PERIOD, intraRefresh)
            tuning.bitrateMode?.let { setInteger(MediaFormat.KEY_BITRATE_MODE, it) }
            // Keep sending the last frame while the screen is still, so the Mac stays current.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 250_000)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            // Qualcomm's own low-latency mode: about 7 ms less from capture to encoded frame on the S24.
            if (codec.name.startsWith("c2.qti.")) setInteger(QTI_LOW_LATENCY, 1)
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
        private const val QTI_LOW_LATENCY = "vendor.qti-ext-enc-low-latency.enable"

        private fun supportsIntraRefresh(codec: MediaCodec): Boolean = runCatching {
            codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_IntraRefresh)
        }.getOrDefault(false)

        /** Fits the long side into [maxSize]; encoders want sizes in multiples of 16. */
        fun scaled(width: Int, height: Int, maxSize: Int): Pair<Int, Int> {
            val scale = minOf(1.0, maxSize.toDouble() / max(width, height))
            fun align(v: Int) = max(16, (v * scale / 16).roundToInt() * 16)
            return align(width) to align(height)
        }

        /** The `mirror_frame` binary-frame header (PROTOCOL.md, Screen mirroring). */
        fun frameHeader(key: Boolean, ptsUs: Long, width: Int, height: Int, extra: String = ""): ByteArray =
            "{\"type\":\"mirror_frame\",\"key\":$key,\"pts\":$ptsUs,\"w\":$width,\"h\":$height$extra}"
                .toByteArray(Charsets.UTF_8)

        /** Adds `,"name":value…` fields to the end of a frame header (latency measurement). */
        fun appendToHeader(header: ByteArray, fields: String): ByteArray {
            val end = header.lastIndexOf('}'.code.toByte())
            if (end < 0) return header
            return header.copyOfRange(0, end) + fields.toByteArray(Charsets.UTF_8) + header.copyOfRange(end, header.size)
        }

        /** This phone's monotonic clock in µs (System.nanoTime; the same in the app and the helper). */
        fun nowUs(): Long = System.nanoTime() / 1000
    }
}
