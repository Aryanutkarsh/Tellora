import SwiftUI

@main
struct NotifyBridgeApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @State private var connection = ConnectionManager.shared
    @AppStorage("showMenuBarExtra") private var showMenuBarExtra = true

    var body: some Scene {
        WindowGroup("NotifyBridge", id: "main") {
            ContentView()
                .environment(connection)
        }
        .defaultSize(width: 1000, height: 680)
        // Files opened with NotifyBridge are sent, not shown in a new window.
        .handlesExternalEvents(matching: [])

        // The phone's screen, live.
        Window("Phone Screen", id: "mirror") {
            MirrorWindow()
                .environment(connection)
        }
        .defaultSize(width: 400, height: 860)
        .windowResizability(.contentMinSize)

        Settings {
            SettingsView()
                .environment(connection)
                .frame(width: 560, height: 640)
        }

        // Keeps NotifyBridge reachable (and running) with the window closed.
        MenuBarExtra(isInserted: $showMenuBarExtra) {
            MenuBarContent()
                .environment(connection)
        } label: {
            Image(systemName: connection.state.isConnected ? "iphone.radiowaves.left.and.right" : "iphone.slash")
        }
        .menuBarExtraStyle(.window)
    }
}
