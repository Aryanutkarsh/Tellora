import CryptoKit
import Foundation

/// Authentication proofs and message encryption for protocol v1.
/// Must match Android's `SecureChannel.kt` byte for byte; see
/// protocol/PROTOCOL.md, "Security".
nonisolated final class SecureChannel {

    enum Role { case mac, phone }

    enum ChannelError: LocalizedError {
        case outOfOrder(expected: UInt64, got: UInt64)
        case badBox

        var errorDescription: String? {
            switch self {
            case .outOfOrder(let expected, let got): "Message out of order (expected \(expected), got \(got))."
            case .badBox: "A message failed to decrypt. The keys don't match or it was tampered with."
            }
        }
    }

    private let sendKey: SymmetricKey
    private let receiveKey: SymmetricKey
    private var sendSeq: UInt64 = 0
    private var receiveSeq: UInt64 = 0

    /// Derives this connection's keys from the long-term pairing key and both nonces.
    init(key: Data, macNonce: Data, phoneNonce: Data, role: Role) {
        let ikm = SymmetricKey(data: key)
        let salt = macNonce + phoneNonce
        func derive(_ info: String) -> SymmetricKey {
            HKDF<SHA256>.deriveKey(inputKeyMaterial: ikm, salt: salt, info: Data(info.utf8), outputByteCount: 32)
        }
        let phoneToMac = derive("nb-phone-to-mac")
        let macToPhone = derive("nb-mac-to-phone")
        switch role {
        case .mac: sendKey = macToPhone; receiveKey = phoneToMac
        case .phone: sendKey = phoneToMac; receiveKey = macToPhone
        }
    }

    /// Encrypts one plaintext envelope (JSON text).
    func seal(_ plaintext: String) throws -> SealedPayload {
        let seq = sendSeq
        let box = try AES.GCM.seal(Data(plaintext.utf8), using: sendKey, nonce: Self.nonce(seq))
        sendSeq += 1
        return SealedPayload(seq: seq, box: (box.ciphertext + box.tag).base64EncodedString())
    }

    /// Decrypts one sealed payload back to the plaintext envelope.
    func open(_ sealed: SealedPayload) throws -> String {
        guard sealed.seq == receiveSeq else {
            throw ChannelError.outOfOrder(expected: receiveSeq, got: sealed.seq)
        }
        guard let combined = Data(base64Encoded: sealed.box), combined.count >= 16 else {
            throw ChannelError.badBox
        }
        do {
            let box = try AES.GCM.SealedBox(nonce: Self.nonce(sealed.seq),
                                            ciphertext: combined.dropLast(16),
                                            tag: combined.suffix(16))
            let plaintext = try AES.GCM.open(box, using: receiveKey)
            receiveSeq += 1
            return String(decoding: plaintext, as: UTF8.self)
        } catch {
            throw ChannelError.badBox
        }
    }

    /// 12-byte GCM nonce: 4 zero bytes, then the counter big-endian.
    private static func nonce(_ seq: UInt64) -> AES.GCM.Nonce {
        var bytes = Data(count: 4)
        withUnsafeBytes(of: seq.bigEndian) { bytes.append(contentsOf: $0) }
        return try! AES.GCM.Nonce(data: bytes)
    }

    // MARK: - Proofs

    /// HMAC-SHA256(key, label || nonceA || nonceB || deviceId).
    /// Phone: label "nb-auth-phone", nonceA = Mac's, nonceB = phone's, its own id.
    /// Mac:   label "nb-auth-mac",   nonceA = phone's, nonceB = Mac's, its own id.
    static func proof(key: Data, label: String, nonceA: Data, nonceB: Data, deviceId: String) -> Data {
        var message = Data(label.utf8)
        message += nonceA
        message += nonceB
        message += Data(deviceId.utf8)
        return Data(HMAC<SHA256>.authenticationCode(for: message, using: SymmetricKey(data: key)))
    }

    /// Constant-time check of a received proof.
    static func verify(proof: Data, key: Data, label: String, nonceA: Data, nonceB: Data, deviceId: String) -> Bool {
        var message = Data(label.utf8)
        message += nonceA
        message += nonceB
        message += Data(deviceId.utf8)
        return HMAC<SHA256>.isValidAuthenticationCode(proof, authenticating: message, using: SymmetricKey(data: key))
    }

    static func randomBytes(_ count: Int) -> Data {
        var bytes = Data(count: count)
        let status = bytes.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, count, $0.baseAddress!) }
        precondition(status == errSecSuccess, "SecRandomCopyBytes failed")
        return bytes
    }
}
