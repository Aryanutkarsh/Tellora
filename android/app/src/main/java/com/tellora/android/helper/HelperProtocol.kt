package com.tellora.android.helper

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The local link between the Tellora app and its helper process
 * (`app_process`, running as the shell user, see [Helper]). Pure JVM code,
 * shared by both sides and unit-tested.
 *
 * Transport: TCP on 127.0.0.1 only.
 *
 * Handshake (both sides prove they know the 32-byte token; it never crosses the socket):
 * ```
 * helper → app : "TLH1" ‖ serverNonce (32 bytes)
 * app → helper : clientNonce (32) ‖ HMAC-SHA256(token, "tellora-helper-client" ‖ serverNonce ‖ clientNonce)
 * helper → app : HMAC-SHA256(token, "tellora-helper-server" ‖ clientNonce ‖ serverNonce)
 * ```
 * A wrong proof closes the connection. After that, frames in both directions:
 * `kind (1 byte) ‖ length (4 bytes, big-endian) ‖ body`.
 * - [KIND_JSON]: a UTF-8 JSON object (commands to the helper, events from it).
 * - [KIND_VIDEO]: helper → app only, `header length (4) ‖ header JSON ‖ H.264 Annex B`,
 *   the header being the `mirror_frame` header the Mac expects.
 */
object HelperProtocol {

    val MAGIC = byteArrayOf('T'.code.toByte(), 'L'.code.toByte(), 'H'.code.toByte(), '1'.code.toByte())
    const val TOKEN_BYTES = 32
    const val NONCE_BYTES = 32
    const val PROOF_BYTES = 32

    const val KIND_JSON = 1
    const val KIND_VIDEO = 2

    /** Largest frame body accepted (video key frames at high bitrates stay far below this). */
    const val MAX_FRAME = 8 * 1024 * 1024

    private const val CLIENT_LABEL = "tellora-helper-client"
    private const val SERVER_LABEL = "tellora-helper-server"

    /** The app's proof: it knows the token. */
    fun clientProof(token: ByteArray, serverNonce: ByteArray, clientNonce: ByteArray): ByteArray =
        hmac(token, CLIENT_LABEL.toByteArray(Charsets.UTF_8), serverNonce, clientNonce)

    /** The helper's proof: it knows the token too (so the app isn't talking to an impostor on the port). */
    fun serverProof(token: ByteArray, clientNonce: ByteArray, serverNonce: ByteArray): ByteArray =
        hmac(token, SERVER_LABEL.toByteArray(Charsets.UTF_8), clientNonce, serverNonce)

    /** Constant-time comparison of a received proof with the expected one. */
    fun proofMatches(expected: ByteArray, received: ByteArray): Boolean =
        received.size == PROOF_BYTES && MessageDigest.isEqual(expected, received)

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        for (p in parts) mac.update(p)
        return mac.doFinal()
    }

    // MARK: Token

    /** Parses a token as given on the helper's command line: 64 hex digits. Null if malformed. */
    fun parseToken(hex: String): ByteArray? {
        if (hex.length != TOKEN_BYTES * 2) return null
        val out = ByteArray(TOKEN_BYTES)
        for (i in 0 until TOKEN_BYTES) {
            val hi = Character.digit(hex[2 * i], 16)
            val lo = Character.digit(hex[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun parsePort(text: String): Int? = text.toIntOrNull()?.takeIf { it in 1024..65535 }

    // MARK: Frames

    class Frame(val kind: Int, val body: ByteArray)

    fun writeFrame(out: DataOutputStream, kind: Int, body: ByteArray, length: Int = body.size) {
        out.writeByte(kind)
        out.writeInt(length)
        out.write(body, 0, length)
    }

    /** Writes a video frame without first copying header and payload together. */
    fun writeVideo(out: DataOutputStream, header: ByteArray, payload: ByteArray) {
        out.writeByte(KIND_VIDEO)
        out.writeInt(4 + header.size + payload.size)
        out.writeInt(header.size)
        out.write(header)
        out.write(payload)
    }

    /** Reads one frame; throws [EOFException] at the end of the stream and [IOException] if malformed. */
    fun readFrame(input: DataInputStream): Frame {
        val kind = input.read()
        if (kind < 0) throw EOFException()
        val length = input.readInt()
        if (length < 0 || length > MAX_FRAME) throw IOException("Bad frame length $length")
        if (kind != KIND_JSON && kind != KIND_VIDEO) throw IOException("Unknown frame kind $kind")
        val body = ByteArray(length)
        input.readFully(body)
        return Frame(kind, body)
    }

    /** Splits a [KIND_VIDEO] body into its header JSON bytes and payload bytes. */
    fun splitVideo(body: ByteArray): Pair<ByteArray, ByteArray> {
        if (body.size < 4) throw IOException("Video frame too short")
        val headerLength = ((body[0].toInt() and 0xFF) shl 24) or ((body[1].toInt() and 0xFF) shl 16) or
            ((body[2].toInt() and 0xFF) shl 8) or (body[3].toInt() and 0xFF)
        if (headerLength < 0 || 4 + headerLength > body.size) throw IOException("Video frame malformed")
        return body.copyOfRange(4, 4 + headerLength) to body.copyOfRange(4 + headerLength, body.size)
    }
}
