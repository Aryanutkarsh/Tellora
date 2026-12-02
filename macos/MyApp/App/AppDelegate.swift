import AppKit

/// Receives files to send to the phone from Finder: the "Send to Phone"
/// service (right-click → Services), Open With → NotifyBridge, and files
/// dropped on the Dock icon.
final class AppDelegate: NSObject, NSApplicationDelegate {

    func applicationWillFinishLaunching(_ notification: Notification) {
        // Set before launch finishes so a service request that launched the app is handled.
        NSApp.servicesProvider = SendToPhoneService()
        _ = ConnectionManager.shared
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        NSUpdateDynamicServices()
    }

    /// Open With → NotifyBridge, and drops on the Dock icon.
    func application(_ application: NSApplication, open urls: [URL]) {
        SendToPhone.send(urls)
    }
}

/// The "Send to Phone" Services menu item (NSServices in NotifyBridge-Info.plist).
final class SendToPhoneService: NSObject {
    @objc func sendToPhone(_ pasteboard: NSPasteboard, userData: String?,
                           error: AutoreleasingUnsafeMutablePointer<NSString?>) {
        let urls = pasteboard.readObjects(forClasses: [NSURL.self],
                                          options: [.urlReadingFileURLsOnly: true]) as? [URL] ?? []
        guard !urls.isEmpty else {
            error.pointee = "Select one or more files to send to your phone."
            return
        }
        SendToPhone.send(urls)
    }
}

enum SendToPhone {
    /// Queues files for the phone and confirms with a banner. Files queued
    /// while the phone is away are sent when it reconnects.
    static func send(_ urls: [URL]) {
        let connection = ConnectionManager.shared
        // Files from Finder come with sandbox access; keep it while they're queued.
        for url in urls { _ = url.startAccessingSecurityScopedResource() }
        connection.files.send(urls)

        let count = urls.count == 1 ? "\u{201C}\(urls[0].lastPathComponent)\u{201D}" : "\(urls.count) files"
        let phone = connection.phone?.deviceName ?? connection.pairing.devices.first?.name ?? "your phone"
        if connection.state.isConnected {
            connection.notifications.showBanner(title: "Sending to \(phone)", body: count)
        } else {
            connection.notifications.showBanner(title: "Waiting for \(phone)",
                                                body: "\(count) will be sent when the phone connects.")
        }
    }
}
