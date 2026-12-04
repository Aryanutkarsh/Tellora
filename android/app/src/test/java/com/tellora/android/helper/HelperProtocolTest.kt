package com.tellora.android.helper

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

class HelperProtocolTest {

    private val token = ByteArray(32) { it.toByte() }
    private val serverNonce = ByteArray(32) { 1 }
    private val clientNonce = ByteArray(32) { 2 }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun proofsMatchKnownVectors() {
        // Computed independently with Python's hmac module.
        assertEquals("2f51c8098bca53164dac9e4f2ca81fda4581545c0191891d74568c94964f4dff",
            hex(HelperProtocol.clientProof(token, serverNonce, clientNonce)))
        assertEquals("f6cc120a1c0410eea0b356d0a39c6050be6316dafcd8523fd7e31aac28e141c1",
            hex(HelperProtocol.serverProof(token, clientNonce, serverNonce)))
    }

    @Test
    fun rightTokenIsAccepted() {
        val proof = HelperProtocol.clientProof(token, serverNonce, clientNonce)
        assertTrue(HelperProtocol.proofMatches(HelperProtocol.clientProof(token, serverNonce, clientNonce), proof))
    }

    @Test
    fun wrongTokenIsRejected() {
        val other = token.copyOf().also { it[0] = 99 }
        val proof = HelperProtocol.clientProof(other, serverNonce, clientNonce)
        assertFalse(HelperProtocol.proofMatches(HelperProtocol.clientProof(token, serverNonce, clientNonce), proof))
    }

    @Test
    fun replayedProofForAnotherChallengeIsRejected() {
        val old = HelperProtocol.clientProof(token, serverNonce, clientNonce)
        val freshNonce = ByteArray(32) { 7 }
        assertFalse(HelperProtocol.proofMatches(HelperProtocol.clientProof(token, freshNonce, clientNonce), old))
    }

    @Test
    fun clientProofCantBeUsedAsServerProof() {
        val client = HelperProtocol.clientProof(token, serverNonce, clientNonce)
        assertFalse(HelperProtocol.proofMatches(HelperProtocol.serverProof(token, clientNonce, serverNonce), client))
    }

    @Test
    fun shortOrEmptyProofIsRejected() {
        val expected = HelperProtocol.clientProof(token, serverNonce, clientNonce)
        assertFalse(HelperProtocol.proofMatches(expected, expected.copyOf(31)))
        assertFalse(HelperProtocol.proofMatches(expected, ByteArray(0)))
    }

    @Test
    fun parsesTokenAndPort() {
        val hexToken = hex(token)
        assertArrayEquals(token, HelperProtocol.parseToken(hexToken))
        assertArrayEquals(token, HelperProtocol.parseToken(hexToken.uppercase()))
        assertNull(HelperProtocol.parseToken(hexToken.dropLast(2)))
        assertNull(HelperProtocol.parseToken(hexToken.dropLast(1) + "g"))
        assertEquals(27183, HelperProtocol.parsePort("27183"))
        assertNull(HelperProtocol.parsePort("80"))
        assertNull(HelperProtocol.parsePort("70000"))
        assertNull(HelperProtocol.parsePort("x"))
    }

    @Test
    fun framesRoundTrip() {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        HelperProtocol.writeFrame(out, HelperProtocol.KIND_JSON, """{"cmd":"hello"}""".toByteArray())
        HelperProtocol.writeVideo(out, """{"type":"mirror_frame"}""".toByteArray(), byteArrayOf(0, 0, 0, 1, 0x65))
        val input = DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
        val json = HelperProtocol.readFrame(input)
        assertEquals(HelperProtocol.KIND_JSON, json.kind)
        assertEquals("""{"cmd":"hello"}""", String(json.body))
        val video = HelperProtocol.readFrame(input)
        assertEquals(HelperProtocol.KIND_VIDEO, video.kind)
        val (header, payload) = HelperProtocol.splitVideo(video.body)
        assertEquals("""{"type":"mirror_frame"}""", String(header))
        assertArrayEquals(byteArrayOf(0, 0, 0, 1, 0x65), payload)
        try {
            HelperProtocol.readFrame(input)
            throw AssertionError("expected EOF")
        } catch (_: EOFException) {
        }
    }

    @Test(expected = IOException::class)
    fun oversizedFrameIsRejected() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply { writeByte(1); writeInt(HelperProtocol.MAX_FRAME + 1) }
        HelperProtocol.readFrame(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
    }

    @Test(expected = IOException::class)
    fun unknownKindIsRejected() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply { writeByte(9); writeInt(0) }
        HelperProtocol.readFrame(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
    }

    @Test(expected = IOException::class)
    fun malformedVideoHeaderLengthIsRejected() {
        HelperProtocol.splitVideo(byteArrayOf(0, 0, 0, 50, 1, 2))
    }
}
