import AppKit
import CryptoKit
import Network
import Observation
import UniformTypeIdentifiers
import os

// MARK: - Wire payloads (see PROTOCOL.md, "File transfer")

nonisolated struct FileOfferPayload: Codable, Sendable {
    let transferId: String
    let name: String
    let size: Int64
    let mimeType: String
    /// "app_update" for a phone app update (see PhoneAppUpdater); absent for ordinary files.
    var purpose: String? = nil
}

nonisolated struct FileAcceptPayload: Codable, Sendable {
    let transferId: String
    /// Bytes the receiver already has; the sender resumes from here.
    let offset: Int64
}

nonisolated struct FileProgressPayload: Codable, Sendable {
    let transferId: String
    let received: Int64
}

nonisolated struct FileCompletePayload: Codable, Sendable {
    let transferId: String
    /// Hex SHA-256 of the whole file.
    let sha256: String
}

nonisolated struct FileDonePayload: Codable, Sendable {
    let transferId: String
    let ok: Bool
    let message: String?
}

nonisolated struct FileCancelPayload: Codable, Sendable {
    let transferId: String
    let reason: String
}

nonisolated struct FileChunkHeader: Codable, Sendable {
    var type = "file_chunk"
    let transferId: String
    let offset: Int64
}

nonisolated enum FileMessage {
    static let offer = "file_offer"
    static let accept = "file_accept"
    static let progress = "file_progress"
    static let complete = "file_complete"
    static let done = "file_done"
    static let cancel = "file_cancel"
}

/// File transfer between the Mac and the phone, over the encrypted connection.
///
/// One outgoing transfer at a time: offer → accept(offset) → chunks (at most
/// `window` bytes unacknowledged) → complete(sha256) → done. Interrupted
/// transfers resume from the receiver's offset after reconnecting.
@Observable
final class FileTransferService {

    struct Transfer: Identifiable {
        enum Direction { case toPhone, fromPhone }
        enum Status: Equatable {
            case queued, preparing, transferring, verifying, completed
            case waiting(String)       // paused, will resume
            case failed(String)
            case cancelled

            var isFinished: Bool {
                switch self {
                case .completed, .failed, .cancelled: true
                default: false
                }
            }
        }

        let id: String
        let direction: Direction
        let name: String
        let size: Int64
        let mimeType: String
        var transferred: Int64 = 0
        var status: Status
        let createdAt = Date()
        /// Outgoing: the file being sent. Incoming: where it was saved.
        var fileURL: URL?
        /// Bytes per second, smoothed.
        var speed: Double = 0
        /// Outgoing: "app_update" for a phone app update, else nil.
        var purpose: String? = nil

        var fraction: Double { size > 0 ? Double(transferred) / Double(size) : (status == .completed ? 1 : 0) }
    }

    /// Newest first.
    private(set) var transfers: [Transfer] = []

    @ObservationIgnored weak var connection: ConnectionManager?
    /// Called when a transfer to the phone completes, fails or is cancelled.
    @ObservationIgnored var onSendFinished: ((Transfer) -> Void)?
    @ObservationIgnored private let log = Logger(subsystem: "com.tellora.mac", category: "files")

    static let chunkSize = 256 * 1024
    static let window: Int64 = 4 * 1024 * 1024
    static let ackEvery: Int64 = 1024 * 1024

    // Outgoing state
    @ObservationIgnored private var queueTask: Task<Void, Never>?
    /// The queue runner stopped by the last disconnect. Its send may still be
    /// unwinding (a pending network send fails only once the old connection
    /// closes), so the next runner waits for it before starting.
    @ObservationIgnored private var stoppedQueueTask: Task<Void, Never>?
    @ObservationIgnored private var acked: [String: Int64] = [:]
    @ObservationIgnored private var acceptWaiters: [String: CheckedContinuation<Int64, Error>] = [:]
    @ObservationIgnored private var doneWaiters: [String: CheckedContinuation<Void, Error>] = [:]
    @ObservationIgnored private var hashes: [String: String] = [:]

    // Incoming state
    @ObservationIgnored private var incomingHandles: [String: FileHandle] = [:]
    @ObservationIgnored private var lastAckSent: [String: Int64] = [:]
    @ObservationIgnored private var speedSamples: [String: (date: Date, bytes: Int64)] = [:]

    enum TransferError: LocalizedError {
        case disconnected, rejected(String), cancelled
        var errorDescription: String? {
            switch self {
            case .disconnected: "The phone disconnected."
            case .rejected(let why): why
            case .cancelled: "Cancelled."
            }
        }
    }

    // MARK: - Connection lifecycle

    func phoneConnected() {
        // Interrupted outgoing transfers resume; the queue runner picks them up.
        for i in transfers.indices where transfers[i].direction == .toPhone {
            if case .waiting = transfers[i].status { transfers[i].status = .queued }
        }
        runQueue()
    }

    /// Called when the session ends, and also when a newer connection from
    /// the phone replaces it (the old connection is closed in both cases).
    func phoneDisconnected() {
        if let queueTask {
            queueTask.cancel()
            stoppedQueueTask = queueTask
        }
        queueTask = nil
        for (_, waiter) in acceptWaiters { waiter.resume(throwing: TransferError.disconnected) }
        for (_, waiter) in doneWaiters { waiter.resume(throwing: TransferError.disconnected) }
        acceptWaiters.removeAll()
        doneWaiters.removeAll()
        for (_, handle) in incomingHandles { try? handle.close() }
        incomingHandles.removeAll()
        for i in transfers.indices where !transfers[i].status.isFinished && transfers[i].status != .queued {
            // Partial data is kept; both sides resume after reconnecting.
            transfers[i].status = .waiting("Waiting for the phone to reconnect")
            transfers[i].speed = 0
        }
    }

    // MARK: - Sending (Mac → phone)

    /// Queues files to send. Folders are skipped.
    func send(_ urls: [URL]) {
        for url in urls {
            var isDirectory: ObjCBool = false
            guard FileManager.default.fileExists(atPath: url.path, isDirectory: &isDirectory), !isDirectory.boolValue,
                  let size = (try? FileManager.default.attributesOfItem(atPath: url.path)[.size] as? NSNumber)?.int64Value
            else { continue }
            let mime = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
            transfers.insert(Transfer(id: UUID().uuidString, direction: .toPhone, name: url.lastPathComponent,
                                      size: size, mimeType: mime, status: .queued, fileURL: url), at: 0)
        }
        runQueue()
    }

    /// Queues the phone app's installer for the phone, as a phone app update
    /// (see PhoneAppUpdater). Returns the transfer's id.
    func sendAppUpdate(_ url: URL, name: String) -> String? {
        guard let size = (try? FileManager.default.attributesOfItem(atPath: url.path)[.size] as? NSNumber)?.int64Value
        else { return nil }
        let id = UUID().uuidString
        transfers.insert(Transfer(id: id, direction: .toPhone, name: name, size: size,
                                  mimeType: "application/vnd.android.package-archive", status: .queued,
                                  fileURL: url, purpose: "app_update"), at: 0)
        runQueue()
        return id
    }

    private func runQueue() {
        guard queueTask == nil, connection?.state.isConnected == true else { return }
        let previous = stoppedQueueTask
        stoppedQueueTask = nil
        queueTask = Task { [weak self] in
            // Let an interrupted send finish unwinding first, so two attempts
            // at the same transfer never overlap.
            await previous?.value
            while let self, !Task.isCancelled,
                  let next = self.transfers.last(where: { $0.direction == .toPhone && $0.status == .queued }) {
                // Stop at a lost connection; phoneConnected() restarts the queue.
                guard await self.sendOne(next.id) else { break }
            }
            // A cancelled runner was already replaced by phoneDisconnected();
            // clearing queueTask here could drop the new runner.
            if !Task.isCancelled { self?.queueTask = nil }
        }
    }

    /// Sends one queued file. Returns false if the connection was lost, which
    /// leaves the transfer waiting to resume on the next session.
    @discardableResult
    private func sendOne(_ id: String) async -> Bool {
        guard let transfer = transfers.first(where: { $0.id == id }), let url = transfer.fileURL,
              let connection else { return false }
        var connectionLost = false
        do {
            // Hash first (off the main thread): the receiver checks it at the end.
            setStatus(id, .preparing)
            let sha: String
            if let cached = hashes[id] {
                sha = cached
            } else {
                sha = try await Task.detached { try Self.sha256(of: url) }.value
                hashes[id] = sha
            }
            try checkNotCancelled(id)

            // Offer, then wait for the phone's offset. An old phone app
            // without file transfer never answers, so give up after 20 s.
            // The timer is stopped once answered, so after a resume it can't
            // fire into a later offer of the same transfer.
            var acceptTimeout: Task<Void, Never>?
            defer { acceptTimeout?.cancel() }
            let offset = try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Int64, Error>) in
                acceptWaiters[id] = cont
                acceptTimeout = Task { [weak self] in
                    guard (try? await Task.sleep(for: .seconds(20))) != nil else { return }
                    self?.acceptWaiters.removeValue(forKey: id)?.resume(throwing: TransferError.rejected(
                        "The phone didn't answer. Make sure Tellora on the phone is up to date."))
                }
                Task {
                    do {
                        try await connection.sendToPhone(FileMessage.offer, FileOfferPayload(
                            transferId: id, name: transfer.name, size: transfer.size, mimeType: transfer.mimeType,
                            purpose: transfer.purpose))
                    } catch {
                        acceptWaiters.removeValue(forKey: id)?.resume(throwing: error)
                    }
                }
            }
            log.info("Sending \(transfer.name, privacy: .public) from \(offset)")
            setStatus(id, .transferring)
            acked[id] = offset

            // Stream chunks, keeping at most `window` bytes unacknowledged.
            let handle = try FileHandle(forReadingFrom: url)
            defer { try? handle.close() }
            try handle.seek(toOffset: UInt64(offset))
            var sent = offset
            while sent < transfer.size {
                while sent - (acked[id] ?? 0) >= Self.window {
                    try checkNotCancelled(id)
                    try await Task.sleep(for: .milliseconds(5))
                }
                try checkNotCancelled(id)
                guard let chunk = try handle.read(upToCount: Self.chunkSize), !chunk.isEmpty else { break }
                let header = try JSONEncoder().encode(FileChunkHeader(transferId: id, offset: sent))
                try await connection.sendBinaryToPhone(header: header, payload: chunk)
                sent += Int64(chunk.count)
                updateProgress(id, sent)
            }

            // Wait for the phone to verify and save it.
            setStatus(id, .verifying)
            try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
                doneWaiters[id] = cont
                Task {
                    do {
                        try await connection.sendToPhone(FileMessage.complete,
                                                         FileCompletePayload(transferId: id, sha256: sha))
                    } catch {
                        doneWaiters.removeValue(forKey: id)?.resume(throwing: error)
                    }
                }
            }
            setStatus(id, .completed)
            log.info("Sent \(transfer.name, privacy: .public)")
        } catch TransferError.disconnected {
            // phoneDisconnected() already marked it waiting.
            connectionLost = true
        } catch is CancellationError {
            // The queue was stopped (disconnect).
            connectionLost = true
        } catch TransferError.cancelled {
            setStatus(id, .cancelled)
        } catch let error where Self.isConnectionLoss(error) {
            // The connection dropped or was replaced under a pending send
            // (e.g. NWError 89, "Operation canceled"). Not a failure: the
            // phone keeps its partial file and we resume on the next session.
            connectionLost = true
            log.info("Send of \(transfer.name, privacy: .public) interrupted: \(error.localizedDescription, privacy: .public)")
            // If the queue was already stopped, phoneDisconnected() marked it
            // waiting and phoneConnected() may have re-queued it; leave that be.
            if !Task.isCancelled {
                setStatus(id, .waiting("Waiting for the phone to reconnect"))
                if let index = transfers.firstIndex(where: { $0.id == id }) { transfers[index].speed = 0 }
            }
        } catch {
            // Real failures: rejected, checksum mismatch, file unreadable, …
            setStatus(id, .failed(error.localizedDescription))
            log.error("Send failed: \(error.localizedDescription, privacy: .public)")
        }
        acked.removeValue(forKey: id)
        return !connectionLost
    }

    /// Errors that mean the connection went away, not that the transfer is bad.
    private static func isConnectionLoss(_ error: Error) -> Bool {
        error is NWError || error is PhoneConnectionError || error is ConnectionError
    }

    private func checkNotCancelled(_ id: String) throws {
        if transfers.first(where: { $0.id == id })?.status == .cancelled { throw TransferError.cancelled }
        if Task.isCancelled { throw CancellationError() }
    }

    // MARK: - Receiving (phone → Mac)

    func handle(type: String, raw: String) -> Bool {
        do {
            switch type {
            case FileMessage.offer:
                try receiveOffer(MessageCodec.payload(FileOfferPayload.self, from: raw))
            case FileMessage.accept:
                let accept = try MessageCodec.payload(FileAcceptPayload.self, from: raw)
                acceptWaiters.removeValue(forKey: accept.transferId)?.resume(returning: accept.offset)
            case FileMessage.progress:
                let progress = try MessageCodec.payload(FileProgressPayload.self, from: raw)
                acked[progress.transferId] = progress.received
            case FileMessage.complete:
                receiveComplete(try MessageCodec.payload(FileCompletePayload.self, from: raw))
            case FileMessage.done:
                let done = try MessageCodec.payload(FileDonePayload.self, from: raw)
                if done.ok {
                    doneWaiters.removeValue(forKey: done.transferId)?.resume()
                } else {
                    doneWaiters.removeValue(forKey: done.transferId)?
                        .resume(throwing: TransferError.rejected(done.message ?? "The phone couldn't save the file."))
                }
            case FileMessage.cancel:
                let cancel = try MessageCodec.payload(FileCancelPayload.self, from: raw)
                remoteCancelled(cancel.transferId, reason: cancel.reason)
            default:
                return false
            }
        } catch {
            log.error("Bad \(type, privacy: .public) message: \(error.localizedDescription, privacy: .public)")
        }
        return true
    }

    private func receiveOffer(_ offer: FileOfferPayload) throws {
        let part = Self.partialURL(offer.transferId)
        try FileManager.default.createDirectory(at: part.deletingLastPathComponent(), withIntermediateDirectories: true)
        if !FileManager.default.fileExists(atPath: part.path) {
            FileManager.default.createFile(atPath: part.path, contents: nil)
        }
        let have = (try? FileManager.default.attributesOfItem(atPath: part.path)[.size] as? NSNumber)?.int64Value ?? 0
        let handle = try FileHandle(forWritingTo: part)
        try handle.seekToEnd()
        incomingHandles[offer.transferId]?.closeFile()
        incomingHandles[offer.transferId] = handle
        lastAckSent[offer.transferId] = have

        if let index = transfers.firstIndex(where: { $0.id == offer.transferId }) {
            transfers[index].status = .transferring       // resuming
            transfers[index].transferred = have
        } else {
            transfers.insert(Transfer(id: offer.transferId, direction: .fromPhone, name: offer.name,
                                      size: offer.size, mimeType: offer.mimeType, transferred: have,
                                      status: .transferring), at: 0)
        }
        log.info("Receiving \(offer.name, privacy: .public) from \(have)")
        reply(FileMessage.accept, FileAcceptPayload(transferId: offer.transferId, offset: have))
    }

    /// A chunk of file data (binary frame).
    func handleBinary(header: Data, payload: Data) {
        guard let chunk = try? JSONDecoder().decode(FileChunkHeader.self, from: header),
              let handle = incomingHandles[chunk.transferId],
              let index = transfers.firstIndex(where: { $0.id == chunk.transferId }) else { return }
        let have = transfers[index].transferred
        guard chunk.offset == have else {
            if chunk.offset > have {
                // A gap: give up on this attempt; the sender can offer again.
                cancel(chunk.transferId, reason: "Data arrived out of order.")
            }
            return   // a repeat of data we already have
        }
        do {
            try handle.write(contentsOf: payload)
        } catch {
            cancel(chunk.transferId, reason: "The Mac couldn't write the file: \(error.localizedDescription)")
            return
        }
        let received = have + Int64(payload.count)
        updateProgress(chunk.transferId, received)
        if received - (lastAckSent[chunk.transferId] ?? 0) >= Self.ackEvery {
            lastAckSent[chunk.transferId] = received
            reply(FileMessage.progress, FileProgressPayload(transferId: chunk.transferId, received: received))
        }
    }

    private func receiveComplete(_ complete: FileCompletePayload) {
        let id = complete.transferId
        guard let transfer = transfers.first(where: { $0.id == id }) else { return }
        try? incomingHandles.removeValue(forKey: id)?.close()
        reply(FileMessage.progress, FileProgressPayload(transferId: id, received: transfer.transferred))
        setStatus(id, .verifying)
        let part = Self.partialURL(id)
        let name = transfer.name

        Task {
            do {
                let sha = try await Task.detached { try Self.sha256(of: part) }.value
                guard sha == complete.sha256 else {
                    try? FileManager.default.removeItem(at: part)
                    throw TransferError.rejected("The file was damaged in transfer (checksum mismatch).")
                }
                let destination = try Self.uniqueDestination(for: name)
                try FileManager.default.moveItem(at: part, to: destination)
                if let index = transfers.firstIndex(where: { $0.id == id }) {
                    transfers[index].fileURL = destination
                    transfers[index].status = .completed
                }
                log.info("Saved \(destination.lastPathComponent, privacy: .public)")
                reply(FileMessage.done, FileDonePayload(transferId: id, ok: true, message: nil))
                connection?.notifications.showFileReceived(name: destination.lastPathComponent)
            } catch {
                setStatus(id, .failed(error.localizedDescription))
                reply(FileMessage.done, FileDonePayload(transferId: id, ok: false, message: error.localizedDescription))
            }
        }
    }

    // MARK: - Cancelling

    func cancel(_ id: String, reason: String = "Cancelled on the Mac") {
        guard let transfer = transfers.first(where: { $0.id == id }), !transfer.status.isFinished else { return }
        setStatus(id, .cancelled)
        acceptWaiters.removeValue(forKey: id)?.resume(throwing: TransferError.cancelled)
        doneWaiters.removeValue(forKey: id)?.resume(throwing: TransferError.cancelled)
        if transfer.direction == .fromPhone {
            try? incomingHandles.removeValue(forKey: id)?.close()
            try? FileManager.default.removeItem(at: Self.partialURL(id))
        }
        reply(FileMessage.cancel, FileCancelPayload(transferId: id, reason: reason))
    }

    private func remoteCancelled(_ id: String, reason: String) {
        guard let transfer = transfers.first(where: { $0.id == id }), !transfer.status.isFinished else { return }
        setStatus(id, .failed(reason))
        acceptWaiters.removeValue(forKey: id)?.resume(throwing: TransferError.rejected(reason))
        doneWaiters.removeValue(forKey: id)?.resume(throwing: TransferError.rejected(reason))
        if transfer.direction == .fromPhone {
            try? incomingHandles.removeValue(forKey: id)?.close()
            try? FileManager.default.removeItem(at: Self.partialURL(id))
        }
    }

    func clearFinished() {
        transfers.removeAll { $0.status.isFinished }
    }

    func revealInFinder(_ transfer: Transfer) {
        guard let url = transfer.fileURL else { return }
        NSWorkspace.shared.activateFileViewerSelecting([url])
    }

    // MARK: - Helpers

    private func reply<P: Codable & Sendable>(_ type: String, _ payload: P) {
        guard let connection else { return }
        Task { try? await connection.sendToPhone(type, payload) }
    }

    private func setStatus(_ id: String, _ status: Transfer.Status) {
        guard let index = transfers.firstIndex(where: { $0.id == id }) else { return }
        let wasFinished = transfers[index].status.isFinished
        transfers[index].status = status
        if status.isFinished { transfers[index].speed = 0 }
        if status.isFinished, !wasFinished, transfers[index].direction == .toPhone {
            onSendFinished?(transfers[index])
        }
    }

    private func updateProgress(_ id: String, _ bytes: Int64) {
        guard let index = transfers.firstIndex(where: { $0.id == id }) else { return }
        transfers[index].transferred = bytes
        let now = Date()
        if let sample = speedSamples[id] {
            let elapsed = now.timeIntervalSince(sample.date)
            if elapsed >= 0.5 {
                let instant = Double(bytes - sample.bytes) / elapsed
                transfers[index].speed = transfers[index].speed == 0 ? instant : transfers[index].speed * 0.6 + instant * 0.4
                speedSamples[id] = (now, bytes)
            }
        } else {
            speedSamples[id] = (now, bytes)
        }
    }

    nonisolated static func sha256(of url: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var hasher = SHA256()
        while let chunk = try handle.read(upToCount: 1024 * 1024), !chunk.isEmpty {
            hasher.update(data: chunk)
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    /// Partial downloads live in the app's container until verified.
    private static func partialURL(_ id: String) -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent("Tellora/Partial/\(id).part")
    }

    /// The user's real Downloads/Tellora folder (the sandbox entitlement
    /// grants access), with " (2)" etc. added if the name is taken.
    private static func uniqueDestination(for name: String) throws -> URL {
        let home = getpwuid(getuid()).map { URL(fileURLWithPath: String(cString: $0.pointee.pw_dir)) }
            ?? FileManager.default.homeDirectoryForCurrentUser
        let folder = home.appendingPathComponent("Downloads/Tellora", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let safe = name.replacingOccurrences(of: "/", with: "-").replacingOccurrences(of: ":", with: "-")
        let base = (safe as NSString).deletingPathExtension
        let ext = (safe as NSString).pathExtension
        var candidate = folder.appendingPathComponent(safe)
        var n = 2
        while FileManager.default.fileExists(atPath: candidate.path) {
            candidate = folder.appendingPathComponent(ext.isEmpty ? "\(base) (\(n))" : "\(base) (\(n)).\(ext)")
            n += 1
        }
        return candidate
    }
}
