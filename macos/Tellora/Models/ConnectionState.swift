import Foundation

/// The Mac's side of the connection. The Mac runs the server; the phone
/// finds it on the hotspot and connects.
enum ConnectionState: Equatable {
    /// Server not running (user pressed Stop, or not started).
    case idle
    /// Opening the listening port.
    case starting
    /// Listening; no phone connected.
    case waitingForPhone
    /// A phone connected; waiting for its `hello`.
    case handshaking(host: String)
    /// `hello` received; the phone is talking protocol v1.
    case connected(host: String)
    /// The server couldn't start; it tries again at `retryAt`.
    case failed(reason: String, retryAt: Date)

    /// Connected over the USB cable (`adb reverse` arrives from this Mac itself).
    var isUSB: Bool {
        guard case .connected(let host) = self else { return false }
        return ["127.0.0.1", "::1", "localhost"].contains(host)
    }

    var isConnected: Bool {
        if case .connected = self { return true }
        return false
    }

    var isInProgress: Bool {
        switch self {
        case .starting, .waitingForPhone, .handshaking: return true
        default: return false
        }
    }

    var title: String {
        switch self {
        case .idle: "Stopped"
        case .starting: "Starting…"
        case .waitingForPhone: "Waiting for phone"
        case .handshaking: "Handshaking…"
        case .connected: "Connected"
        case .failed: "Not available"
        }
    }

    var host: String? {
        switch self {
        case .handshaking(let h), .connected(let h): h
        default: nil
        }
    }
}
