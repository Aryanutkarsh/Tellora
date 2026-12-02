import SwiftUI

struct OverviewView: View {
    @Environment(ConnectionManager.self) private var connection
    @State private var macAddress = NetworkInfo.primaryIPv4()

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Overview")
                        .font(.largeTitle.bold())
                    Text("Your phone, on your Mac.")
                        .foregroundStyle(.secondary)
                }

                HStack(alignment: .top, spacing: 14) {
                    StatusCard(
                        title: "Phone",
                        value: connection.phone?.deviceName ?? "Not connected",
                        detail: phoneDetail,
                        icon: "smartphone",
                        color: connection.state.isConnected ? .green : .secondary
                    )
                    StatusCard(
                        title: "Connection",
                        value: connection.state.title,
                        detail: connectionDetail,
                        icon: "wifi",
                        color: connection.state.tint
                    )
                    StatusCard(
                        title: "Notifications",
                        value: notificationSummary,
                        icon: "bell",
                        color: connection.notifications.items.isEmpty ? .secondary : .blue
                    )
                }

                connectionControls

                devicesSection

                if !connection.activity.isEmpty {
                    activitySection
                }
            }
            .padding(28)
        }
        .navigationTitle("Overview")
    }

    // MARK: - Sections

    private var phoneDetail: String? {
        guard let phone = connection.phone else { return nil }
        guard let status = connection.phoneStatus else { return phone.model }
        var parts = ["Battery \(status.battery)%\(status.charging ? " ⚡︎" : "")"]
        if let network = status.network { parts.append(network) }
        return parts.joined(separator: " · ")
    }

    private var notificationSummary: String {
        let service = connection.notifications
        if service.accessGranted == false { return "Access off on phone" }
        let count = service.items.count
        return count == 1 ? "1 notification" : "\(count) notifications"
    }

    private var connectionDetail: String? {
        switch connection.state {
        case .handshaking(let host), .connected(let host):
            return host
        case .failed(let reason, _):
            return reason
        case .waitingForPhone, .starting:
            return "Open NotifyBridge on the phone. It finds this Mac on the hotspot."
        case .idle:
            return nil
        }
    }

    private var connectionControls: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                if connection.isRunning {
                    Button("Restart") { connection.restart() }
                        .buttonStyle(.borderedProminent)
                    Button("Stop") { connection.stop() }
                } else {
                    Button("Start") { connection.start() }
                        .buttonStyle(.borderedProminent)
                }
            }

            Group {
                if let macAddress {
                    Text("This Mac: \(macAddress) · port \(String(ProtocolInfo.port))")
                } else {
                    Text("This Mac isn't on a network. Join your phone's hotspot.")
                }
            }
            .font(.caption)
            .foregroundStyle(.secondary)
            .textSelection(.enabled)

            if case .failed(_, let retryAt) = connection.state {
                HStack(spacing: 4) {
                    Text("Retrying")
                    Text(retryAt, style: .relative)
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
        }
        // The Mac's address changes when it joins another network.
        .task {
            while !Task.isCancelled {
                macAddress = NetworkInfo.primaryIPv4()
                try? await Task.sleep(for: .seconds(5))
            }
        }
    }

    private var devicesSection: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Devices")
                .font(.title2.bold())

            DeviceRow(
                icon: "laptopcomputer",
                name: HelloPayload.thisMac.deviceName,
                subtitle: "This Mac",
                status: Label("Online", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
            )

            DeviceRow(
                icon: "smartphone",
                name: connection.phone?.deviceName ?? "Android phone",
                subtitle: phoneSubtitle,
                status: HStack(spacing: 6) {
                    ConnectionDot(state: connection.state)
                    Text(connection.state.title)
                        .foregroundStyle(.secondary)
                }
            )
        }
    }

    private var phoneSubtitle: String {
        guard let phone = connection.phone, let host = connection.state.host else {
            return connection.pairing.devices.isEmpty
                ? "No phone paired yet. Pair one in Devices."
                : "Join the phone's hotspot and open NotifyBridge on the phone"
        }
        var parts = ["\(phone.model)", host, "encrypted"]
        if let since = connection.connectedSince {
            parts.append("since \(since.formatted(date: .omitted, time: .shortened))")
        }
        return parts.joined(separator: " · ")
    }

    private var activitySection: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Activity")
                .font(.title2.bold())

            VStack(alignment: .leading, spacing: 6) {
                ForEach(connection.activity.suffix(8).reversed()) { entry in
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        Text(entry.date.formatted(date: .omitted, time: .standard))
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.tertiary)
                        Text(entry.text)
                            .font(.callout)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .padding()
            .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
        }
    }
}

private struct DeviceRow<Status: View>: View {
    let icon: String
    let name: String
    let subtitle: String
    let status: Status

    var body: some View {
        HStack(spacing: 16) {
            Image(systemName: icon)
                .font(.system(size: 26))
                .frame(width: 52, height: 52)
                .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))

            VStack(alignment: .leading, spacing: 4) {
                Text(name).font(.headline)
                Text(subtitle)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Spacer()
            status
        }
        .padding()
        .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
    }
}
