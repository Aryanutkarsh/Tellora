package com.notifybridge.windows

import com.notifybridge.windows.core.BinaryFrame
import com.notifybridge.windows.core.SecureChannel
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Checks that the JVM crypto matches the Mac's SecureChannel.swift byte for
 * byte. Same vectors as Android's SecureChannelInteropTest (produced by the
 * Swift implementation with key = 0..31, macNonce = i+100, phoneNonce = i+200).
 *
 * The vectors are written from the phone's point of view, so most tests use
 * [SecureChannel.Role.PHONE]; the PC-role tests check the swapped keys.
 */
class SecureChannelInteropTest {

    private val key = ByteArray(32) { it.toByte() }
    private val macNonce = ByteArray(32) { ((it + 100) and 0xff).toByte() }
    private val phoneNonce = ByteArray(32) { ((it + 200) and 0xff).toByte() }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String) = Base64.getDecoder().decode(text)

    private fun phone() = SecureChannel(key, macNonce, phoneNonce, SecureChannel.Role.PHONE)
    private fun pc() = SecureChannel(key, macNonce, phoneNonce, SecureChannel.Role.MAC)

    @Test
    fun phoneProofMatchesSwift() {
        val proof = SecureChannel.proof(key, "nb-auth-phone", macNonce, phoneNonce, "phone-1")
        assertEquals("AJNABCKYzW+xXe4zGAE4ugIb1Mw7+K6X8PfbJgfuOTs=", b64(proof))
    }

    @Test
    fun pcVerifiesPhoneProof() {
        val proof = unb64("AJNABCKYzW+xXe4zGAE4ugIb1Mw7+K6X8PfbJgfuOTs=")
        assertTrue(SecureChannel.verify(proof, key, "nb-auth-phone", macNonce, phoneNonce, "phone-1"))
    }

    @Test
    fun macProofMatchesSwift() {
        // The PC computes the "Mac" proof exactly like the Mac app.
        val proof = SecureChannel.proof(key, "nb-auth-mac", phoneNonce, macNonce, "mac-1")
        assertEquals("R+iu2gAshkH5YiCxl6WQBXfS9eKNgdoFZI6Gi9Dd01g=", b64(proof))
        assertTrue(SecureChannel.verify(proof, key, "nb-auth-mac", phoneNonce, macNonce, "mac-1"))
    }

    @Test
    fun opensMessagesSealedBySwift() {
        val channel = phone()
        assertEquals("{\"type\":\"ping\"}", channel.open(0, "XyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA=="))
        assertEquals("second message from mac", channel.open(1, "bRPYNskdnpXEzM8WPibfiS6HNuIZP92IS758mOBITc9FOhRQXQpU"))
    }

    @Test
    fun pcSealsLikeTheMac() {
        // What the Mac sent in the vectors above, the PC must send byte for byte.
        val channel = pc()
        assertEquals(SecureChannel.Sealed(0, "XyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA=="), channel.seal("{\"type\":\"ping\"}"))
        assertEquals(SecureChannel.Sealed(1, "bRPYNskdnpXEzM8WPibfiS6HNuIZP92IS758mOBITc9FOhRQXQpU"), channel.seal("second message from mac"))
    }

    @Test
    fun sealsLikeSwift() {
        assertEquals("kycGaD8PQna4XF6nLNF4dAvVd9iDcwWxbAg=", phone().seal("from phone").box)
    }

    @Test
    fun pcOpensWhatThePhoneSeals() {
        assertEquals("from phone", pc().open(0, "kycGaD8PQna4XF6nLNF4dAvVd9iDcwWxbAg="))
    }

    @Test
    fun opensBinaryFrameSealedBySwift() {
        val frame = unb64(
            "AAAAAAAAAAAkCG0FxGLfSog9DfDdzuuiieuwMlTh+tD1LmCTfY1Iv2t52fg6ZvK7Ut9iWhsf2IC0XvFoOxRTpqLwN+RWkJANU1P10l4ji3D8soM="
        )
        val (header, payload) = BinaryFrame.open(frame, phone())
        assertEquals("{\"type\":\"file_chunk\",\"transferId\":\"t1\",\"offset\":0}", String(header, Charsets.UTF_8))
        assertEquals(listOf(1, 2, 3, 250, 255), payload.map { it.toInt() and 0xff })
    }

    @Test
    fun pcSealsBinaryFrameLikeSwift() {
        val header = "{\"type\":\"file_chunk\",\"transferId\":\"t1\",\"offset\":0}".toByteArray()
        val payload = byteArrayOf(1, 2, 3, 250.toByte(), 255.toByte())
        val expected = unb64(
            "AAAAAAAAAAAkCG0FxGLfSog9DfDdzuuiieuwMlTh+tD1LmCTfY1Iv2t52fg6ZvK7Ut9iWhsf2IC0XvFoOxRTpqLwN+RWkJANU1P10l4ji3D8soM="
        )
        assertContentEquals(expected, BinaryFrame.seal(header, payload, pc()))
    }

    @Test
    fun rejectsReplayedMessage() {
        val channel = phone()
        channel.open(0, "XyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA==")
        assertFailsWith<SecureChannel.ChannelException> {
            channel.open(0, "XyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA==")
        }
    }

    @Test
    fun rejectsTamperedMessage() {
        // First character changed: flips bits in the first ciphertext byte.
        assertFailsWith<SecureChannel.ChannelException> {
            phone().open(0, "YyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA==")
        }
    }

    @Test
    fun rejectsMessageFromTheWrongDirection() {
        // The PC must not accept its own (mac→phone) messages as if they came from the phone.
        assertFailsWith<SecureChannel.ChannelException> {
            pc().open(0, "XyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA==")
        }
    }
}
