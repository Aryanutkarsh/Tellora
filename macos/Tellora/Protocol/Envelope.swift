import Foundation

/// Constants shared with the Android app. Keep in sync with
/// `protocol/PROTOCOL.md` and Android's `NetworkConfig` / `Protocol`.
nonisolated enum ProtocolInfo {
    static let version = 1
    static let port: UInt16 = 8765
    /// The phone connects to ws://<mac-address>:8765/tellora.
    static let path = "/tellora"
    /// The Bonjour service the Mac announces; the phone browses for it.
    static let bonjourType = "_tellora._tcp"
}

/// Message types defined in protocol v1. Unknown types are still decoded
/// (as `IncomingMessage.unknown`) so newer phones don't break older Macs.
nonisolated enum MessageType: String, Codable, Sendable {
    case hello
    case auth
    case authOk = "auth_ok"
    case sealed
    case ping
    case pong
    case error
}

/// Every message on the wire is one of these, encoded as JSON.
nonisolated struct Envelope<Payload: Codable & Sendable>: Codable, Sendable {
    /// Protocol version of the sender.
    var v: Int
    /// Unique message id (UUID string).
    var id: String
    /// Message type, see `MessageType`.
    var type: String
    /// Sender timestamp, milliseconds since the Unix epoch.
    var ts: Int64
    /// Id of the message this one responds to, if any.
    var re: String?
    var payload: Payload

    init(type: MessageType, payload: Payload, re: String? = nil) {
        self.init(typeName: type.rawValue, payload: payload, re: re)
    }

    /// For feature messages, whose types are strings defined by each feature.
    init(typeName: String, payload: Payload, re: String? = nil) {
        self.v = ProtocolInfo.version
        self.id = UUID().uuidString
        self.type = typeName
        self.ts = Int64(Date().timeIntervalSince1970 * 1000)
        self.re = re
        self.payload = payload
    }
}

/// The envelope fields without the payload, used to route a message
/// before decoding its payload.
nonisolated struct EnvelopeHeader: Decodable, Sendable {
    let v: Int
    let id: String
    let type: String
    let ts: Int64
    let re: String?
}

nonisolated struct EmptyPayload: Codable, Sendable {}

/// `hello`: sent by both sides right after the WebSocket opens (unencrypted).
nonisolated struct HelloPayload: Codable, Sendable, Equatable {
    /// Stable id of the sending device (UUID string).
    var deviceId: String
    var deviceName: String
    var model: String
    var platform: String      // "android" | "macos"
    var appVersion: String
    var capabilities: [String]
    /// 32 random bytes, base64. Fresh for every connection.
    var nonce: String
}

/// `auth`: phone → Mac. Proves the phone holds the pairing key.
nonisolated struct AuthPayload: Codable, Sendable {
    var deviceId: String
    /// "pair" (first time, key from the QR code) or "reconnect".
    var mode: String
    /// base64 HMAC-SHA256, see SecureChannel.proof.
    var proof: String
}

/// `auth_ok`: Mac → phone. Proves the Mac holds the same key.
nonisolated struct AuthOkPayload: Codable, Sendable {
    var proof: String
}

/// `sealed`: an encrypted envelope. Everything after `auth_ok` is sealed.
nonisolated struct SealedPayload: Codable, Sendable {
    /// Per-direction counter, starting at 0.
    var seq: UInt64
    /// base64 of AES-256-GCM ciphertext || 16-byte tag.
    var box: String
}

/// `device_status`: phone → Mac, the phone's battery and network.
nonisolated struct DeviceStatusPayload: Codable, Sendable, Equatable {
    /// 0–100.
    let battery: Int
    let charging: Bool
    /// A charger is connected (it may not be charging: full, or battery protection).
    /// Missing from phones before 1.0.7.
    var plugged: Bool? = nil
    /// "5G", "4G", "3G", "Wi-Fi"… or nil if unknown.
    let network: String?
    /// The phone's local networks: its Wi-Fi and its hotspot ("10.38.84.0/24").
    /// Missing from phones before 2.1.5.
    var localNetworks: [String]? = nil
}

extension DeviceStatusPayload {
    /// "Charging", "Plugged in, not charging" or "Not charging".
    var chargeText: String {
        if charging { return "Charging" }
        if plugged == true { return "Plugged in, not charging" }
        return "Not charging"
    }
}

/// `find_phone`: Mac → phone, start or stop ringing.
nonisolated struct FindPhoneRingPayload: Codable, Sendable {
    let ring: Bool
}

/// `find_phone_state`: phone → Mac, whether it's ringing now.
nonisolated struct FindPhoneStatePayload: Codable, Sendable {
    let ringing: Bool
}

nonisolated enum FindPhoneMessage {
    static let ring = "find_phone"
    static let state = "find_phone_state"
}

/// `error`: reports a problem with a received message (`re` points to it).
nonisolated struct ErrorPayload: Codable, Sendable {
    var code: String
    var message: String
}

nonisolated enum IncomingMessage: Sendable {
    case hello(HelloPayload, EnvelopeHeader)
    case auth(AuthPayload, EnvelopeHeader)
    case authOk(AuthOkPayload, EnvelopeHeader)
    case sealed(SealedPayload, EnvelopeHeader)
    case ping(EnvelopeHeader)
    case pong(EnvelopeHeader)
    case error(ErrorPayload, EnvelopeHeader)
    /// A feature message (or a type this Mac doesn't know), with its raw
    /// JSON so the feature can decode its own payload.
    case other(EnvelopeHeader, String)
}

nonisolated enum ProtocolError: LocalizedError {
    case malformed(String)
    case unsupportedVersion(Int)

    var errorDescription: String? {
        switch self {
        case .malformed(let detail): "Malformed message: \(detail)"
        case .unsupportedVersion(let v): "The phone uses protocol version \(v); this Mac supports version \(ProtocolInfo.version). Update both apps."
        }
    }
}

nonisolated enum MessageCodec {
    private struct PayloadOnly<P: Decodable>: Decodable { let payload: P }

    /// Decodes just the payload of a raw envelope.
    static func payload<P: Decodable>(_ type: P.Type, from text: String) throws -> P {
        try JSONDecoder().decode(PayloadOnly<P>.self, from: Data(text.utf8)).payload
    }

    static func encode<P>(_ envelope: Envelope<P>) throws -> String {
        let data = try JSONEncoder().encode(envelope)
        return String(decoding: data, as: UTF8.self)
    }

    static func decode(_ text: String) throws -> IncomingMessage {
        let data = Data(text.utf8)
        let decoder = JSONDecoder()
        let header: EnvelopeHeader
        do {
            header = try decoder.decode(EnvelopeHeader.self, from: data)
        } catch {
            throw ProtocolError.malformed(String(text.prefix(120)))
        }
        guard header.v == ProtocolInfo.version else {
            throw ProtocolError.unsupportedVersion(header.v)
        }
        func payload<P: Decodable>(_ type: P.Type) throws -> P {
            try decoder.decode(PayloadOnly<P>.self, from: data).payload
        }
        do {
            switch MessageType(rawValue: header.type) {
            case .hello: return .hello(try payload(HelloPayload.self), header)
            case .auth: return .auth(try payload(AuthPayload.self), header)
            case .authOk: return .authOk(try payload(AuthOkPayload.self), header)
            case .sealed: return .sealed(try payload(SealedPayload.self), header)
            case .ping: return .ping(header)
            case .pong: return .pong(header)
            case .error: return .error(try payload(ErrorPayload.self), header)
            case nil: return .other(header, text)
            }
        } catch {
            throw ProtocolError.malformed("bad \(header.type) payload")
        }
    }
}
