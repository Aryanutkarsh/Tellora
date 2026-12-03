import Foundation

/// A cellular call on the phone, as the phone reports it (see PROTOCOL.md, "CallBridge").
nonisolated struct PhoneCall: Codable, Sendable, Identifiable, Equatable {
    /// Outgoing calls stay `dialing` until they end: Android doesn't tell
    /// ordinary apps when the other side answers.
    enum State: String, Codable, Sendable { case ringing, dialing, active, ended }
    enum Direction: String, Codable, Sendable { case incoming, outgoing }
    enum EndedReason: String, Codable, Sendable {
        case missed, declined, completed
        case noAnswer = "no_answer"
    }

    let callId: String
    let direction: Direction
    let number: String?
    let name: String?
    /// Contact photo: base64 JPEG, or nil.
    let photo: String?
    let state: State
    /// When the call was answered (phone clock, epoch ms).
    let startedAt: Int64?
    let endedReason: EndedReason?
    /// Connected time from the phone's call log, sent when the call ends.
    let talkSeconds: Int?

    var id: String { callId }

    /// Contact name, else number, else "Unknown caller".
    var displayName: String { name ?? number ?? "Unknown caller" }
    /// The number, shown under the name when there is a name.
    var secondaryText: String? { name != nil ? number : nil }
}

nonisolated struct CallAccessPayload: Codable, Sendable, Equatable {
    /// READ_PHONE_STATE: the phone can see calls at all.
    let callState: Bool
    /// READ_CALL_LOG: numbers are included.
    let callerNumber: Bool
    /// READ_CONTACTS: names and photos are included.
    let callerName: Bool
    /// ANSWER_PHONE_CALLS: answer / decline / end work.
    let control: Bool
}

nonisolated struct CallActionPayload: Codable, Sendable {
    /// "answer" | "decline" | "end"
    let action: String
}

nonisolated struct CallActionResultPayload: Codable, Sendable {
    let action: String
    let ok: Bool
    let message: String?
}

nonisolated enum CallMessage {
    static let access = "call_access"
    static let state = "call_state"
    static let action = "call_action"
    static let actionResult = "call_action_result"
}
