package com.notifybridge.android

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.notifybridge.android.networking.BinaryFrame
import com.notifybridge.android.networking.SecureChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks that the Kotlin crypto matches the Mac's SecureChannel.swift byte
 * for byte. The expected values were produced by the Swift implementation
 * with the same inputs (key = 0..31, macNonce = i+100, phoneNonce = i+200).
 * If either side changes, regenerate them from Swift.
 */
@RunWith(AndroidJUnit4::class)
class SecureChannelInteropTest {

    private val key = ByteArray(32) { it.toByte() }
    private val macNonce = ByteArray(32) { ((it + 100) and 0xff).toByte() }
    private val phoneNonce = ByteArray(32) { ((it + 200) and 0xff).toByte() }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    @Test
    fun phoneProofMatchesSwift() {
        val proof = SecureChannel.proof(key, "nb-auth-phone", macNonce, phoneNonce, "phone-1")
        assertEquals("AJNABCKYzW+xXe4zGAE4ugIb1Mw7+K6X8PfbJgfuOTs=", b64(proof))
    }

    @Test
    fun verifiesMacProofFromSwift() {
        val macProof = Base64.decode("R+iu2gAshkH5YiCxl6WQBXfS9eKNgdoFZI6Gi9Dd01g=", Base64.DEFAULT)
        assertTrue(SecureChannel.verify(macProof, key, "nb-auth-mac", phoneNonce, macNonce, "mac-1"))
    }

    @Test
    fun opensMessagesSealedBySwift() {
        val channel = SecureChannel(key, macNonce, phoneNonce)
        assertEquals("{\"type\":\"ping\"}", channel.open(0, "XyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA=="))
        assertEquals("second message from mac", channel.open(1, "bRPYNskdnpXEzM8WPibfiS6HNuIZP92IS758mOBITc9FOhRQXQpU"))
    }

    @Test
    fun sealsLikeSwift() {
        val channel = SecureChannel(key, macNonce, phoneNonce)
        assertEquals("kycGaD8PQna4XF6nLNF4dAvVd9iDcwWxbAg=", channel.seal("from phone").box)
    }

    @Test
    fun opensBinaryFrameSealedBySwift() {
        val channel = SecureChannel(key, macNonce, phoneNonce)
        val frame = Base64.decode(
            "AAAAAAAAAAAkCG0FxGLfSog9DfDdzuuiieuwMlTh+tD1LmCTfY1Iv2t52fg6ZvK7Ut9iWhsf2IC0XvFoOxRTpqLwN+RWkJANU1P10l4ji3D8soM=",
            Base64.DEFAULT
        )
        val (header, payload) = BinaryFrame.open(frame, channel)
        assertEquals("{\"type\":\"file_chunk\",\"transferId\":\"t1\",\"offset\":0}", String(header, Charsets.UTF_8))
        assertEquals(listOf(1, 2, 3, 250, 255), payload.map { it.toInt() and 0xff })
    }

    @Test(expected = SecureChannel.ChannelException::class)
    fun rejectsReplayedMessage() {
        val channel = SecureChannel(key, macNonce, phoneNonce)
        channel.open(0, "XyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA==")
        channel.open(0, "XyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA==")
    }

    @Test(expected = SecureChannel.ChannelException::class)
    fun rejectsTamperedMessage() {
        val channel = SecureChannel(key, macNonce, phoneNonce)
        // First character changed: flips bits in the first ciphertext byte.
        channel.open(0, "YyoZTs8liQnaKEakmIr/3nqOSQAQ2EWSXjqjULPYAA==")
    }
}
