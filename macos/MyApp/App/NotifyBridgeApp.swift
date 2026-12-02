import SwiftUI

@main
struct NotifyBridgeApp: App {
    @State private var connection = ConnectionManager()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environment(connection)
                .onAppear { connection.start() }
        }
    }
}
