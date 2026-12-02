import SwiftUI

struct CallBridgeView: View {
    @Environment(ConnectionManager.self) private var connection

    private var calls: CallService { connection.calls }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("CallBridge")
                        .font(.largeTitle.bold())
                    Text("See and control your phone's cellular calls. Audio stays on the phone.")
                        .foregroundStyle(.secondary)
                }

                accessWarnings

                currentCall

                history
            }
            .padding(28)
        }
        .navigationTitle("CallBridge")
        .alert("Couldn't complete that on the phone",
               isPresented: Binding(get: { calls.lastError != nil }, set: { if !$0 { calls.clearError() } })) {
            Button("OK") { calls.clearError() }
        } message: {
            Text(calls.lastError ?? "")
        }
    }

    @ViewBuilder
    private var accessWarnings: some View {
        if let access = calls.access {
            let missing = [
                access.callState ? nil : "see calls",
                access.callerNumber ? nil : "show numbers",
                access.callerName ? nil : "show contact names",
                access.control ? nil : "answer and end calls",
            ].compactMap { $0 }
            if !missing.isEmpty {
                Label {
                    Text("The phone can't \(missing.formatted(.list(type: .and))) yet. On the phone, open NotifyBridge and tap the **CallBridge** card to allow it.")
                } icon: {
                    Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(.orange.opacity(0.1), in: RoundedRectangle(cornerRadius: 10))
            }
        }
    }

    @ViewBuilder
    private var currentCall: some View {
        if let call = calls.current {
            HStack(spacing: 16) {
                CallerAvatar(call: call, image: calls.photo(for: call), size: 56)
                VStack(alignment: .leading, spacing: 4) {
                    Text(call.displayName).font(.title2.bold())
                    if let number = call.secondaryText {
                        Text(number).foregroundStyle(.secondary)
                    }
                    if call.state == .ringing || call.state == .dialing {
                        Text(call.direction == .incoming ? "Ringing" : "Calling…")
                            .foregroundStyle(.secondary)
                    } else if let since = calls.activeSince {
                        Text(timerInterval: since...Date.distantFuture, countsDown: false)
                            .monospacedDigit()
                            .foregroundStyle(.green)
                    }
                }
                Spacer()
                if call.state == .ringing && call.direction == .incoming {
                    CallButton(symbol: "phone.down.fill", color: .red, help: "Decline",
                               busy: calls.pendingAction == "decline", action: calls.decline)
                    CallButton(symbol: "phone.fill", color: .green, help: "Answer on phone",
                               busy: calls.pendingAction == "answer", action: calls.answer)
                } else {
                    CallButton(symbol: "phone.down.fill", color: .red, help: "End call",
                               busy: calls.pendingAction == "end", action: calls.end)
                }
            }
            .padding(18)
            .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
        } else {
            HStack(spacing: 12) {
                Image(systemName: connection.state.isConnected ? "phone" : "iphone.slash")
                    .font(.title2)
                    .foregroundStyle(.secondary)
                Text(connection.state.isConnected ? "No call in progress." : "Connect your phone to use CallBridge.")
                    .foregroundStyle(.secondary)
            }
            .padding(18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
        }
    }

    @ViewBuilder
    private var history: some View {
        if !calls.history.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text("Recent").font(.title2.bold())
                VStack(spacing: 0) {
                    ForEach(calls.history) { entry in
                        HistoryRow(entry: entry, image: calls.photo(for: entry.call))
                        if entry.id != calls.history.last?.id { Divider().padding(.leading, 56) }
                    }
                }
                .padding(.vertical, 4)
                .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
            }
        }
    }
}

private struct HistoryRow: View {
    let entry: CallService.HistoryEntry
    let image: NSImage?

    var body: some View {
        HStack(spacing: 12) {
            CallerAvatar(call: entry.call, image: image, size: 32)
            VStack(alignment: .leading, spacing: 2) {
                Text(entry.call.displayName)
                    .foregroundStyle(entry.call.endedReason == .missed ? .red : .primary)
                Text(detail).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Text(entry.endedAt, format: .dateTime.hour().minute())
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
    }

    private var detail: String {
        let direction = entry.call.direction == .incoming ? "Incoming" : "Outgoing"
        switch entry.call.endedReason {
        case .missed: return "Missed"
        case .declined: return "Declined"
        case .noAnswer: return "Outgoing · No answer"
        default:
            guard let duration = entry.duration else { return direction }
            return "\(direction) · \(Duration.seconds(duration).formatted(.time(pattern: .minuteSecond)))"
        }
    }
}
