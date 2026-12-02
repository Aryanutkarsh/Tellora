import Foundation
import Network
import Observation
import os

/// Runs the Mac's WebSocket server and manages the phone's connection:
/// the `hello` handshake, heartbeats, and replacing a stale connection when
/// the phone reconnects. Views observe `state`.
///
/// The Mac is the server because the phone's hotspot firewall blocks
/// connections from hotspot clients to the phone, but allows the phone to
/// connect to them.
@Observable
final class ConnectionManager {

    struct ActivityEntry: Identifiable {
        let id = UUID()
        let date: Date
        let text: String
    }

    // MARK: Observed state

    private(set) var state: ConnectionState = .idle
    /// True between start() and stop().
    private(set) var isRunning = false
    /// The phone's `hello`, present while connected.
    private(set) var phone: HelloPayload?
    private(set) var connectedSince: Date?
    private(set) var lastMessageAt: Date?
    private(set) var activity: [ActivityEntry] = []

    // MARK: Timing

    private let handshakeTimeout: Duration = .seconds(8)
    private let pingInterval: Duration = .seconds(15)
    private let pongTimeout: TimeInterval = 10
    private let listenerRetryDelay: TimeInterval = 5

    // MARK: Private

    @ObservationIgnored private var listener: NWListener?
    @ObservationIgnored private var listenerRetryTask: Task<Void, Never>?
    /// The connection whose phone completed the handshake.
    @ObservationIgnored private var current: PhoneConnection?
    /// Every open connection, including ones still handshaking.
    @ObservationIgnored private var sessions: [ObjectIdentifier: (connection: PhoneConnection, task: Task<Void, Never>)] = [:]
    @ObservationIgnored private var awaitingPongSince: Date?
    @ObservationIgnored private let log = Logger(subsystem: "com.notifybridge.mac", category: "connection")

    // MARK: - Control

    func start() {
        guard !isRunning else { return }
        isRunning = true
        startListener()
    }

    func stop() {
        isRunning = false
        listenerRetryTask?.cancel()
        listenerRetryTask = nil
        listener?.cancel()
        listener = nil
        endAllSessions()
        state = .idle
    }

    func restart() {
        stop()
        start()
    }

    // MARK: - Listener

    private func startListener() {
        state = .starting
        do {
            let ws = NWProtocolWebSocket.Options()
            ws.autoReplyPing = true
            ws.maximumMessageSize = 16 * 1024 * 1024

            let parameters = NWParameters.tcp
            parameters.defaultProtocolStack.applicationProtocols.insert(ws, at: 0)
            parameters.allowLocalEndpointReuse = true

            let listener = try NWListener(using: parameters, on: NWEndpoint.Port(rawValue: ProtocolInfo.port)!)
            listener.stateUpdateHandler = { [weak self] state in
                MainActor.assumeIsolated { self?.listenerStateChanged(state) }
            }
            listener.newConnectionHandler = { [weak self] connection in
                MainActor.assumeIsolated { self?.accept(connection) }
            }
            listener.start(queue: .main)
            self.listener = listener
        } catch {
            listenerFailed(error)
        }
    }

    private func listenerStateChanged(_ newState: NWListener.State) {
        switch newState {
        case .ready:
            log.notice("Listening on port \(ProtocolInfo.port)")
            record("Waiting for the phone on port \(ProtocolInfo.port).")
            if current == nil { state = .waitingForPhone }
        case .failed(let error), .waiting(let error):
            listenerFailed(error)
        default:
            break
        }
    }

    private func listenerFailed(_ error: Error) {
        listener?.cancel()
        listener = nil
        guard isRunning else { return }

        let reason: String
        if case NWError.posix(.EADDRINUSE) = error {
            reason = "Port \(ProtocolInfo.port) is in use. Is another copy of NotifyBridge running?"
        } else {
            reason = "Couldn't start the server: \(error.localizedDescription)"
        }
        log.error("\(reason, privacy: .public)")
        record(reason)
        let retryAt = Date.now + listenerRetryDelay
        state = .failed(reason: reason, retryAt: retryAt)

        listenerRetryTask = Task { [weak self, listenerRetryDelay] in
            try? await Task.sleep(for: .seconds(listenerRetryDelay))
            guard let self, !Task.isCancelled, self.isRunning, self.listener == nil else { return }
            self.startListener()
        }
    }

    // MARK: - Sessions

    /// A connection arrived. It doesn't replace the current phone until it
    /// completes the handshake, so port probes and stray clients can't knock
    /// out a working session; they time out instead.
    private func accept(_ nwConnection: NWConnection) {
        let connection = PhoneConnection(nwConnection)
        let key = ObjectIdentifier(connection)
        let task = Task {
            await runSession(connection)
            sessions[key] = nil
        }
        sessions[key] = (connection, task)
    }

    private func endAllSessions() {
        for session in sessions.values {
            session.task.cancel()
            session.connection.close()
        }
        sessions.removeAll()
        current = nil
        phone = nil
        connectedSince = nil
        awaitingPongSince = nil
    }

    private func runSession(_ connection: PhoneConnection) async {
        let host = connection.remoteHost
        if current == nil { state = .handshaking(host: host) }
        log.info("Connection from \(host, privacy: .public)")

        let reason: String
        do {
            try await connection.start()
            try await send(.hello, HelloPayload.thisMac, via: connection)
            try await withThrowingTaskGroup(of: Void.self) { group in
                group.addTask { try await self.receiveLoop(connection, host: host) }
                group.addTask { try await self.heartbeatLoop(connection) }
                // Closing the connection unblocks the receive loop so the group can finish.
                defer {
                    connection.close()
                    group.cancelAll()
                }
                try await group.next()
            }
            reason = "The phone disconnected."
        } catch {
            reason = Self.describe(error)
        }

        guard !Task.isCancelled, isRunning else { return }
        guard current === connection else {
            // Never became the phone (a probe, a stray client, or replaced by
            // a newer connection).
            log.info("Connection from \(host, privacy: .public) closed before the handshake: \(reason, privacy: .public)")
            if current == nil, listener != nil { state = .waitingForPhone }
            return
        }
        current = nil
        phone = nil
        connectedSince = nil
        awaitingPongSince = nil
        record(reason)
        log.notice("Session with \(host, privacy: .public) ended: \(reason, privacy: .public)")
        if listener != nil { state = .waitingForPhone }
    }

    private func receiveLoop(_ connection: PhoneConnection, host: String) async throws {
        while true {
            let text = try await connection.receive()
            lastMessageAt = .now

            let message: IncomingMessage
            do {
                message = try MessageCodec.decode(text)
            } catch ProtocolError.unsupportedVersion(let v) {
                try? await send(.error, ErrorPayload(code: "unsupported_version",
                                                     message: "Mac supports protocol v\(ProtocolInfo.version)"),
                                via: connection)
                throw ProtocolError.unsupportedVersion(v)
            } catch {
                log.error("Ignoring message: \(error.localizedDescription, privacy: .public)")
                try? await send(.error, ErrorPayload(code: "bad_message", message: "Not a valid envelope"),
                                via: connection)
                continue
            }

            switch message {
            case .hello(let hello, _):
                guard hello.platform == "android" else {
                    try? await send(.error, ErrorPayload(code: "not_a_phone",
                                                         message: "Only the Android app can connect to the Mac"),
                                    via: connection)
                    throw ConnectionError.notAPhone(hello.platform)
                }
                // The newest phone connection wins; close the one it replaces.
                if let old = current, old !== connection {
                    current = nil
                    old.close()
                }
                current = connection
                awaitingPongSince = nil
                phone = hello
                connectedSince = .now
                state = .connected(host: host)
                record("Connected to \(hello.deviceName) at \(host).")
                log.notice("Connected to \(hello.deviceName, privacy: .public) (\(hello.model, privacy: .public))")
            case .ping(let header):
                try await send(.pong, EmptyPayload(), re: header.id, via: connection)
            case .pong:
                if current === connection { awaitingPongSince = nil }
            case .error(let error, _):
                record("Phone reported an error: \(error.message) (\(error.code)).")
            case .unknown(let header):
                log.info("Unhandled message type \(header.type, privacy: .public)")
            }
        }
    }

    private func heartbeatLoop(_ connection: PhoneConnection) async throws {
        try await Task.sleep(for: handshakeTimeout)
        guard current === connection else { throw ConnectionError.handshakeTimedOut }

        while true {
            try await Task.sleep(for: pingInterval)
            guard current === connection else { throw ConnectionError.replaced }
            if let since = awaitingPongSince, Date.now.timeIntervalSince(since) > pongTimeout {
                throw ConnectionError.heartbeatTimedOut
            }
            awaitingPongSince = awaitingPongSince ?? .now
            try await send(.ping, EmptyPayload(), via: connection)
        }
    }

    private func send<P: Codable & Sendable>(_ type: MessageType, _ payload: P, re: String? = nil,
                                              via connection: PhoneConnection) async throws {
        try await connection.send(MessageCodec.encode(Envelope(type: type, payload: payload, re: re)))
    }

    // MARK: - Helpers

    private func record(_ text: String) {
        activity.append(ActivityEntry(date: .now, text: text))
        if activity.count > 50 { activity.removeFirst(activity.count - 50) }
    }

    private static func describe(_ error: Error) -> String {
        if let nwError = error as? NWError, case .posix(let code) = nwError {
            switch code {
            case .ECONNRESET, .ENOTCONN, .EPIPE, .ECANCELED: return "The phone disconnected."
            case .ETIMEDOUT: return "The connection to the phone timed out."
            default: break
            }
        }
        return error.localizedDescription
    }
}

enum ConnectionError: LocalizedError {
    case handshakeTimedOut
    case heartbeatTimedOut
    case notAPhone(String)
    case replaced

    var errorDescription: String? {
        switch self {
        case .handshakeTimedOut: "The phone connected but didn't say hello. Update the Android app."
        case .heartbeatTimedOut: "The phone stopped responding."
        case .notAPhone(let platform): "A \(platform) client tried to connect as the phone."
        case .replaced: "A newer connection from the phone replaced this one."
        }
    }
}

extension HelloPayload {
    /// Computed once: `Host.current()` can be slow.
    static let thisMac: HelloPayload = {
        HelloPayload(
            deviceName: Host.current().localizedName ?? "Mac",
            model: hardwareModel() ?? "Mac",
            platform: "macos",
            appVersion: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "dev",
            capabilities: []
        )
    }()

    private static func hardwareModel() -> String? {
        var size = 0
        guard sysctlbyname("hw.model", nil, &size, nil, 0) == 0, size > 0 else { return nil }
        var buffer = [CChar](repeating: 0, count: size)
        guard sysctlbyname("hw.model", &buffer, &size, nil, 0) == 0 else { return nil }
        return String(cString: buffer)
    }
}
