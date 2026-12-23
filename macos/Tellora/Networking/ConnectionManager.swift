import Foundation
import Network
import Observation
import os

/// Runs the Mac's WebSocket server and manages the phone's connection:
/// `hello`, authentication (or first-time pairing), encryption, heartbeats,
/// and replacing a stale connection when the phone reconnects.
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

    private(set) var state: ConnectionState = .idle {
        didSet { if oldValue != state { checkNetworkMatch() } }
    }
    /// True when no phone is connected and this Mac is on none of the
    /// networks the phone was last on (its Wi-Fi or its hotspot).
    private(set) var networkMismatch = false
    /// True between start() and stop().
    private(set) var isRunning = false
    /// The authenticated phone's `hello`, present while connected.
    private(set) var phone: HelloPayload?
    private(set) var connectedSince: Date?
    private(set) var lastMessageAt: Date?
    private(set) var activity: [ActivityEntry] = []
    /// The connected phone's battery and network, from `device_status`.
    private(set) var phoneStatus: DeviceStatusPayload?
    /// True while the phone is ringing because of "Ring Phone".
    private(set) var phoneRinging = false

    let pairing: PairingStore
    let notifications: NotificationService
    let calls: CallService
    let clipboard: ClipboardService
    let files: FileTransferService
    let mirror = MirrorService()
    let remote = RemoteControlService()
    let usb = USBLink()
    let updater = PhoneAppUpdater()

    // MARK: Timing

    private let authTimeout: Duration = .seconds(8)
    private let pingInterval: Duration = .seconds(15)
    private let pongTimeout: TimeInterval = 10
    /// How often the heartbeat checks for a missing answer.
    private let heartbeatTick: Duration = .seconds(1)
    private let listenerRetryDelay: TimeInterval = 5
    /// After the Mac's network changes, the phone must answer within this.
    private let networkChangeTimeout: TimeInterval = 5
    /// How long a mismatch must last before the Mac says so: the phone may
    /// be joining the same network, or its hotspot may have a new range.
    private let mismatchDelay: Duration = .seconds(20)

    // MARK: Private

    /// One accepted connection and what it has proven so far.
    private final class Session {
        let connection: PhoneConnection
        let host: String
        let macNonce = SecureChannel.randomBytes(32)
        var task: Task<Void, Never>?
        var hello: HelloPayload?
        var channel: SecureChannel?
        /// When a ping went out that nothing from the phone has answered yet.
        /// Any frame received clears it, not only the pong.
        var awaitingPongSince: Date?

        init(_ connection: PhoneConnection) {
            self.connection = connection
            self.host = connection.remoteHost
        }
    }

    @ObservationIgnored private var listener: NWListener?
    @ObservationIgnored private var listenerRetryTask: Task<Void, Never>?
    /// The authenticated session.
    @ObservationIgnored private var current: Session?
    /// Every open session, including ones not yet authenticated.
    @ObservationIgnored private var sessions: [ObjectIdentifier: Session] = [:]
    @ObservationIgnored private let log = Logger(subsystem: "com.tellora.mac", category: "connection")
    @ObservationIgnored private let networkWatch = NetworkWatch()
    @ObservationIgnored private var mismatchTask: Task<Void, Never>?
    /// The phone's local networks ("10.38.84.0/24"), from its last `device_status`.
    @ObservationIgnored private var phoneNetworks: [String] =
        UserDefaults.standard.stringArray(forKey: "phoneNetworks") ?? []
    /// When the network delivered the message being handled ([MonoClock]); for latency measurement.
    @ObservationIgnored private(set) var lastReceivedAt = 0.0

    /// The app's one connection, shared with the app delegate (Finder "Send to Phone").
    static let shared: ConnectionManager = {
        let connection = ConnectionManager(pairing: PairingStore())
        // Start serving right away, even if launched at login or by a Finder service.
        connection.start()
        return connection
    }()

    init(pairing: PairingStore,
         notifications: NotificationService = NotificationService(),
         calls: CallService = CallService(),
         clipboard: ClipboardService = ClipboardService(),
         files: FileTransferService = FileTransferService()) {
        self.pairing = pairing
        self.notifications = notifications
        self.calls = calls
        self.clipboard = clipboard
        self.files = files
        files.connection = self
        notifications.connection = self
        calls.connection = self
        clipboard.connection = self
        mirror.attach(self)
        remote.attach(self)
        updater.connection = self
        files.onSendFinished = { [weak updater] transfer in updater?.sendFinished(transfer) }
        calls.onMissedCall = { [weak notifications] call in notifications?.showMissedCall(call) }
    }

    // MARK: - Control

    func start() {
        guard !isRunning else { return }
        isRunning = true
        networkWatch.onChange = { [weak self] in self?.networkChanged() }
        networkWatch.start()
        usb.start()
        startListener()
    }

    /// Tellora is quitting: tell the phone, so it reconnects to the next copy right away.
    func prepareForQuit() {
        for session in sessions.values { session.connection.closeGoingAway() }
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

    /// Unpairs a phone and drops its connection if it's connected.
    func forget(deviceId: String) {
        pairing.remove(deviceId)
        if let session = current, session.hello?.deviceId == deviceId {
            record("Removed \(session.hello?.deviceName ?? "the phone"); disconnected it.")
            session.connection.close()
        }
    }

    // MARK: - Listener

    private func startListener() {
        state = .starting
        do {
            let ws = NWProtocolWebSocket.Options()
            ws.autoReplyPing = true
            ws.maximumMessageSize = 16 * 1024 * 1024

            // No Nagle: input is many small messages, and batching them held some
            // back (95th percentile Mac → phone 62 ms with Nagle, 34 ms without).
            let tcp = NWProtocolTCP.Options()
            tcp.noDelay = true
            let parameters = NWParameters(tls: nil, tcp: tcp)
            parameters.defaultProtocolStack.applicationProtocols.insert(ws, at: 0)
            parameters.allowLocalEndpointReuse = true

            let listener = try NWListener(using: parameters, on: NWEndpoint.Port(rawValue: ProtocolInfo.port)!)
            // Announce the Mac on the local network (Bonjour), so the phone
            // finds it at once instead of trying every address: on a busy
            // 2.4 GHz network a scan can miss it. The TXT id lets the phone
            // pick its own computer when several run Tellora.
            listener.service = NWListener.Service(
                name: Host.current().localizedName ?? "Tellora",
                type: ProtocolInfo.bonjourType,
                txtRecord: NWTXTRecord(["id": MacIdentity.deviceId, "v": "1"])
            )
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
            reason = "Port \(ProtocolInfo.port) is in use. Is another copy of Tellora running?"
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
    /// authenticates, so port probes and stray clients can't knock out a
    /// working session; they time out instead.
    private func accept(_ nwConnection: NWConnection) {
        let session = Session(PhoneConnection(nwConnection))
        let key = ObjectIdentifier(session)
        sessions[key] = session
        session.task = Task {
            await runSession(session)
            sessions[key] = nil
        }
    }

    private func endAllSessions() {
        for session in sessions.values {
            session.task?.cancel()
            session.connection.close()
        }
        sessions.removeAll()
        current = nil
        phone = nil
        connectedSince = nil
        notifications.phoneDisconnected()
        calls.phoneDisconnected()
        clipboard.phoneDisconnected()
        files.phoneDisconnected()
    }

    private func runSession(_ session: Session) async {
        let host = session.host
        if current == nil { state = .handshaking(host: host) }
        log.info("Connection from \(host, privacy: .public)")

        let reason: String
        do {
            try await session.connection.start()
            var hello = HelloPayload.thisMac
            hello.nonce = session.macNonce.base64EncodedString()
            try await sendPlain(.hello, hello, to: session)

            try await withThrowingTaskGroup(of: Void.self) { group in
                group.addTask { try await self.receiveLoop(session) }
                group.addTask { try await self.heartbeatLoop(session) }
                // Closing the connection unblocks the receive loop so the group can finish.
                defer {
                    session.connection.close()
                    group.cancelAll()
                }
                try await group.next()
            }
            reason = "The phone disconnected."
        } catch {
            reason = Self.describe(error)
        }

        guard !Task.isCancelled, isRunning else { return }
        guard current === session else {
            // Never authenticated (a probe, a stray or unpaired client), or
            // replaced by a newer connection (becomeCurrent cleaned up after it).
            if session.channel != nil {
                log.info("Session with \(host, privacy: .public) replaced by a newer connection: \(reason, privacy: .public)")
                return
            }
            log.info("Connection from \(host, privacy: .public) closed before authenticating: \(reason, privacy: .public)")
            // Port probes never say hello; only report real phones that failed.
            if let hello = session.hello, session.channel == nil { record("\(hello.deviceName) couldn't connect: \(reason)") }
            if current == nil, listener != nil { state = .waitingForPhone }
            return
        }
        current = nil
        phone = nil
        connectedSince = nil
        phoneStatus = nil
        phoneRinging = false
        notifications.phoneDisconnected()
        calls.phoneDisconnected()
        clipboard.phoneDisconnected()
        files.phoneDisconnected()
        mirror.phoneDisconnected()
        remote.phoneDisconnected()
        record(reason)
        log.notice("Session with \(host, privacy: .public) ended: \(reason, privacy: .public)")
        if listener != nil { state = .waitingForPhone }
    }

    private func receiveLoop(_ session: Session) async throws {
        // Until authenticated: plain `hello` and `auth`, one at a time.
        while session.channel == nil {
            let (received, receivedAt) = try await session.connection.receive()
            lastReceivedAt = receivedAt
            // Binary frames are only valid after authentication.
            guard case .text(let text) = received else { throw ConnectionError.notAuthenticated }
            lastMessageAt = .now
            let message: IncomingMessage
            do {
                message = try MessageCodec.decode(text)
            } catch ProtocolError.unsupportedVersion(let v) {
                try await rejectVersion(v, session: session)
                return
            } catch {
                log.error("Ignoring message: \(error.localizedDescription, privacy: .public)")
                continue
            }
            try await handleBeforeAuth(message, from: session)
        }
        try await receiveAuthenticated(session)
    }

    private func rejectVersion(_ v: Int, session: Session) async throws {
        try? await sendPlain(.error, ErrorPayload(code: "unsupported_version",
                                                  message: "Mac supports protocol v\(ProtocolInfo.version)"),
                             to: session)
        throw ProtocolError.unsupportedVersion(v)
    }

    /// What the receive pump passes to the main thread, in the order it arrived.
    private enum Inbound: Sendable {
        case message(IncomingMessage, receivedAt: Double)
        /// File data or a clipboard image.
        case binary(header: Data, payload: Data)
        /// Video went straight to the decoder; this only says the phone is alive.
        case alive
        case unsupportedVersion(Int)
        case ignored(String)
    }

    /// After authentication. Frames are received and decrypted off the main
    /// thread, in arrival order (that is the sequence order the decryption
    /// checks; only this pump opens frames from now on). Video goes straight
    /// to the decoder; everything else comes back here, in order.
    private func receiveAuthenticated(_ session: Session) async throws {
        guard let channel = session.channel else { throw ConnectionError.notAuthenticated }
        for try await item in Self.receivePump(session.connection, channel: channel, video: mirror.sink) {
            // Anything from the phone proves it's alive. During a long send our
            // ping can sit behind file data, but the phone's acks keep arriving.
            session.awaitingPongSince = nil
            switch item {
            case .message(let message, let receivedAt):
                lastMessageAt = .now
                lastReceivedAt = receivedAt
                try await handleAuthenticated(message, from: session)
            case .binary(let header, let payload):
                lastMessageAt = .now
                if !clipboard.handleBinary(header: header, payload: payload) {
                    files.handleBinary(header: header, payload: payload)
                }
            case .alive:
                lastMessageAt = .now
            case .unsupportedVersion(let v):
                try await rejectVersion(v, session: session)
            case .ignored(let reason):
                log.error("Ignoring message: \(reason, privacy: .public)")
            }
        }
    }

    private nonisolated static func receivePump(_ connection: PhoneConnection, channel: SecureChannel,
                                                video: MirrorFrameSink) -> AsyncThrowingStream<Inbound, Error> {
        AsyncThrowingStream { continuation in
            let task = Task.detached(priority: .userInitiated) {
                var lastAlive = 0.0
                do {
                    while !Task.isCancelled {
                        let (frame, receivedAt) = try await connection.receive()
                        switch frame {
                        case .text(let text):
                            let message: IncomingMessage
                            do {
                                message = try MessageCodec.decode(text)
                            } catch ProtocolError.unsupportedVersion(let v) {
                                continuation.yield(.unsupportedVersion(v))
                                continue
                            } catch {
                                continuation.yield(.ignored(error.localizedDescription))
                                continue
                            }
                            // After authentication only sealed messages are accepted.
                            guard case .sealed(let sealed, _) = message else { throw ConnectionError.unsealedAfterAuth }
                            let inner = try MessageCodec.decode(try channel.open(sealed))
                            continuation.yield(.message(inner, receivedAt: receivedAt))
                        case .binary(let data):
                            let handled = MonoClock.now()
                            let opened = try BinaryFrame.open(data, with: channel)
                            let times = ArrivalTimes(received: receivedAt, handled: handled, decrypted: MonoClock.now())
                            if video.take(header: opened.header, payload: opened.payload, times: times) {
                                if receivedAt - lastAlive > 0.5 {
                                    lastAlive = receivedAt
                                    continuation.yield(.alive)
                                }
                            } else {
                                continuation.yield(.binary(header: opened.header, payload: opened.payload))
                            }
                        }
                    }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    /// `hello` then `auth`. Anything else before authentication closes the connection.
    private func handleBeforeAuth(_ message: IncomingMessage, from session: Session) async throws {
        switch message {
        case .hello(let hello, _):
            guard hello.platform == "android" else {
                try? await sendPlain(.error, ErrorPayload(code: "not_a_phone",
                                                          message: "Only the Android app can connect to the Mac"),
                                     to: session)
                throw ConnectionError.notAPhone(hello.platform)
            }
            guard let nonce = Data(base64Encoded: hello.nonce), nonce.count == 32 else {
                throw ProtocolError.malformed("hello without a valid nonce")
            }
            session.hello = hello

        case .auth(let auth, _):
            guard let hello = session.hello, hello.deviceId == auth.deviceId,
                  let phoneNonce = Data(base64Encoded: hello.nonce),
                  let proof = Data(base64Encoded: auth.proof) else {
                throw ProtocolError.malformed("auth before hello")
            }

            let key: Data
            switch auth.mode {
            case "pair":
                guard let secret = pairing.activePairingSecret else {
                    try? await sendPlain(.error, ErrorPayload(code: "not_pairing",
                                                              message: "The QR code expired or was already used. Show a new one on the Mac."),
                                         to: session)
                    throw ConnectionError.authFailed("pairing attempt without an active QR code")
                }
                key = secret
            default:
                guard let stored = pairing.key(for: auth.deviceId) else {
                    try? await sendPlain(.error, ErrorPayload(code: "not_paired",
                                                              message: "This phone isn't paired with this Mac."),
                                         to: session)
                    throw ConnectionError.authFailed("\(hello.deviceName) isn't paired")
                }
                key = stored
            }

            guard SecureChannel.verify(proof: proof, key: key, label: "nb-auth-phone",
                                       nonceA: session.macNonce, nonceB: phoneNonce,
                                       deviceId: auth.deviceId) else {
                try? await sendPlain(.error, ErrorPayload(code: "auth_failed", message: "Authentication failed."),
                                     to: session)
                throw ConnectionError.authFailed("wrong key from \(hello.deviceName)")
            }

            if auth.mode == "pair" {
                try pairing.completePairing(hello: hello, key: key)
                record("Paired with \(hello.deviceName).")
            } else {
                pairing.touch(hello)
            }

            let macProof = SecureChannel.proof(key: key, label: "nb-auth-mac",
                                               nonceA: phoneNonce, nonceB: session.macNonce,
                                               deviceId: MacIdentity.deviceId)
            try await sendPlain(.authOk, AuthOkPayload(proof: macProof.base64EncodedString()), to: session)
            session.channel = SecureChannel(key: key, macNonce: session.macNonce, phoneNonce: phoneNonce, role: .mac)
            becomeCurrent(session, hello: hello)

        case .error(let error, _):
            record("Phone reported an error: \(error.message) (\(error.code)).")

        default:
            throw ConnectionError.notAuthenticated
        }
    }

    private func becomeCurrent(_ session: Session, hello: HelloPayload) {
        // The newest authenticated connection wins; close the one it replaces.
        if let old = current, old !== session {
            current = nil
            old.connection.close()
            // The old session won't report its end (it's no longer current),
            // so pause its transfers here; phoneConnected() below resumes them.
            files.phoneDisconnected()
            log.notice("Replacing the session with \(old.host, privacy: .public)")
        }
        current = session
        phone = hello
        connectedSince = .now
        state = .connected(host: session.host)
        clipboard.phoneConnected()
        files.phoneConnected()
        remote.phoneConnected(hello)
        record("Connected to \(hello.deviceName) at \(session.host) (encrypted).")
        if let updated = updater.phoneConnected(hello) { record(updated) }
        log.notice("Authenticated \(hello.deviceName, privacy: .public) (\(hello.model, privacy: .public))")
    }

    private func handleAuthenticated(_ message: IncomingMessage, from session: Session) async throws {
        switch message {
        case .ping(let header):
            try await sendSealed(.pong, EmptyPayload(), re: header.id, to: session)
        case .pong:
            session.awaitingPongSince = nil
        case .error(let error, _):
            record("Phone reported an error: \(error.message) (\(error.code)).")
        case .other(let header, let raw):
            if header.type == "device_status" {
                phoneStatus = try? MessageCodec.payload(DeviceStatusPayload.self, from: raw)
                if let networks = phoneStatus?.localNetworks, !networks.isEmpty, networks != phoneNetworks {
                    phoneNetworks = networks
                    UserDefaults.standard.set(networks, forKey: "phoneNetworks")
                }
                notifications.phoneStatusChanged(phoneStatus, phoneName: phone?.deviceName ?? "Your phone")
            } else if header.type == FindPhoneMessage.state {
                phoneRinging = (try? MessageCodec.payload(FindPhoneStatePayload.self, from: raw))?.ringing ?? false
            } else if !notifications.handle(type: header.type, raw: raw),
               !calls.handle(type: header.type, raw: raw),
               !clipboard.handle(type: header.type, raw: raw),
               !files.handle(type: header.type, raw: raw),
               !mirror.handle(type: header.type, raw: raw),
               !remote.handle(type: header.type, raw: raw),
               !updater.handle(type: header.type, raw: raw) {
                log.info("Unhandled message type \(header.type, privacy: .public)")
            }
        default:
            log.info("Ignoring unexpected message after authentication")
        }
    }

    private func heartbeatLoop(_ session: Session) async throws {
        try await Task.sleep(for: authTimeout)
        guard session.channel != nil else { throw ConnectionError.authTimedOut }

        // Liveness runs on its own clock and never waits for a send to finish:
        // with the socket buffer full of file data for a phone that has gone,
        // a send can stall indefinitely. Ping every 15 s; dead if nothing at
        // all arrives within 10 s of a ping.
        var nextPing = ContinuousClock.now + pingInterval
        while true {
            try await Task.sleep(for: heartbeatTick)
            guard current === session else { throw ConnectionError.replaced }
            if let since = session.awaitingPongSince, Date.now.timeIntervalSince(since) > pongTimeout {
                throw ConnectionError.heartbeatTimedOut
            }
            guard ContinuousClock.now >= nextPing else { continue }
            nextPing = .now + pingInterval
            session.awaitingPongSince = session.awaitingPongSince ?? .now
            // Not awaited, see above. A failed send ends the session through the receive loop.
            Task { try? await self.sendSealed(.ping, EmptyPayload(), to: session) }
        }
    }

    // MARK: - Network changes

    private func networkChanged() {
        // The Mac joined or left a network: the connection may be dead
        // without either side being told. Check now instead of at the next
        // heartbeat; the heartbeat ends the session if nothing comes back.
        if let session = current, session.channel != nil {
            let deadline = Date.now.addingTimeInterval(networkChangeTimeout - pongTimeout)
            session.awaitingPongSince = min(session.awaitingPongSince ?? deadline, deadline)
            Task { try? await self.sendSealed(.ping, EmptyPayload(), to: session) }
        }
        checkNetworkMatch()
    }

    /// Updates [networkMismatch], after [mismatchDelay] when it becomes true.
    private func checkNetworkMatch() {
        guard isMismatched() else {
            mismatchTask?.cancel()
            mismatchTask = nil
            networkMismatch = false
            return
        }
        // Already shown, or already counting down: further network events
        // (an IPv6 address arriving, say) mustn't restart the countdown.
        guard !networkMismatch, mismatchTask == nil else { return }
        mismatchTask = Task { [weak self] in
            try? await Task.sleep(for: self?.mismatchDelay ?? .seconds(20))
            guard let self, !Task.isCancelled else { return }
            self.mismatchTask = nil
            guard self.isMismatched() else { return }
            self.networkMismatch = true
            self.record("The phone isn't on this Mac's network.")
            self.log.notice("The phone isn't on this Mac's network")
            self.notifications.showBanner(
                title: "Your phone isn't on this Mac's Wi-Fi",
                body: "Join the same Wi-Fi as the phone, or the phone's hotspot."
            )
        }
    }

    private func isMismatched() -> Bool {
        guard isRunning, current == nil, !state.isConnected, !phoneNetworks.isEmpty else { return false }
        let mine = NetworkWatch.localAddresses()
        // No network at all is a different problem; the Wi-Fi icon shows it.
        guard !mine.isEmpty else { return false }
        return !mine.contains { address in phoneNetworks.contains { NetworkWatch.contains($0, address) } }
    }

    // MARK: - Sending

    private func sendPlain<P: Codable & Sendable>(_ type: MessageType, _ payload: P, re: String? = nil,
                                                   to session: Session) async throws {
        try await session.connection.send(MessageCodec.encode(Envelope(type: type, payload: payload, re: re)))
    }

    private func sendSealed<P: Codable & Sendable>(_ type: MessageType, _ payload: P, re: String? = nil,
                                                    to session: Session) async throws {
        try await sendSealed(typeName: type.rawValue, payload, re: re, to: session)
    }

    /// Seals and hands the frame to the connection without suspending in
    /// between, so sequence numbers always go out in order.
    private func sendSealed<P: Codable & Sendable>(typeName: String, _ payload: P, re: String? = nil,
                                                    to session: Session) async throws {
        guard let channel = session.channel else { throw ConnectionError.notAuthenticated }
        let inner = try MessageCodec.encode(Envelope(typeName: typeName, payload: payload, re: re))
        let outer = try MessageCodec.encode(Envelope(type: .sealed, payload: try channel.seal(inner)))
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            session.connection.enqueue(outer) { error in
                if let error { cont.resume(throwing: error) } else { cont.resume() }
            }
        }
    }

    /// Sends an encrypted binary frame (file data) to the connected phone.
    /// Completes when the frame has been handed to the network, which paces the sender.
    func sendBinaryToPhone(header: Data, payload: Data) async throws {
        guard let session = current, let channel = session.channel else { throw ConnectionError.notConnected }
        let frame = try BinaryFrame.seal(header: header, payload: payload, with: channel)
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            session.connection.enqueue(frame, binary: true) { error in
                if let error { cont.resume(throwing: error) } else { cont.resume() }
            }
        }
    }

    /// Makes the phone ring loudly (even on silent) so you can find it, or stops it.
    func ringPhone(_ ring: Bool) {
        Task {
            do {
                try await sendToPhone(FindPhoneMessage.ring, FindPhoneRingPayload(ring: ring))
                phoneRinging = ring
            } catch {
                record("Couldn't reach the phone: \(error.localizedDescription)")
            }
        }
    }

    /// Seals and queues a message right away, without waiting for it to go out
    /// (remote-control input: one after another, in order, never held up).
    /// A failed send ends the session through the receive loop.
    func sendToPhoneNow<P: Codable & Sendable>(_ type: String, _ payload: P) {
        guard let session = current, let channel = session.channel,
              let inner = try? MessageCodec.encode(Envelope(typeName: type, payload: payload)),
              let outer = try? MessageCodec.encode(Envelope(type: .sealed, payload: try channel.seal(inner))) else { return }
        session.connection.enqueue(outer) { _ in }
    }

    /// Sends a feature message to the connected phone.
    func sendToPhone<P: Codable & Sendable>(_ type: String, _ payload: P) async throws {
        guard let session = current else { throw ConnectionError.notConnected }
        try await sendSealed(typeName: type, payload, to: session)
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

nonisolated enum ConnectionError: LocalizedError {
    case authTimedOut
    case authFailed(String)
    case notAuthenticated
    case unsealedAfterAuth
    case heartbeatTimedOut
    case notAPhone(String)
    case replaced
    case notConnected

    var errorDescription: String? {
        switch self {
        case .authTimedOut: "The phone connected but didn't authenticate in time."
        case .authFailed(let detail): "Authentication failed: \(detail)."
        case .notAuthenticated: "The phone sent a message before authenticating."
        case .unsealedAfterAuth: "The phone sent an unencrypted message after authenticating."
        case .heartbeatTimedOut: "The phone stopped responding."
        case .notAPhone(let platform): "A \(platform) client tried to connect as the phone."
        case .replaced: "A newer connection from the phone replaced this one."
        case .notConnected: "The phone isn't connected."
        }
    }
}

extension HelloPayload {
    /// This Mac's hello, without a nonce (each connection sets its own).
    /// Computed once: `Host.current()` can be slow.
    static let thisMac: HelloPayload = {
        HelloPayload(
            deviceId: MacIdentity.deviceId,
            deviceName: Host.current().localizedName ?? "Mac",
            model: hardwareModel() ?? "Mac",
            platform: "macos",
            appVersion: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "dev",
            capabilities: [ClipboardImage.capability],
            nonce: ""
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
