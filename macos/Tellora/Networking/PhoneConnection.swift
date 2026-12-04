import Foundation
import Network

/// One WebSocket connection from the phone, accepted by the Mac's listener.
/// Knows nothing about the protocol: it only moves text frames.
nonisolated final class PhoneConnection: Sendable {
    let connection: NWConnection
    /// The phone's address, e.g. "10.63.122.38".
    let remoteHost: String

    init(_ connection: NWConnection) {
        self.connection = connection
        if case .hostPort(let host, _) = connection.endpoint {
            // Drop any interface scope suffix such as "%en0".
            remoteHost = "\(host)".split(separator: "%").first.map(String.init) ?? "\(host)"
        } else {
            remoteHost = "\(connection.endpoint)"
        }
    }

    /// Starts the connection and waits until the WebSocket handshake is done.
    func start() async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            let once = OneShot()
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    if once.fire() { cont.resume() }
                case .failed(let error), .waiting(let error):
                    if once.fire() { cont.resume(throwing: error) }
                case .cancelled:
                    if once.fire() { cont.resume(throwing: PhoneConnectionError.closed) }
                default:
                    break
                }
            }
            connection.start(queue: .global(qos: .userInitiated))
        }
    }

    func send(_ text: String) async throws {
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            enqueue(text) { error in
                if let error { cont.resume(throwing: error) } else { cont.resume() }
            }
        }
    }

    /// Hands a frame to the connection right away. Frames go out in the
    /// order they're enqueued, which sealed messages depend on.
    func enqueue(_ text: String, completion: @escaping @Sendable (Error?) -> Void) {
        enqueue(Data(text.utf8), binary: false, completion: completion)
    }

    func enqueue(_ data: Data, binary: Bool, completion: @escaping @Sendable (Error?) -> Void) {
        let metadata = NWProtocolWebSocket.Metadata(opcode: binary ? .binary : .text)
        let context = NWConnection.ContentContext(identifier: binary ? "binary" : "text", metadata: [metadata])
        connection.send(content: data, contentContext: context, isComplete: true,
                        completion: .contentProcessed { error in completion(error) })
    }

    enum Frame: Sendable {
        case text(String)
        case binary(Data)
    }

    /// Waits for the next text or binary frame; `at` is when the network
    /// delivered it ([MonoClock]). Throws when the connection closes or fails.
    func receive() async throws -> (frame: Frame, at: Double) {
        while true {
            let (data, opcode, at) = try await receiveFrame()
            switch opcode {
            case .text:
                return (.text(String(decoding: data, as: UTF8.self)), at)
            case .binary:
                return (.binary(data), at)
            case .close:
                throw PhoneConnectionError.closed
            default:
                continue  // ping/pong are answered by the WebSocket layer
            }
        }
    }

    private func receiveFrame() async throws -> (Data, NWProtocolWebSocket.Opcode, Double) {
        try await withCheckedThrowingContinuation { cont in
            connection.receiveMessage { content, context, _, error in
                if let error {
                    cont.resume(throwing: error)
                    return
                }
                guard let metadata = context?.protocolMetadata(definition: NWProtocolWebSocket.definition)
                        as? NWProtocolWebSocket.Metadata else {
                    cont.resume(throwing: PhoneConnectionError.closed)
                    return
                }
                cont.resume(returning: (content ?? Data(), metadata.opcode, MonoClock.now()))
            }
        }
    }

    func close() {
        connection.cancel()
    }

    /// Says goodbye with a WebSocket close frame ("going away"), then closes.
    /// The phone reconnects at once instead of waiting for its silence timeout.
    func closeGoingAway() {
        let metadata = NWProtocolWebSocket.Metadata(opcode: .close)
        metadata.closeCode = .protocolCode(.goingAway)
        let context = NWConnection.ContentContext(identifier: "close", metadata: [metadata])
        connection.send(content: nil, contentContext: context, isComplete: true,
                        completion: .contentProcessed { [connection] _ in connection.cancel() })
    }
}

nonisolated enum PhoneConnectionError: LocalizedError {
    case closed

    var errorDescription: String? { "The phone closed the connection." }
}

/// Lets several callbacks race while making sure only the first one wins.
nonisolated final class OneShot: @unchecked Sendable {
    private let lock = NSLock()
    private var fired = false

    func fire() -> Bool {
        lock.lock(); defer { lock.unlock() }
        if fired { return false }
        fired = true
        return true
    }
}
