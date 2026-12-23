import AppKit
import UserNotifications
import os

/// Shows phone notifications as macOS banners, with Reply and Dismiss, and
/// Copy Code when the notification holds a one-time code.
final class MacNotifier: NSObject, UNUserNotificationCenterDelegate {

    struct Response {
        enum Kind { case reply(String), dismiss, open, copyCode(String) }
        let key: String
        let kind: Kind
    }

    var onResponse: ((Response) -> Void)?

    private let center = UNUserNotificationCenter.current()
    private let log = Logger(subsystem: "com.tellora.mac", category: "banners")

    private enum Category {
        static let replyable = "phone.replyable"
        static let plain = "phone.plain"
        static let codeReplyable = "phone.code.replyable"
        static let code = "phone.code"
    }
    private enum ActionID {
        static let reply = "reply"
        static let dismiss = "dismiss"
        static let copyCode = "copyCode"
    }

    override init() {
        super.init()
        center.delegate = self
        let reply = UNTextInputNotificationAction(identifier: ActionID.reply, title: "Reply",
                                                  options: [], textInputButtonTitle: "Send",
                                                  textInputPlaceholder: "Reply from your Mac")
        let dismiss = UNNotificationAction(identifier: ActionID.dismiss, title: "Dismiss on Phone")
        // First, so it's the button on the banner itself.
        let copyCode = UNNotificationAction(identifier: ActionID.copyCode, title: "Copy Code")
        center.setNotificationCategories([
            UNNotificationCategory(identifier: Category.replyable, actions: [reply, dismiss], intentIdentifiers: []),
            UNNotificationCategory(identifier: Category.plain, actions: [dismiss], intentIdentifiers: []),
            UNNotificationCategory(identifier: Category.codeReplyable, actions: [copyCode, reply, dismiss],
                                   intentIdentifiers: []),
            UNNotificationCategory(identifier: Category.code, actions: [copyCode, dismiss], intentIdentifiers: []),
        ])
    }

    func requestAuthorization() {
        center.requestAuthorization(options: [.alert, .sound]) { [log] granted, error in
            if let error { log.error("Banner permission error: \(error.localizedDescription, privacy: .public)") }
            log.info("Banner permission granted: \(granted)")
        }
    }

    func show(_ notification: PhoneNotification, icon: NSImage?) {
        let content = UNMutableNotificationContent()
        content.title = notification.title.isEmpty ? notification.appName : notification.title
        content.subtitle = notification.title.isEmpty ? "" : notification.appName
        // Chats: just the newest message. The same identifier replaces the
        // previous banner for this notification instead of stacking.
        content.body = notification.latestMessage ?? notification.text
        content.sound = .default
        content.threadIdentifier = notification.packageName
        let replyable = notification.replyAction != nil
        if let code = notification.oneTimeCode {
            content.categoryIdentifier = replyable ? Category.codeReplyable : Category.code
            content.userInfo = ["key": notification.key, "code": code]
        } else {
            content.categoryIdentifier = replyable ? Category.replyable : Category.plain
            content.userInfo = ["key": notification.key]
        }
        if let attachment = Self.attachment(icon, key: notification.key) {
            content.attachments = [attachment]
        }
        let request = UNNotificationRequest(identifier: notification.key, content: content, trigger: nil)
        center.add(request) { [log] error in
            if let error { log.error("Couldn't show banner: \(error.localizedDescription, privacy: .public)") }
        }
    }

    /// A banner with no actions, e.g. a missed call.
    func showSimple(id: String, title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        center.add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
    }

    func remove(key: String) {
        center.removeDeliveredNotifications(withIdentifiers: [key])
    }

    func removeAll(except keep: Set<String>) {
        center.getDeliveredNotifications { [center] delivered in
            let stale = delivered.map(\.request.identifier).filter { !keep.contains($0) }
            center.removeDeliveredNotifications(withIdentifiers: stale)
        }
    }

    /// Writes the app icon to a temporary PNG; the system moves it into its store.
    private static func attachment(_ icon: NSImage?, key: String) -> UNNotificationAttachment? {
        guard let icon, let tiff = icon.tiffRepresentation,
              let png = NSBitmapImageRep(data: tiff)?.representation(using: .png, properties: [:]) else { return nil }
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("nb-icon-\(UUID().uuidString).png")
        do {
            try png.write(to: url)
            return try UNNotificationAttachment(identifier: "icon-\(key)", url: url)
        } catch {
            return nil
        }
    }

    // MARK: UNUserNotificationCenterDelegate

    /// Show banners even while Tellora is the frontmost app.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                            willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                            didReceive response: UNNotificationResponse) async {
        let key = response.notification.request.identifier
        let kind: Response.Kind
        switch response.actionIdentifier {
        case ActionID.reply:
            guard let text = (response as? UNTextInputNotificationResponse)?.userText else { return }
            kind = .reply(text)
        case ActionID.dismiss:
            // Closing a banner on the Mac doesn't touch the phone; only the
            // explicit "Dismiss on Phone" action does.
            kind = .dismiss
        case ActionID.copyCode:
            guard let code = response.notification.request.content.userInfo["code"] as? String else { return }
            kind = .copyCode(code)
        default:
            kind = .open
        }
        await MainActor.run { [weak self] in
            self?.onResponse?(Response(key: key, kind: kind))
        }
    }
}
