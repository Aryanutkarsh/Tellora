import Foundation
import Observation
import Security

/// A phone this Mac has paired with. The key lives in the Keychain.
struct PairedDevice: Codable, Identifiable, Equatable {
    let id: String          // the phone's deviceId
    var name: String
    var model: String
    let pairedAt: Date
    var lastSeen: Date?
}

/// A pairing invitation shown as a QR code. Single use, expires.
struct PairingOffer: Equatable {
    let secret: Data
    let host: String
    let expiresAt: Date

    var isExpired: Bool { Date.now >= expiresAt }

    /// notifybridge://pair?v=1&host=…&port=…&id=…&name=…&secret=…
    var url: String {
        var components = URLComponents()
        components.scheme = "notifybridge"
        components.host = "pair"
        components.queryItems = [
            URLQueryItem(name: "v", value: String(ProtocolInfo.version)),
            URLQueryItem(name: "host", value: host),
            URLQueryItem(name: "port", value: String(ProtocolInfo.port)),
            URLQueryItem(name: "id", value: MacIdentity.deviceId),
            URLQueryItem(name: "name", value: HelloPayload.thisMac.deviceName),
            URLQueryItem(name: "secret", value: secret.base64URLEncoded),
        ]
        return components.string ?? ""
    }
}

/// This Mac's stable identity.
enum MacIdentity {
    static let deviceId: String = {
        let key = "macDeviceId"
        if let id = UserDefaults.standard.string(forKey: key) { return id }
        let id = UUID().uuidString
        UserDefaults.standard.set(id, forKey: key)
        return id
    }()
}

/// Paired phones, their keys, and the current pairing offer.
@Observable
final class PairingStore {

    private(set) var devices: [PairedDevice] = []
    private(set) var offer: PairingOffer?
    /// Set when a phone pairs while an offer is showing; the sheet uses it.
    private(set) var lastPairedDeviceId: String?

    static let offerLifetime: TimeInterval = 5 * 60
    private static let devicesKey = "pairedDevices"

    init() {
        if let data = UserDefaults.standard.data(forKey: Self.devicesKey),
           let saved = try? JSONDecoder().decode([PairedDevice].self, from: data) {
            devices = saved
        }
    }

    // MARK: Pairing offers

    /// Creates a new QR offer for the given address, replacing any previous one.
    @discardableResult
    func startPairing(host: String) -> PairingOffer {
        let offer = PairingOffer(secret: SecureChannel.randomBytes(32),
                                 host: host,
                                 expiresAt: .now + Self.offerLifetime)
        self.offer = offer
        lastPairedDeviceId = nil
        return offer
    }

    func cancelPairing() {
        offer = nil
    }

    /// The secret a phone may pair with right now, if any.
    var activePairingSecret: Data? {
        guard let offer, !offer.isExpired else { return nil }
        return offer.secret
    }

    // MARK: Devices

    func key(for deviceId: String) -> Data? {
        guard devices.contains(where: { $0.id == deviceId }) else { return nil }
        return Keychain.load(account: deviceId)
    }

    /// Completes pairing: saves the phone and its key, and uses up the offer.
    func completePairing(hello: HelloPayload, key: Data) throws {
        try Keychain.save(key, account: hello.deviceId)
        let device = PairedDevice(id: hello.deviceId, name: hello.deviceName, model: hello.model,
                                  pairedAt: .now, lastSeen: .now)
        devices.removeAll { $0.id == hello.deviceId }
        devices.append(device)
        save()
        offer = nil
        lastPairedDeviceId = hello.deviceId
    }

    /// Records that a paired phone connected, and picks up a new name or model.
    func touch(_ hello: HelloPayload) {
        guard let index = devices.firstIndex(where: { $0.id == hello.deviceId }) else { return }
        devices[index].lastSeen = .now
        devices[index].name = hello.deviceName
        devices[index].model = hello.model
        save()
    }

    func remove(_ deviceId: String) {
        Keychain.delete(account: deviceId)
        devices.removeAll { $0.id == deviceId }
        save()
    }

    private func save() {
        if let data = try? JSONEncoder().encode(devices) {
            UserDefaults.standard.set(data, forKey: Self.devicesKey)
        }
    }
}

/// Minimal Keychain wrapper for pairing keys.
enum Keychain {
    private static let service = "com.notifybridge.mac.pairing"

    enum KeychainError: LocalizedError {
        case status(OSStatus)
        var errorDescription: String? {
            if case .status(let s) = self {
                return "Keychain error \(s): \(SecCopyErrorMessageString(s, nil) as String? ?? "unknown")"
            }
            return nil
        }
    }

    static func save(_ data: Data, account: String) throws {
        delete(account: account)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData as String: data,
        ]
        let status = SecItemAdd(query as CFDictionary, nil)
        guard status == errSecSuccess else { throw KeychainError.status(status) }
    }

    static func load(account: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else { return nil }
        return result as? Data
    }

    static func delete(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
    }
}

extension Data {
    /// base64url without padding, for URLs.
    var base64URLEncoded: String {
        base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}
