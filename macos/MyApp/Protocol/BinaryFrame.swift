import Foundation

/// Encrypted binary WebSocket frames, used for file data.
///
/// Wire: seq (8 bytes, big-endian) || AES-GCM(ciphertext || tag)
/// Plaintext: header length (4 bytes, big-endian) || header JSON || payload bytes
///
/// Shares the sealed-message counter with text frames (see PROTOCOL.md).
nonisolated enum BinaryFrame {

    enum FrameError: LocalizedError {
        case tooShort
        var errorDescription: String? { "A binary frame was malformed." }
    }

    static func seal(header: Data, payload: Data, with channel: SecureChannel) throws -> Data {
        var plaintext = Data(capacity: 4 + header.count + payload.count)
        withUnsafeBytes(of: UInt32(header.count).bigEndian) { plaintext.append(contentsOf: $0) }
        plaintext.append(header)
        plaintext.append(payload)
        let (seq, box) = try channel.sealData(plaintext)
        var frame = Data(capacity: 8 + box.count)
        withUnsafeBytes(of: seq.bigEndian) { frame.append(contentsOf: $0) }
        frame.append(box)
        return frame
    }

    static func open(_ frame: Data, with channel: SecureChannel) throws -> (header: Data, payload: Data) {
        guard frame.count > 8 else { throw FrameError.tooShort }
        let seq = frame.prefix(8).reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
        let plaintext = try channel.openData(seq: seq, box: Data(frame.dropFirst(8)))
        guard plaintext.count >= 4 else { throw FrameError.tooShort }
        let headerLength = Int(plaintext.prefix(4).reduce(UInt32(0)) { $0 << 8 | UInt32($1) })
        guard plaintext.count >= 4 + headerLength else { throw FrameError.tooShort }
        let start = plaintext.startIndex
        let header = plaintext[(start + 4)..<(start + 4 + headerLength)]
        let payload = plaintext[(start + 4 + headerLength)...]
        return (Data(header), Data(payload))
    }
}
