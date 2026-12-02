import SwiftUI

@main
struct NotifyBridgeApp: App {
    @State private var connection = ConnectionManager(pairing: PairingStore())

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environment(connection)
                .onAppear { connection.start() }
        }
    }
}
