import SwiftUI

/// Choose which phone apps show notifications on the Mac.
struct NotificationAppsSheet: View {
    @Environment(ConnectionManager.self) private var connection
    @Environment(\.dismiss) private var dismiss
    @State private var search = ""

    private var service: NotificationService { connection.notifications }

    private var apps: [(package: String, name: String)] {
        service.knownApps
            .map { (package: $0.key, name: $0.value) }
            .filter { search.isEmpty || $0.name.localizedCaseInsensitiveContains(search) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Apps on the Mac")
                .font(.title2.bold())
            Text("Turn off apps whose notifications you don't want on the Mac. They still appear on your phone.")
                .foregroundStyle(.secondary)

            TextField("Search apps", text: $search)
                .textFieldStyle(.roundedBorder)

            if service.knownApps.isEmpty {
                ContentUnavailableView("No apps yet", systemImage: "app.badge",
                                       description: Text("Apps appear here after they send a notification."))
                    .frame(maxHeight: .infinity)
            } else {
                List(apps, id: \.package) { app in
                    Toggle(isOn: Binding(
                        get: { !service.isMuted(app.package) },
                        set: { service.setMuted(app.package, !$0) }
                    )) {
                        HStack(spacing: 10) {
                            Group {
                                if let icon = service.icon(forApp: app.package) {
                                    Image(nsImage: icon).resizable()
                                } else {
                                    Image(systemName: "app.dashed").foregroundStyle(.secondary)
                                }
                            }
                            .frame(width: 24, height: 24)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                            Text(app.name)
                        }
                    }
                    .toggleStyle(.switch)
                }
                .listStyle(.inset)
            }

            HStack {
                Text("\(service.mutedApps.count) muted")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Spacer()
                Button("Done") { dismiss() }
                    .keyboardShortcut(.defaultAction)
            }
        }
        .padding(22)
        .frame(width: 440, height: 520)
    }
}
