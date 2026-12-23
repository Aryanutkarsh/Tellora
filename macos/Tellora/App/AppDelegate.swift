import AppKit
import os

/// Receives files to send to the phone from Finder: the "Send to Phone"
/// service (right-click → Services), Open With → Tellora, and files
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

    func applicationWillTerminate(_ notification: Notification) {
        ConnectionManager.shared.prepareForQuit()
        // Give the close frames a moment to leave before the process exits.
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
    }

    /// Open With → Tellora, and drops on the Dock icon; also `tellora-mac://` debug commands.
    func application(_ application: NSApplication, open urls: [URL]) {
        let files = urls.filter(\.isFileURL)
        if !files.isEmpty { SendToPhone.send(files) }
        for url in urls where url.scheme == "tellora-mac" { DebugCommands.run(url) }
    }
}

/// The "Send to Phone" Services menu item (NSServices in Tellora-Info.plist).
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

/// `tellora-mac://` commands for testing remote control from the command line
/// (`open tellora-mac://start-remote`). Off unless
/// `defaults write com.tellora.mac DebugURLs -bool YES`, so a web page can't
/// drive the phone.
///
/// - `start-remote`: the Start Remote Control button
/// - `stop-remote`: ends the helper on the phone
/// - `mirror?mode=phone|desktop`: start mirroring (without a window)
/// - `stop-mirror`
/// - `resize?w=1280&h=800`: desktop mode, as if the window settled at that size (points)
/// - `window`: open the Phone Screen window (needs the main window open)
/// - `key?code=3`: an Android key press
/// - `tap?x=0.5&y=0.5`: a tap at 0…1 across the screen
/// - `swipe?x0=0.5&y0=0.8&x1=0.5&y1=0.3`
/// - `scroll?x=0.5&y=0.5&dy=-2`
/// - `text?t=hello`
/// - `wake`
/// - `update-phone?force=1`: Update Phone App; `force` sends it even if the phone has the same version
enum DebugCommands {
    static func run(_ url: URL) {
        let log = Logger(subsystem: "com.tellora.mac", category: "debug")
        guard UserDefaults.standard.bool(forKey: "DebugURLs") else {
            log.notice("Ignored \(url.absoluteString, privacy: .public): debug URLs are off")
            return
        }
        let connection = ConnectionManager.shared
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func value(_ name: String) -> String? { items.first { $0.name == name }?.value }
        func number(_ name: String, _ fallback: Double) -> Double { value(name).flatMap(Double.init) ?? fallback }
        log.notice("Debug command \(url.absoluteString, privacy: .public)")
        switch url.host() ?? "" {
        case "start-remote":
            connection.remote.start()
        case "stop-remote":
            connection.remote.stopHelper()
        case "mirror":
            connection.mirror.start(mode: value("mode") == "desktop" ? .desktop : .phone)
        case "stop-mirror":
            connection.mirror.stop()
        case "resize":
            connection.mirror.resizeDesktop(points: CGSize(width: number("w", 1280), height: number("h", 800)))
        case "window":
            NotificationCenter.default.post(name: .openMirrorWindow, object: nil)
        case "key":
            connection.mirror.sendDebugInput(.key(Int(number("code", 3))))
        case "tap":
            let p = CGPoint(x: number("x", 0.5), y: number("y", 0.5))
            connection.mirror.sendDebugInput(.touch("down", p))
            connection.mirror.sendDebugInput(.touch("up", p))
        case "swipe":
            let x0 = number("x0", 0.5), y0 = number("y0", 0.8), x1 = number("x1", 0.5), y1 = number("y1", 0.3)
            Task {
                connection.mirror.sendDebugInput(.touch("down", CGPoint(x: x0, y: y0)))
                for i in 1...10 {
                    try? await Task.sleep(for: .milliseconds(20))
                    let t = Double(i) / 10
                    connection.mirror.sendDebugInput(.touch("move", CGPoint(x: x0 + (x1 - x0) * t, y: y0 + (y1 - y0) * t)))
                }
                connection.mirror.sendDebugInput(.touch("up", CGPoint(x: x1, y: y1)))
            }
        case "scroll":
            connection.mirror.sendDebugInput(.scroll(CGPoint(x: number("x", 0.5), y: number("y", 0.5)),
                                                     dx: number("dx", 0), dy: number("dy", -1)))
        case "text":
            connection.mirror.sendDebugInput(.text(value("t") ?? ""))
        case "wake":
            connection.mirror.sendDebugInput(.wake)
        case "update-phone":
            connection.updater.start(force: value("force") == "1")
        default:
            log.notice("Unknown debug command")
        }
    }
}

extension Notification.Name {
    /// Debug: asks the main window to open the Phone Screen window.
    static let openMirrorWindow = Notification.Name("TelloraOpenMirrorWindow")
}
