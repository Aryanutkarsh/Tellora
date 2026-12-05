import SwiftUI

/// The menu-bar window: connection state, phone battery, notifications, and quick actions.
struct MenuBarContent: View {
    @Environment(ConnectionManager.self) private var connection
    @Environment(\.openWindow) private var openWindow
    @Environment(\.openSettings) private var openSettings

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                Image(systemName: "smartphone")
                    .font(.title2)
                    .frame(width: 34, height: 34)
                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 8))
                VStack(alignment: .leading, spacing: 2) {
                    Text(connection.phone?.deviceName ?? "No phone connected")
                        .font(.headline)
                        .lineLimit(1)
                    HStack(spacing: 6) {
                        ConnectionDot(state: connection.state)
                        Text(connection.state.title)
                        if connection.state.isUSB {
                            Image(systemName: "cable.connector")
                                .help("Connected over the USB cable")
                        }
                        if let status = connection.phoneStatus {
                            Text("·")
                            BatteryLabel(status: status)
                            if let network = status.network {
                                Text("·")
                                Text(network)
                                    .fontWeight(.semibold)
                            }
                        }
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                }
            }

            if connection.networkMismatch {
                Label("Your phone isn't on this Mac's Wi-Fi. Join the same Wi-Fi as the phone, or its hotspot.",
                      systemImage: "wifi.exclamationmark")
                    .font(.caption)
                    .foregroundStyle(.orange)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if connection.state.isConnected {
                Divider()
                let count = connection.notifications.items.count
                Label(count == 1 ? "1 notification" : "\(count) notifications", systemImage: "bell")
                HStack(spacing: 6) {
                    MirrorButton()
                    RingButton()
                }
                if let call = connection.calls.current {
                    Label("\(call.displayName): \(call.state == .ringing ? "ringing" : "on call")",
                          systemImage: "phone.fill")
                        .foregroundStyle(.green)
                }
            }

            Divider()

            VStack(alignment: .leading, spacing: 4) {
                MenuButton("Open Tellora", systemImage: "macwindow") { show() }
                MenuButton("Settings…", systemImage: "gearshape") {
                    NSApp.activate()
                    openSettings()
                }
                MenuButton("Quit Tellora", systemImage: "power") { NSApp.terminate(nil) }
            }
        }
        .padding(14)
        .frame(width: 280)
    }

    private func show() {
        NSApp.activate()
        if let window = NSApp.windows.first(where: { $0.identifier?.rawValue.hasPrefix("main") == true && $0.canBecomeMain }) {
            window.makeKeyAndOrderFront(nil)
        } else {
            openWindow(id: "main")
        }
    }
}

private struct MenuButton: View {
    let title: String
    let systemImage: String
    let action: () -> Void
    @State private var hovering = false

    init(_ title: String, systemImage: String, action: @escaping () -> Void) {
        self.title = title
        self.systemImage = systemImage
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Label(title, systemImage: systemImage)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 8)
                .padding(.vertical, 5)
                .background(hovering ? Color.accentColor.opacity(0.2) : .clear, in: RoundedRectangle(cornerRadius: 6))
        }
        .buttonStyle(.plain)
        .onHover { hovering = $0 }
    }
}

/// "82%" with a battery symbol that reflects level and charging.
struct BatteryLabel: View {
    let status: DeviceStatusPayload

    var body: some View {
        HStack(spacing: 3) {
            Image(systemName: symbol)
            if status.plugged == true && !status.charging {
                Image(systemName: "powerplug.fill")
            }
            Text("\(status.battery)%")
        }
        .help(status.chargeText)
        .foregroundStyle(status.battery <= 15 && !status.charging ? .red : .secondary)
    }

    private var symbol: String {
        if status.charging { return "battery.100percent.bolt" }
        switch status.battery {
        case ..<13: return "battery.0percent"
        case ..<38: return "battery.25percent"
        case ..<63: return "battery.50percent"
        case ..<88: return "battery.75percent"
        default: return "battery.100percent"
        }
    }
}
