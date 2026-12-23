import SwiftUI

struct OverviewView: View {
    @Environment(ConnectionManager.self) private var connection
    @State private var macAddress = NetworkInfo.primaryIPv4()
    /// Opens another section of the window (the tiles link to their screens).
    var navigate: (DashboardSection) -> Void = { _ in }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Overview")
                        .font(.largeTitle.bold())
                    Text("Your phone, on your Mac.")
                        .foregroundStyle(.secondary)
                }

                PhoneCard()

                PhoneAppUpdateBanner()

                HStack(alignment: .top, spacing: 14) {
                    Tile(title: "Notifications", icon: "bell", value: notificationsValue,
                         detail: notificationsDetail, tint: connection.notifications.items.isEmpty ? .secondary : .blue) {
                        navigate(.notifications)
                    }
                    Tile(title: "CallBridge", icon: "phone", value: callsValue,
                         detail: callsDetail, tint: connection.calls.current != nil ? .green : .secondary) {
                        navigate(.calls)
                    }
                    Tile(title: "Files", icon: "folder", value: filesValue,
                         detail: "Drop files to send to the phone", tint: .secondary) {
                        navigate(.files)
                    }
                }

                // This Mac's address, for troubleshooting. Restart lives in Settings.
                Group {
                    if let macAddress {
                        Text("This Mac · \(macAddress) · port \(String(ProtocolInfo.port))")
                    } else {
                        Text("This Mac isn't on a network. Join your phone's hotspot or Wi-Fi.")
                    }
                }
                .font(.caption)
                .foregroundStyle(.tertiary)
                .textSelection(.enabled)
            }
            .padding(28)
        }
        .navigationTitle("Overview")
        // The Mac's address changes when it joins another network.
        .task {
            while !Task.isCancelled {
                macAddress = NetworkInfo.primaryIPv4()
                try? await Task.sleep(for: .seconds(5))
            }
        }
    }

    // MARK: - Tile text

    private var notificationsValue: String {
        let service = connection.notifications
        if service.accessGranted == false { return "Access off" }
        let count = service.items.count
        return count == 0 ? "None" : "\(count)"
    }

    private var notificationsDetail: String {
        if connection.notifications.accessGranted == false { return "Allow notification access on the phone" }
        guard let newest = connection.notifications.items.first else { return "You're all caught up" }
        return "Latest: \(newest.appName)"
    }

    private var callsValue: String {
        guard let call = connection.calls.current else { return "No call" }
        switch call.state {
        case .ringing: return "Ringing"
        case .dialing: return "Calling…"
        default: return "On call"
        }
    }

    private var callsDetail: String {
        if let call = connection.calls.current { return call.displayName }
        let missed = connection.calls.history.filter { $0.call.endedReason == .missed }.count
        if missed > 0 { return missed == 1 ? "1 missed call" : "\(missed) missed calls" }
        return "Answer and decline from the Mac"
    }

    private var filesValue: String {
        let active = connection.files.transfers.filter { !$0.status.isFinished }.count
        return active == 0 ? "Idle" : (active == 1 ? "1 transfer" : "\(active) transfers")
    }
}

/// The connected phone: name, connection, battery gauge and network.
private struct PhoneCard: View {
    @Environment(ConnectionManager.self) private var connection

    var body: some View {
        HStack(alignment: .center, spacing: 18) {
            Image(systemName: "smartphone")
                .font(.system(size: 30, weight: .light))
                .foregroundStyle(connection.state.isConnected ? .primary : .secondary)
                .frame(width: 64, height: 64)
                .background(.quaternary.opacity(0.6), in: RoundedRectangle(cornerRadius: 16))

            VStack(alignment: .leading, spacing: 5) {
                Text(connection.phone?.deviceName ?? phonePlaceholder)
                    .font(.title2.weight(.semibold))
                    .lineLimit(1)
                HStack(spacing: 6) {
                    ConnectionDot(state: connection.state)
                    Text(statusLine)
                        .lineLimit(2)
                }
                .font(.callout)
                .foregroundStyle(.secondary)
                if case .failed(_, let retryAt) = connection.state {
                    HStack(spacing: 4) {
                        Text("Retrying")
                        Text(retryAt, style: .relative)
                    }
                    .font(.caption)
                    .foregroundStyle(.tertiary)
                }
            }

            Spacer(minLength: 12)

            if connection.state.isConnected, let status = connection.phoneStatus {
                VStack(alignment: .trailing, spacing: 8) {
                    HStack(spacing: 6) {
                        MirrorButton()
                        RingButton()
                    }
                    if connection.remote.phoneSupportsIt {
                        RemoteControlPanel(compact: true)
                    }
                    BatteryGauge(level: status.battery, charging: status.charging,
                                 plugged: status.plugged == true)
                    if let network = status.network {
                        Text(network)
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(.quaternary, in: Capsule())
                    }
                }
            }
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 16))
    }

    private var phonePlaceholder: String {
        connection.pairing.devices.first?.name ?? "No phone connected"
    }

    private var statusLine: String {
        switch connection.state {
        case .connected:
            var parts = ["Connected", connection.state.isUSB ? "USB cable" : "Wi-Fi", "encrypted"]
            if let model = connection.phone?.model { parts.insert(model, at: 0) }
            if let since = connection.connectedSince {
                parts.append("since \(since.formatted(date: .omitted, time: .shortened))")
            }
            return parts.joined(separator: " · ")
        case .handshaking:
            return "Connecting…"
        case .waitingForPhone, .starting:
            if connection.pairing.devices.isEmpty { return "No phone paired yet. Pair one in Devices." }
            if connection.networkMismatch {
                return "Your phone isn't on this Mac's Wi-Fi. Join the same Wi-Fi as the phone, or the phone's hotspot."
            }
            return "Waiting for the phone. Open Tellora on it and join the same network."
        case .failed(let reason, _):
            return reason
        case .idle:
            return "Stopped. Restart it in Settings."
        }
    }
}

/// Says when Tellora on the phone is older than the phone app this Mac
/// carries, updates it, and follows the update to the end.
private struct PhoneAppUpdateBanner: View {
    @Environment(ConnectionManager.self) private var connection

    private var updater: PhoneAppUpdater { connection.updater }

    var body: some View {
        if let message {
            HStack(alignment: .center, spacing: 14) {
                Image(systemName: message.icon)
                    .font(.title2)
                    .foregroundStyle(message.tint)
                    .frame(width: 32)
                VStack(alignment: .leading, spacing: 4) {
                    Text(message.title)
                        .font(.headline)
                    Text(message.detail)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    if let progress = message.progress {
                        ProgressView(value: progress)
                            .frame(maxWidth: 280)
                    }
                }
                Spacer(minLength: 12)
                buttons
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
        }
    }

    private struct Message {
        var icon: String
        var tint: Color = .secondary
        var title: String
        var detail: String
        var progress: Double? = nil
    }

    private var message: Message? {
        let bundled = updater.bundled?.versionName ?? ""
        switch updater.phase {
        case .idle:
            guard connection.state.isConnected, updater.phoneIsOutdated else { return nil }
            let phone = updater.phoneVersion ?? "?"
            return Message(icon: "arrow.down.app", tint: .blue, title: "Update Tellora on the phone",
                           detail: "The phone has version \(phone); this Mac has \(bundled)."
                               + (updater.phoneInstallsUpdates ? ""
                                  : " This first time, you finish on the phone in the Files app."))
        case .sending(let id):
            let transfer = connection.files.transfers.first { $0.id == id }
            var waiting = false
            if case .waiting? = transfer?.status { waiting = true }
            return Message(icon: "arrow.up.circle", tint: .blue, title: "Sending the update to the phone…",
                           detail: waiting ? "Waiting for the phone to reconnect." : "Version \(bundled).",
                           progress: transfer?.fraction ?? 0)
        case .installing:
            return Message(icon: "arrow.triangle.2.circlepath", tint: .blue, title: "Installing on the phone…",
                           detail: "Tellora on the phone restarts when it's done. If the phone asks, tap Update.")
        case .confirm:
            return Message(icon: "hand.tap", tint: .blue, title: "Tap Update on your phone",
                           detail: "Android asks before installing. If it first asks to allow Tellora to install apps, "
                               + "allow it, go back, and tap Update.")
        case .savedOnPhone(let fileName):
            return Message(icon: "folder", tint: .blue, title: "Finish on the phone",
                           detail: "The update is in Download › Tellora › \(fileName). Open it with the Files app "
                               + "(My Files) and tap Update. Only this once: later updates install from here.")
        case .failed(let why):
            return Message(icon: "exclamationmark.triangle", tint: .orange,
                           title: "The phone app wasn't updated", detail: why)
        }
    }

    @ViewBuilder
    private var buttons: some View {
        switch updater.phase {
        case .idle:
            Button("Update Phone App") { updater.start() }
                .buttonStyle(.borderedProminent)
        case .sending:
            Button("Cancel") { updater.dismiss() }
        case .failed:
            HStack(spacing: 8) {
                if connection.state.isConnected && updater.phoneIsOutdated {
                    Button("Try Again") { updater.dismiss(); updater.start() }
                        .buttonStyle(.borderedProminent)
                }
                Button("Hide") { updater.dismiss() }
            }
        case .savedOnPhone:
            Button("Done") { updater.dismiss() }
        case .installing, .confirm:
            Button("Hide") { updater.dismiss() }
        }
    }
}

/// Opens the "Phone Screen" window.
struct MirrorButton: View {
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        Button {
            NSApp.activate()
            openWindow(id: "mirror")
        } label: {
            Label("Mirror Screen", systemImage: "rectangle.on.rectangle")
        }
        .controlSize(.small)
        .buttonStyle(.bordered)
        .help("Show the phone's screen in a window")
    }
}

/// "Ring Phone" / "Stop Ringing", for finding the phone.
struct RingButton: View {
    @Environment(ConnectionManager.self) private var connection

    var body: some View {
        Button {
            connection.ringPhone(!connection.phoneRinging)
        } label: {
            Label(connection.phoneRinging ? "Stop Ringing" : "Ring Phone",
                  systemImage: connection.phoneRinging ? "speaker.slash.fill" : "bell.and.waves.left.and.right")
        }
        .controlSize(.small)
        .tint(connection.phoneRinging ? .red : nil)
        .buttonStyle(.bordered)
        .help("Plays a loud sound on the phone, even on silent")
    }
}

/// A battery outline filled to `level`, with the percentage and a bolt when charging.
private struct BatteryGauge: View {
    let level: Int
    let charging: Bool
    /// Plugged in but not charging (full, or battery protection): a plug instead of a bolt.
    var plugged = false

    var body: some View {
        HStack(spacing: 6) {
            Text("\(level)%")
                .font(.title3.weight(.semibold).monospacedDigit())
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 4)
                    .strokeBorder(.secondary.opacity(0.7), lineWidth: 1.5)
                    .frame(width: 36, height: 17)
                RoundedRectangle(cornerRadius: 2)
                    .fill(fill)
                    .frame(width: max(2, 30 * CGFloat(level) / 100), height: 11)
                    .padding(.leading, 3)
                if charging || plugged {
                    Image(systemName: charging ? "bolt.fill" : "powerplug.fill")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.white)
                        .shadow(color: .black.opacity(0.5), radius: 1)
                        .frame(width: 36)
                }
            }
            RoundedRectangle(cornerRadius: 1)
                .fill(.secondary.opacity(0.7))
                .frame(width: 2.5, height: 6)
                .padding(.leading, -5)
        }
        .help(charging ? "Charging" : (plugged ? "Plugged in, not charging" : "Not charging"))
    }

    private var fill: Color {
        if charging { return .green }
        switch level {
        case ...15: return .red
        case ...25: return .orange
        default: return .green
        }
    }
}

/// A clickable summary that opens its section.
private struct Tile: View {
    let title: String
    let icon: String
    let value: String
    let detail: String
    let tint: Color
    let action: () -> Void
    @State private var hovering = false

    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Image(systemName: icon).foregroundStyle(tint)
                    Text(title).foregroundStyle(.secondary)
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption)
                        .foregroundStyle(.tertiary)
                        .opacity(hovering ? 1 : 0)
                }
                .font(.subheadline)
                Text(value)
                    .font(.title2.weight(.semibold))
                    .lineLimit(1)
                Text(detail)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }
            .frame(maxWidth: .infinity, minHeight: 104, alignment: .topLeading)
            .padding(16)
            .background(.quaternary.opacity(hovering ? 0.6 : 0.4), in: RoundedRectangle(cornerRadius: 14))
            .contentShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
        .onHover { hovering = $0 }
    }
}
