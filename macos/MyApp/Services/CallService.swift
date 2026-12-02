import AppKit
import Observation
import os

/// CallBridge on the Mac: tracks the phone's current call, shows the
/// floating call panel, keeps a short history, and sends answer / decline / end.
@Observable
final class CallService {

    struct HistoryEntry: Identifiable {
        let call: PhoneCall
        let endedAt: Date
        /// How long the call was connected, if it was.
        let duration: TimeInterval?
        var id: String { call.callId }
    }

    /// The ringing or active call, if any.
    private(set) var current: PhoneCall?
    /// When `current` became active, by the Mac's clock (avoids phone/Mac clock skew).
    private(set) var activeSince: Date?
    /// Ended calls this session, newest first.
    private(set) var history: [HistoryEntry] = []
    /// What the phone is allowed to do. Nil until the phone says.
    private(set) var access: CallAccessPayload?
    /// An action sent and not yet answered, to show progress on the buttons.
    private(set) var pendingAction: String?
    private(set) var lastError: String?
    /// Show the floating call panel for ringing and active calls.
    var panelEnabled: Bool {
        get { access(keyPath: \.panelEnabled); return UserDefaults.standard.object(forKey: "callPanelEnabled") as? Bool ?? true }
        set {
            withMutation(keyPath: \.panelEnabled) { UserDefaults.standard.set(newValue, forKey: "callPanelEnabled") }
            if !newValue { panel.hide() }
        }
    }

    /// Bumped when the call panel is clicked; the main window shows CallBridge.
    private(set) var showCallBridgeRequest = 0

    @ObservationIgnored weak var connection: ConnectionManager?
    @ObservationIgnored private lazy var panel: CallPanelController = {
        let controller = CallPanelController(service: self)
        controller.onOpen = { [weak self] in
            NSApp.activate()
            NSApp.windows.first { $0.canBecomeMain }?.makeKeyAndOrderFront(nil)
            self?.showCallBridgeRequest += 1
        }
        return controller
    }()
    @ObservationIgnored private var photos: [String: NSImage] = [:]
    @ObservationIgnored var onMissedCall: ((PhoneCall) -> Void)?
    @ObservationIgnored private let log = Logger(subsystem: "com.notifybridge.mac", category: "calls")

    // MARK: - From the phone

    func handle(type: String, raw: String) -> Bool {
        do {
            switch type {
            case CallMessage.access:
                access = try MessageCodec.payload(CallAccessPayload.self, from: raw)
            case CallMessage.state:
                apply(try MessageCodec.payload(PhoneCall.self, from: raw))
            case CallMessage.actionResult:
                let result = try MessageCodec.payload(CallActionResultPayload.self, from: raw)
                pendingAction = nil
                if !result.ok { lastError = result.message ?? "The phone couldn't do that." }
            default:
                return false
            }
        } catch {
            log.error("Bad \(type, privacy: .public) message: \(error.localizedDescription, privacy: .public)")
        }
        return true
    }

    private func apply(_ call: PhoneCall) {
        log.info("Call \(call.state.rawValue, privacy: .public) (\(call.direction.rawValue, privacy: .public))")
        switch call.state {
        case .ringing, .dialing:
            current = call
            activeSince = nil
            if panelEnabled { panel.show() }
        case .active:
            if current?.state != .active || current?.callId != call.callId { activeSince = .now }
            current = call
            if panelEnabled { panel.show() }
        case .ended:
            // A second "ended" for the same call carries the call-log talk time.
            if let index = history.firstIndex(where: { $0.call.callId == call.callId }) {
                let old = history[index]
                history[index] = HistoryEntry(call: call, endedAt: old.endedAt,
                                              duration: call.talkSeconds.map(TimeInterval.init) ?? old.duration)
                return
            }
            // Prefer the phone's call log: it counts from pickup, which we
            // can't see live for outgoing calls.
            let duration = call.talkSeconds.map(TimeInterval.init) ?? activeSince.map { Date.now.timeIntervalSince($0) }
            history.insert(HistoryEntry(call: call, endedAt: .now, duration: duration), at: 0)
            if history.count > 50 { history.removeLast(history.count - 50) }
            if call.endedReason == .missed { onMissedCall?(call) }
            current = nil
            activeSince = nil
            pendingAction = nil
            panel.hide()
        }
    }

    func phoneDisconnected() {
        // We can't know what happens to a call while disconnected.
        if current != nil {
            current = nil
            activeSince = nil
            pendingAction = nil
            panel.hide()
        }
    }

    // MARK: - To the phone

    func answer() { send("answer") }
    func decline() { send("decline") }
    func end() { send("end") }

    func clearError() { lastError = nil }

    private func send(_ action: String) {
        guard let connection else { return }
        pendingAction = action
        Task {
            do {
                try await connection.sendToPhone(CallMessage.action, CallActionPayload(action: action))
            } catch {
                pendingAction = nil
                lastError = error.localizedDescription
            }
        }
    }

    // MARK: - Helpers

    func photo(for call: PhoneCall) -> NSImage? {
        guard let base64 = call.photo else { return nil }
        if let cached = photos[call.callId] { return cached }
        guard let data = Data(base64Encoded: base64), let image = NSImage(data: data) else { return nil }
        photos[call.callId] = image
        return image
    }
}
