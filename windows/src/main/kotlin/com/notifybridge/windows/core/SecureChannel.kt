package com.notifybridge.windows.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authentication proofs and message encryption for protocol v1.
 * Must match the Mac's SecureChannel.swift and Android's SecureChannel.kt
 * byte for byte; see protocol/PROTOCOL.md, "Security".
 *
 * The PC plays the Mac's role, so by default it sends with the
 * "nb-mac-to-phone" key and receives with "nb-phone-to-mac". [Role.PHONE]
 * exists for the tests, which act as the phone.
 */
class SecureChannel(key: ByteArray, macNonce: ByteArray, phoneNonce: ByteArray, role: Role = Role.MAC) {

    enum class Role { MAC, PHONE }

    class ChannelException(message: String) : Exception(message)

    private val sendKey: SecretKeySpec
    private val receiveKey: SecretKeySpec
    private var sendSeq = 0L
    private var receiveSeq = 0L

    init {
        val salt = macNonce + phoneNonce
        val phoneToMac = SecretKeySpec(hkdf(key, salt, "nb-phone-to-mac"), "AES")
        val macToPhone = SecretKeySpec(hkdf(key, salt, "nb-mac-to-phone"), "AES")
        when (role) {
            Role.MAC -> { sendKey = macToPhone; receiveKey = phoneToMac }
            Role.PHONE -> { sendKey = phoneToMac; receiveKey = macToPhone }
        }
    }

    data class Sealed(val seq: Long, val box: String)

    /** Encrypts one plaintext envelope (JSON text). */
    fun seal(plaintext: String): Sealed {
        val (seq, box) = sealBytes(plaintext.toByteArray(Charsets.UTF_8))
        return Sealed(seq, Base64.getEncoder().encodeToString(box))
    }

    /** Decrypts one sealed payload back to the plaintext envelope. */
    fun open(seq: Long, box: String): String {
        val bytes = try {
            Base64.getDecoder().decode(box)
        } catch (e: IllegalArgumentException) {
            throw ChannelException(BAD_BOX)
        }
        return String(openBytes(seq, bytes), Charsets.UTF_8)
    }

    /**
     * Encrypts bytes; returns the sequence number used and ciphertext || tag.
     * Text and binary frames share one counter per direction.
     */
    @Synchronized
    fun sealBytes(plaintext: ByteArray): Pair<Long, ByteArray> {
        val seq = sendSeq
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(seq)))
        val box = cipher.doFinal(plaintext)
        sendSeq++
        return seq to box
    }

    /** Sequence numbers must arrive exactly in order: gaps and repeats are rejected. */
    @Synchronized
    fun openBytes(seq: Long, box: ByteArray): ByteArray {
        if (seq != receiveSeq) throw ChannelException("Message out of order (expected $receiveSeq, got $seq).")
        if (box.size < 16) throw ChannelException(BAD_BOX)
        val plaintext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, receiveKey, GCMParameterSpec(128, nonce(seq)))
            cipher.doFinal(box)
        } catch (e: Exception) {
            throw ChannelException(BAD_BOX)
        }
        receiveSeq++
        return plaintext
    }

    companion object {
        private const val BAD_BOX = "A message failed to decrypt. The keys don't match or it was tampered with."
        private val random = SecureRandom()

        fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

        /**
         * HMAC-SHA256(key, label || nonceA || nonceB || deviceId).
         * Phone: label "nb-auth-phone", nonceA = PC's, nonceB = phone's, the phone's id.
         * PC:    label "nb-auth-mac",   nonceA = phone's, nonceB = PC's, the PC's id.
         */
        fun proof(key: ByteArray, label: String, nonceA: ByteArray, nonceB: ByteArray, deviceId: String): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            mac.update(label.toByteArray(Charsets.UTF_8))
            mac.update(nonceA)
            mac.update(nonceB)
            mac.update(deviceId.toByteArray(Charsets.UTF_8))
            return mac.doFinal()
        }

        /** Constant-time check of a received proof. */
        fun verify(proof: ByteArray, key: ByteArray, label: String, nonceA: ByteArray, nonceB: ByteArray, deviceId: String) =
            MessageDigest.isEqual(proof, proof(key, label, nonceA, nonceB, deviceId))

        /** HKDF-SHA256 (RFC 5869) producing 32 bytes: one expand block. */
        private fun hkdf(ikm: ByteArray, salt: ByteArray, info: String): ByteArray {
            val extract = Mac.getInstance("HmacSHA256")
            extract.init(SecretKeySpec(salt, "HmacSHA256"))
            val prk = extract.doFinal(ikm)
            val expand = Mac.getInstance("HmacSHA256")
            expand.init(SecretKeySpec(prk, "HmacSHA256"))
            expand.update(info.toByteArray(Charsets.UTF_8))
            expand.update(1.toByte())
            return expand.doFinal()
        }

        /** 12-byte GCM nonce: 4 zero bytes, then the counter big-endian. */
        private fun nonce(seq: Long): ByteArray = ByteBuffer.allocate(12).putInt(0).putLong(seq).array()
    }
}

/**
 * Encrypted binary WebSocket frames, used for file data. Matches the Mac's
 * BinaryFrame.swift and Android's BinaryFrame.kt.
 *
 * Wire: seq (8 bytes, big-endian) || AES-GCM(ciphertext || tag)
 * Plaintext: header length (4 bytes, big-endian) || header JSON || payload bytes
 */
object BinaryFrame {

    fun seal(header: ByteArray, payload: ByteArray, channel: SecureChannel, payloadLength: Int = payload.size): ByteArray {
        val plaintext = ByteBuffer.allocate(4 + header.size + payloadLength)
            .putInt(header.size).put(header).put(payload, 0, payloadLength).array()
        val (seq, box) = channel.sealBytes(plaintext)
        return ByteBuffer.allocate(8 + box.size).putLong(seq).put(box).array()
    }

    fun open(frame: ByteArray, channel: SecureChannel): Pair<ByteArray, ByteArray> {
        if (frame.size <= 8) throw SecureChannel.ChannelException("A binary frame was malformed.")
        val seq = ByteBuffer.wrap(frame, 0, 8).long
        val plaintext = channel.openBytes(seq, frame.copyOfRange(8, frame.size))
        if (plaintext.size < 4) throw SecureChannel.ChannelException("A binary frame was malformed.")
        val headerLength = ByteBuffer.wrap(plaintext, 0, 4).int
        if (headerLength < 0 || plaintext.size < 4 + headerLength) {
            throw SecureChannel.ChannelException("A binary frame was malformed.")
        }
        return plaintext.copyOfRange(4, 4 + headerLength) to plaintext.copyOfRange(4 + headerLength, plaintext.size)
    }
}
