import AppKit
import Observation
import os

/// The phone's notifications on the Mac: keeps the list in sync, shows
/// macOS banners for new ones, and sends dismiss / action / reply requests.
@Observable
final class NotificationService {

    /// Every notification from the phone, newest first, including muted apps.
    private(set) var allItems: [PhoneNotification] = []
    /// What the Mac shows: newest first, without muted apps.
    var items: [PhoneNotification] { allItems.filter { !mutedApps.contains($0.packageName) } }

    /// Apps whose notifications the Mac hides (package names). Saved.
    private(set) var mutedApps: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "mutedApps") ?? [])
    /// Every app that has sent a notification: package name → app name. Saved.
    private(set) var knownApps: [String: String] =
        UserDefaults.standard.dictionary(forKey: "knownApps") as? [String: String] ?? [:]

    /// Banners when the phone's battery is low or full.
    var batteryAlertsEnabled: Bool {
        get { access(keyPath: \.batteryAlertsEnabled); return UserDefaults.standard.object(forKey: "batteryAlerts") as? Bool ?? true }
        set { withMutation(keyPath: \.batteryAlertsEnabled) { UserDefaults.standard.set(newValue, forKey: "batteryAlerts") } }
    }
    @ObservationIgnored private var lowBatteryAlerted = false
    @ObservationIgnored private var fullBatteryAlerted = false
    /// Whether Notification access is on, on the phone. Nil until the phone says.
    private(set) var accessGranted: Bool?
    /// True while the list is from an earlier connection.
    private(set) var isStale = false
    /// The last failure from the phone, for a short-lived message in the UI.
    private(set) var lastError: String?

    /// Show macOS banners for new phone notifications.
    var bannersEnabled: Bool {
        get { access(keyPath: \.bannersEnabled); return UserDefaults.standard.object(forKey: "notificationBanners") as? Bool ?? true }
        set { withMutation(keyPath: \.bannersEnabled) { UserDefaults.standard.set(newValue, forKey: "notificationBanners") } }
    }

    @ObservationIgnored weak var connection: ConnectionManager?
    @ObservationIgnored private var icons: [String: NSImage] = [:]
    @ObservationIgnored private let banners = MacNotifier()
    @ObservationIgnored private let log = Logger(subsystem: "com.tellora.mac", category: "notifications")

    init() {
        banners.onResponse = { [weak self] response in
            self?.handleBannerResponse(response)
        }
        banners.requestAuthorization()
    }

    // MARK: - From the phone

    /// Handles a notification message. Returns false if `type` isn't one.
    func handle(type: String, raw: String) -> Bool {
        do {
            switch type {
            case NotificationMessage.list:
                let list = try MessageCodec.payload(NotificationListPayload.self, from: raw)
                accessGranted = list.access
                allItems = list.notifications.sorted { $0.postedAt > $1.postedAt }
                remember(allItems)
                isStale = false
                // Banners belong to the current list only.
                banners.removeAll(except: Set(allItems.map(\.key)))
                log.info("Received \(list.notifications.count) notifications")

            case NotificationMessage.posted:
                let n = try MessageCodec.payload(NotificationPostedPayload.self, from: raw).notification
                let previous = allItems.first { $0.key == n.key }
                allItems.removeAll { $0.key == n.key }
                allItems.insert(n, at: 0)
                remember([n])
                accessGranted = true
                // Banner like the phone alerts: new notifications, and updates
                // with new content (chat apps add messages to one notification),
                // unless the phone itself stays quiet for it.
                let contentChanged = previous == nil || previous?.text != n.text || previous?.title != n.title
                let showBanner = bannersEnabled && contentChanged && n.alert != false
                    && !mutedApps.contains(n.packageName)
                if showBanner { banners.show(n, icon: icon(for: n)) }
                log.info("Posted \(n.appName, privacy: .public): \(previous == nil ? "new" : "updated"), banner: \(showBanner)")

            case NotificationMessage.removed:
                let key = try MessageCodec.payload(NotificationKeyPayload.self, from: raw).key
                allItems.removeAll { $0.key == key }
                banners.remove(key: key)
                log.info("Removed a notification; \(self.allItems.count) left")

            case NotificationMessage.actionResult:
                let result = try MessageCodec.payload(NotificationActionResultPayload.self, from: raw)
                if !result.ok {
                    lastError = result.message ?? "The phone couldn't do that."
                    log.notice("Action failed on phone: \(self.lastError ?? "", privacy: .public)")
                }

            default:
                return false
            }
        } catch {
            log.error("Bad \(type, privacy: .public) message: \(error.localizedDescription, privacy: .public)")
        }
        return true
    }

    func phoneDisconnected() {
        isStale = !allItems.isEmpty
    }

    // MARK: - Muting apps

    func isMuted(_ packageName: String) -> Bool { mutedApps.contains(packageName) }

    func setMuted(_ packageName: String, _ muted: Bool) {
        if muted {
            mutedApps.insert(packageName)
            // Take down banners already showing for that app.
            for n in allItems where n.packageName == packageName { banners.remove(key: n.key) }
        } else {
            mutedApps.remove(packageName)
        }
        UserDefaults.standard.set(Array(mutedApps), forKey: "mutedApps")
    }

    /// Records app names so they can be muted later, even with no notification showing.
    private func remember(_ notifications: [PhoneNotification]) {
        var changed = false
        for n in notifications where knownApps[n.packageName] != n.appName {
            knownApps[n.packageName] = n.appName
            changed = true
        }
        if changed { UserDefaults.standard.set(knownApps, forKey: "knownApps") }
    }

    /// The app's icon, if any of its notifications carried one this session.
    func icon(forApp packageName: String) -> NSImage? { icons[packageName] }

    // MARK: - Battery alerts

    /// Banner once when the phone runs low (≤ 15 %, not charging) and once when it's full.
    func phoneStatusChanged(_ status: DeviceStatusPayload?, phoneName: String) {
        guard let status else { return }
        if status.charging || status.battery > 20 { lowBatteryAlerted = false }
        if !status.charging || status.battery < 95 { fullBatteryAlerted = false }
        guard batteryAlertsEnabled else { return }

        if !status.charging && status.battery <= 15 && !lowBatteryAlerted {
            lowBatteryAlerted = true
            banners.showSimple(id: "battery-low", title: "Phone battery low",
                               body: "\(phoneName) is at \(status.battery)%. Plug it in soon.")
        }
        if status.charging && status.battery >= 100 && !fullBatteryAlerted {
            fullBatteryAlerted = true
            banners.showSimple(id: "battery-full", title: "Phone fully charged",
                               body: "\(phoneName) is at 100%. You can unplug it.")
        }
    }

    // MARK: - To the phone

    func dismiss(_ notification: PhoneNotification) {
        allItems.removeAll { $0.key == notification.key }
        banners.remove(key: notification.key)
        send(NotificationMessage.dismiss, NotificationKeyPayload(key: notification.key))
    }

    func dismissAll() {
        for n in items where n.clearable { dismiss(n) }
    }

    func perform(_ action: PhoneNotification.Action, on notification: PhoneNotification) {
        send(NotificationMessage.action,
             NotificationActionPayload(key: notification.key, actionIndex: action.index, text: nil))
    }

    func reply(_ text: String, to notification: PhoneNotification) {
        guard let action = notification.replyAction else { return }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        send(NotificationMessage.action,
             NotificationActionPayload(key: notification.key, actionIndex: action.index, text: trimmed))
    }

    func clearError() {
        lastError = nil
    }

    func showFileReceived(name: String) {
        guard bannersEnabled else { return }
        banners.showSimple(id: "file-\(UUID().uuidString)", title: "File received from phone",
                           body: "\(name) · saved to Downloads › Tellora")
    }

    /// A plain banner (no actions).
    func showBanner(title: String, body: String) {
        banners.showSimple(id: UUID().uuidString, title: title, body: body)
    }

    func showMissedCall(_ call: PhoneCall) {
        guard bannersEnabled else { return }
        banners.showSimple(id: "call-\(call.callId)", title: "Missed call",
                           body: [call.displayName, call.secondaryText].compactMap { $0 }.joined(separator: " · "))
    }

    private func send<P: Codable & Sendable>(_ type: String, _ payload: P) {
        guard let connection else { return }
        Task {
            do {
                try await connection.sendToPhone(type, payload)
            } catch {
                lastError = error.localizedDescription
            }
        }
    }

    // MARK: - Icons and banners

    func icon(for notification: PhoneNotification) -> NSImage? {
        if let cached = icons[notification.packageName] { return cached }
        guard let base64 = notification.icon, let data = Data(base64Encoded: base64),
              let image = NSImage(data: data) else { return nil }
        icons[notification.packageName] = image
        return image
    }

    private func handleBannerResponse(_ response: MacNotifier.Response) {
        // These don't need the notification to still be on the phone (the
        // battery, missed-call and file banners never were).
        switch response.kind {
        case .open:
            NSApp.activate()
            return
        case .copyCode(let code):
            copyCode(code)
            return
        case .reply, .dismiss:
            break
        }
        guard let notification = items.first(where: { $0.key == response.key }) else {
            lastError = "That notification is no longer on the phone."
            return
        }
        switch response.kind {
        case .reply(let text): reply(text, to: notification)
        case .dismiss: dismiss(notification)
        case .open, .copyCode: break
        }
    }

    /// Puts a one-time code on the Mac's clipboard, marked concealed so
    /// clipboard managers (and Tellora's own clipboard sync, which would only
    /// send it back to the phone) leave it alone.
    func copyCode(_ code: String) {
        let pasteboard = NSPasteboard.general
        pasteboard.clearContents()
        pasteboard.setString(code, forType: .string)
        pasteboard.setData(Data(), forType: .init("org.nspasteboard.ConcealedType"))
        log.info("Copied a one-time code")
    }
}
