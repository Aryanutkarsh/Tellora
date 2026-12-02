import SwiftUI

enum DashboardSection: String, CaseIterable, Identifiable {
    case overview = "Overview"
    case notifications = "Notifications"
    case calls = "CallBridge"
    case devices = "Devices"
    case clipboard = "Clipboard"
    case files = "File Transfer"
    case settings = "Settings"

    var id: String { rawValue }

    var icon: String {
        switch self {
        case .overview: "square.grid.2x2"
        case .notifications: "bell"
        case .calls: "phone"
        case .devices: "laptopcomputer.and.iphone"
        case .clipboard: "doc.on.clipboard"
        case .files: "folder"
        case .settings: "gearshape"
        }
    }
}

struct ContentView: View {
    @State private var selection: DashboardSection? = .overview

    var body: some View {
        NavigationSplitView {
            List(selection: $selection) {
                Section("Workspace") {
                    ForEach(DashboardSection.allCases.filter { $0 != .settings }) { section in
                        Label(section.rawValue, systemImage: section.icon)
                            .tag(section)
                    }
                }
                Section("Preferences") {
                    Label(DashboardSection.settings.rawValue, systemImage: DashboardSection.settings.icon)
                        .tag(DashboardSection.settings)
                }
            }
            .listStyle(.sidebar)
            .navigationTitle("NotifyBridge")
            .safeAreaInset(edge: .bottom) {
                SidebarConnectionBadge()
                    .padding(12)
            }
        } detail: {
            switch selection ?? .overview {
            case .overview:
                OverviewView()
            case .notifications:
                PlaceholderView(title: "Notifications",
                                subtitle: "Your phone's notifications will appear here.",
                                icon: "bell")
            case .calls:
                PlaceholderView(title: "CallBridge",
                                subtitle: "Incoming cellular calls from your phone will appear here.",
                                icon: "phone")
            case .devices:
                PlaceholderView(title: "Devices",
                                subtitle: "Paired devices will appear here.",
                                icon: "laptopcomputer.and.iphone")
            case .clipboard:
                PlaceholderView(title: "Clipboard",
                                subtitle: "Share clipboard text between your Mac and phone.",
                                icon: "doc.on.clipboard")
            case .files:
                PlaceholderView(title: "File Transfer",
                                subtitle: "Send files between your Mac and phone.",
                                icon: "folder")
            case .settings:
                PlaceholderView(title: "Settings",
                                subtitle: "Configure NotifyBridge.",
                                icon: "gearshape")
            }
        }
        .frame(minWidth: 850, minHeight: 580)
    }
}

/// Shows the connection state at the bottom of the sidebar.
struct SidebarConnectionBadge: View {
    @Environment(ConnectionManager.self) private var connection

    var body: some View {
        HStack(spacing: 8) {
            ConnectionDot(state: connection.state)
            VStack(alignment: .leading, spacing: 1) {
                Text(connection.phone?.deviceName ?? "Phone")
                    .font(.callout.weight(.medium))
                    .lineLimit(1)
                Text(connection.state.title)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: 8))
    }
}
