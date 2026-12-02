package com.notifybridge.android.networking

import java.nio.ByteBuffer

/**
 * Encrypted binary WebSocket frames, used for file data. Matches the Mac's
 * BinaryFrame.swift.
 *
 * Wire: seq (8 bytes, big-endian) || AES-GCM(ciphertext || tag)
 * Plaintext: header length (4 bytes, big-endian) || header JSON || payload bytes
 */
object BinaryFrame {

    fun seal(header: ByteArray, payload: ByteArray, payloadLength: Int = payload.size, channel: SecureChannel): ByteArray {
        val plaintext = ByteBuffer.allocate(4 + header.size + payloadLength)
            .putInt(header.size).put(header).put(payload, 0, payloadLength).array()
        val (seq, box) = channel.sealBytes(plaintext)
        return ByteBuffer.allocate(8 + box.size).putLong(seq).put(box).array()
    }

    fun open(frame: ByteArray, channel: SecureChannel): Pair<ByteArray, ByteArray> {
        require(frame.size > 8) { "Binary frame too short" }
        val seq = ByteBuffer.wrap(frame, 0, 8).long
        val plaintext = channel.openBytes(seq, frame.copyOfRange(8, frame.size))
        val headerLength = ByteBuffer.wrap(plaintext, 0, 4).int
        require(headerLength >= 0 && plaintext.size >= 4 + headerLength) { "Binary frame malformed" }
        return plaintext.copyOfRange(4, 4 + headerLength) to plaintext.copyOfRange(4 + headerLength, plaintext.size)
    }
}
