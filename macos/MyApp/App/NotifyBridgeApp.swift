import SwiftUI

@main
struct NotifyBridgeApp: App {
    @State private var connection: ConnectionManager
    @AppStorage("showMenuBarExtra") private var showMenuBarExtra = true

    init() {
        let connection = ConnectionManager(pairing: PairingStore())
        // Start serving right away, even if launched at login with no window.
        connection.start()
        _connection = State(initialValue: connection)
    }

    var body: some Scene {
        WindowGroup("NotifyBridge", id: "main") {
            ContentView()
                .environment(connection)
        }
        .defaultSize(width: 1000, height: 680)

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
