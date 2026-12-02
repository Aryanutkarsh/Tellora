package com.notifybridge.android.networking

import android.util.Base64
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Authentication proofs and message encryption for protocol v1.
 * Must match the Mac's SecureChannel.swift byte for byte; see
 * protocol/PROTOCOL.md, "Security".
 */
class SecureChannel(key: ByteArray, macNonce: ByteArray, phoneNonce: ByteArray) {

    class ChannelException(message: String) : Exception(message)

    // The phone sends with phone→mac and receives with mac→phone.
    private val sendKey = SecretKeySpec(hkdf(key, macNonce + phoneNonce, "nb-phone-to-mac"), "AES")
    private val receiveKey = SecretKeySpec(hkdf(key, macNonce + phoneNonce, "nb-mac-to-phone"), "AES")
    private var sendSeq = 0L
    private var receiveSeq = 0L

    data class Sealed(val seq: Long, val box: String)

    /** Encrypts one plaintext envelope (JSON text). */
    fun seal(plaintext: String): Sealed {
        val (seq, box) = sealBytes(plaintext.toByteArray(Charsets.UTF_8))
        return Sealed(seq, Base64.encodeToString(box, Base64.NO_WRAP))
    }

    /** Decrypts one sealed payload back to the plaintext envelope. */
    fun open(seq: Long, box: String): String {
        val bytes = try { Base64.decode(box, Base64.NO_WRAP) } catch (e: Exception) {
            throw ChannelException("A message failed to decrypt. The keys don't match or it was tampered with.")
        }
        return String(openBytes(seq, bytes), Charsets.UTF_8)
    }

    /** Encrypts bytes; returns the sequence number used and ciphertext || tag. Shares the text counter. */
    @Synchronized
    fun sealBytes(plaintext: ByteArray): Pair<Long, ByteArray> {
        val seq = sendSeq
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(seq)))
        val box = cipher.doFinal(plaintext)
        sendSeq++
        return seq to box
    }

    @Synchronized
    fun openBytes(seq: Long, box: ByteArray): ByteArray {
        if (seq != receiveSeq) throw ChannelException("Message out of order (expected $receiveSeq, got $seq)")
        val plaintext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, receiveKey, GCMParameterSpec(128, nonce(seq)))
            cipher.doFinal(box)
        } catch (e: Exception) {
            throw ChannelException("A message failed to decrypt. The keys don't match or it was tampered with.")
        }
        receiveSeq++
        return plaintext
    }

    companion object {
        private val random = SecureRandom()

        fun randomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }

        /**
         * HMAC-SHA256(key, label || nonceA || nonceB || deviceId).
         * Phone: label "nb-auth-phone", nonceA = Mac's, nonceB = phone's, its own id.
         * Mac:   label "nb-auth-mac",   nonceA = phone's, nonceB = Mac's, its own id.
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

        /** HKDF-SHA256 (RFC 5869) producing 32 bytes. */
        private fun hkdf(ikm: ByteArray, salt: ByteArray, info: String): ByteArray {
            val extract = Mac.getInstance("HmacSHA256")
            extract.init(SecretKeySpec(salt, "HmacSHA256"))
            val prk = extract.doFinal(ikm)
            val expand = Mac.getInstance("HmacSHA256")
            expand.init(SecretKeySpec(prk, "HmacSHA256"))
            expand.update(info.toByteArray(Charsets.UTF_8))
            expand.update(1.toByte())
            return expand.doFinal() // one block = 32 bytes
        }

        /** 12-byte GCM nonce: 4 zero bytes, then the counter big-endian. */
        private fun nonce(seq: Long): ByteArray =
            ByteBuffer.allocate(12).putInt(0).putLong(seq).array()
    }
}
