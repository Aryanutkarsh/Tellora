import Foundation

/// One Android notification, as the phone sends it (see PROTOCOL.md,
/// "Notifications").
nonisolated struct PhoneNotification: Codable, Sendable, Identifiable, Equatable {
    struct Action: Codable, Sendable, Equatable, Identifiable {
        let index: Int
        let title: String
        /// True if the action takes typed text (a reply).
        let reply: Bool
        var id: Int { index }
    }

    /// Android's notification key; unique while the notification exists.
    let key: String
    let packageName: String
    let appName: String
    let title: String
    let text: String
    /// Milliseconds since the Unix epoch.
    let postedAt: Int64
    /// False for notifications the user can't swipe away on the phone.
    let clearable: Bool
    /// The app's icon: a base64 PNG, or nil.
    let icon: String?
    let actions: [Action]
    /// Whether this post alerts on the phone (nil from older phones: treat as true).
    let alert: Bool?
    /// For chats: the newest message, used as the banner text.
    let latestMessage: String?

    var id: String { key }
    var date: Date { Date(timeIntervalSince1970: TimeInterval(postedAt) / 1000) }
    var replyAction: Action? { actions.first { $0.reply } }
    var buttonActions: [Action] { actions.filter { !$0.reply } }
    /// A one-time code (OTP) in the newest message, for "Copy Code".
    var oneTimeCode: String? { OneTimeCode.find(title: title, body: latestMessage ?? text) }
}

// MARK: - Wire payloads

nonisolated struct NotificationListPayload: Codable, Sendable {
    /// False if Notification access is off on the phone.
    let access: Bool
    let notifications: [PhoneNotification]
}

nonisolated struct NotificationPostedPayload: Codable, Sendable {
    let notification: PhoneNotification
}

nonisolated struct NotificationKeyPayload: Codable, Sendable {
    let key: String
}

nonisolated struct NotificationActionPayload: Codable, Sendable {
    let key: String
    let actionIndex: Int
    /// Reply text, for reply actions.
    let text: String?
}

nonisolated struct NotificationActionResultPayload: Codable, Sendable {
    let key: String
    /// -1 for a dismiss.
    let actionIndex: Int
    let ok: Bool
    let message: String?
}

nonisolated enum NotificationMessage {
    static let list = "notification_list"
    static let posted = "notification_posted"
    static let removed = "notification_removed"
    static let dismiss = "notification_dismiss"
    static let action = "notification_action"
    static let actionResult = "notification_action_result"
}
