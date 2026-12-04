import SwiftUI

@main
struct TelloraApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @State private var connection = ConnectionManager.shared
    @AppStorage("showMenuBarExtra") private var showMenuBarExtra = true

    var body: some Scene {
        WindowGroup("Tellora", id: "main") {
            ContentView()
                .environment(connection)
        }
        .defaultSize(width: 1000, height: 680)
        // Files opened with Tellora are sent (AppDelegate), not shown in a new window.
        .handlesExternalEvents(matching: [])

        // The phone's screen, live.
        Window("Phone Screen", id: "mirror") {
            MirrorWindow()
                .environment(connection)
        }
        .defaultSize(width: 400, height: 860)
        .windowResizability(.contentMinSize)
        // A narrow, phone-shaped window: a compact toolbar keeps its buttons in view.
        .windowToolbarStyle(.unifiedCompact)
        // Never opened by a file-open event: SwiftUI would otherwise pick this
        // scene for Open With → Tellora, and the window starts mirroring on appear.
        .handlesExternalEvents(matching: [])

        Settings {
            SettingsView()
                .environment(connection)
                .frame(width: 560, height: 640)
        }

        // Keeps Tellora reachable (and running) with the window closed.
        MenuBarExtra(isInserted: $showMenuBarExtra) {
            MenuBarContent()
                .environment(connection)
        } label: {
            Image(systemName: connection.state.isConnected ? "iphone.radiowaves.left.and.right" : "iphone.slash")
        }
        .menuBarExtraStyle(.window)
    }
}
