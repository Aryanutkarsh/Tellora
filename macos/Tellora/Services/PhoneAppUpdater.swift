import Foundation
import Observation
import os

/// `app_update_state`, phone → Mac (see PROTOCOL.md, "Phone app updates").
nonisolated struct AppUpdateStatePayload: Codable, Sendable {
    /// "installing", "confirm", "failed" or "cancelled".
    let state: String
    let message: String?
}

/// The phone app that ships inside this Mac app, in Resources/PhoneApp
/// (put there at build time by scripts/bundle-phone-app.sh).
nonisolated struct BundledPhoneApp: Sendable {
    let url: URL
    let versionName: String
    let versionCode: Int

    static func load(from bundle: Bundle = .main) -> BundledPhoneApp? {
        guard let folder = bundle.resourceURL?.appendingPathComponent("PhoneApp", isDirectory: true),
              let data = try? Data(contentsOf: folder.appendingPathComponent("version.json")),
              let info = try? JSONDecoder().decode(Info.self, from: data) else { return nil }
        let apk = folder.appendingPathComponent("Tellora-Android.apk")
        guard FileManager.default.fileExists(atPath: apk.path) else { return nil }
        return BundledPhoneApp(url: apk, versionName: info.versionName, versionCode: info.versionCode)
    }

    private struct Info: Decodable {
        let versionName: String
        let versionCode: Int
    }
}

/// Keeps Tellora on the phone up to date from the Mac.
///
/// The Mac app carries the phone app. When the connected phone reports an
/// older version in its `hello`, the Mac says so and offers Update Phone App,
/// which sends the app as a file transfer with `"purpose": "app_update"`:
/// - A phone app that lists `app_update` in its capabilities (2.1.11+)
///   installs it. Android asks to confirm on the phone unless it lets Tellora
///   update itself without asking. The phone reports `app_update_state`;
///   success shows as the phone reconnecting with the new version.
/// - An older phone app saves it to Download/Tellora like any file, to be
///   opened there with the Files app.
@Observable
final class PhoneAppUpdater {

    enum Phase: Equatable {
        case idle
        /// Sending the app to the phone (the file transfer has the progress).
        case sending(transferId: String)
        /// The phone is installing it; Tellora on the phone restarts when done.
        case installing
        /// Waiting for the user to tap Update on the phone.
        case confirm
        /// An older phone app saved it to Download/Tellora, to open there.
        case savedOnPhone(fileName: String)
        case failed(String)
    }

    static let capability = "app_update"
    static let stateMessage = "app_update_state"

    let bundled = BundledPhoneApp.load()
    private(set) var phase: Phase = .idle

    @ObservationIgnored weak var connection: ConnectionManager?
    @ObservationIgnored private let log = Logger(subsystem: "com.tellora.mac", category: "update")

    /// The connected phone's Tellora version.
    var phoneVersion: String? { connection?.phone?.appVersion }

    /// True when the connected phone's app is older than the one this Mac carries.
    var phoneIsOutdated: Bool {
        guard let bundled, let phoneVersion else { return false }
        return Self.isOlder(phoneVersion, than: bundled.versionName)
    }

    /// Whether the connected phone app installs updates itself (else it only saves the file).
    var phoneInstallsUpdates: Bool { connection?.phone?.capabilities.contains(Self.capability) == true }

    var isBusy: Bool {
        switch phase {
        case .sending, .installing, .confirm: true
        default: false
        }
    }

    // MARK: - Actions

    /// Sends the bundled phone app to the phone. `force` sends it even when
    /// the phone has the same version (a reinstall, for testing).
    func start(force: Bool = false) {
        guard let bundled, let connection, connection.state.isConnected, !isBusy,
              force || phoneIsOutdated else { return }
        let name = "Tellora-\(bundled.versionName)-Android.apk"
        guard let id = connection.files.sendAppUpdate(bundled.url, name: name) else {
            phase = .failed("This Mac app's copy of the phone app is missing.")
            return
        }
        phase = .sending(transferId: id)
        log.notice("Sending phone app \(bundled.versionName, privacy: .public) to the phone")
    }

    /// Stops sending, or hides a message.
    func dismiss() {
        if case .sending(let id) = phase {
            connection?.files.cancel(id)
        }
        phase = .idle
    }

    // MARK: - Events

    /// A transfer to the phone finished (FileTransferService.onSendFinished).
    func sendFinished(_ transfer: FileTransferService.Transfer) {
        // Only while still sending: the phone's app_update_state may have
        // arrived before the transfer's own completion was processed.
        guard case .sending(let id) = phase, id == transfer.id else { return }
        switch transfer.status {
        case .completed:
            phase = phoneInstallsUpdates ? .installing : .savedOnPhone(fileName: transfer.name)
        case .failed(let why):
            phase = .failed(why)
        case .cancelled:
            phase = .idle
        default:
            break
        }
    }

    /// `app_update_state` from the phone. Returns false for other types.
    func handle(type: String, raw: String) -> Bool {
        guard type == Self.stateMessage else { return false }
        guard let update = try? MessageCodec.payload(AppUpdateStatePayload.self, from: raw) else {
            log.error("Bad \(type, privacy: .public) message")
            return true
        }
        log.notice("Phone app update: \(update.state, privacy: .public) \(update.message ?? "", privacy: .public)")
        switch update.state {
        case "installing": phase = .installing
        case "confirm": phase = .confirm
        case "cancelled": phase = .failed(update.message ?? "The update was cancelled on the phone.")
        default: phase = .failed(update.message ?? "The phone couldn't install the update.")
        }
        return true
    }

    /// The phone connected, maybe after installing an update. Returns a line
    /// for the activity log when an update finished.
    func phoneConnected(_ hello: HelloPayload) -> String? {
        guard let bundled else { return nil }
        let upToDate = !Self.isOlder(hello.appVersion, than: bundled.versionName)
        switch phase {
        case .installing, .confirm, .savedOnPhone:
            guard upToDate else { break }
            phase = .idle
            connection?.notifications.showBanner(title: "Tellora updated on \(hello.deviceName)",
                                                 body: "The phone app is now version \(hello.appVersion).")
            return "Phone app updated to \(hello.appVersion)."
        case .failed:
            if upToDate { phase = .idle }
        case .idle, .sending:
            break
        }
        if !upToDate { remindOnce(hello, bundled: bundled) }
        return nil
    }

    /// One Mac banner per phone and version, so a phone left out of date is noticed.
    private func remindOnce(_ hello: HelloPayload, bundled: BundledPhoneApp) {
        let key = "phoneUpdateReminded"
        let tag = "\(hello.deviceId) \(bundled.versionName)"
        guard UserDefaults.standard.string(forKey: key) != tag else { return }
        UserDefaults.standard.set(tag, forKey: key)
        connection?.notifications.showBanner(
            title: "Update Tellora on \(hello.deviceName)",
            body: "The phone has \(hello.appVersion); this Mac has \(bundled.versionName). Open Tellora and click Update Phone App.")
    }

    // MARK: - Versions

    /// "2.1.9" is older than "2.1.10". A version without numbers ("dev") is never older.
    nonisolated static func isOlder(_ version: String, than other: String) -> Bool {
        guard let a = numbers(version), let b = numbers(other) else { return false }
        for i in 0..<max(a.count, b.count) {
            let x = i < a.count ? a[i] : 0
            let y = i < b.count ? b[i] : 0
            if x != y { return x < y }
        }
        return false
    }

    private nonisolated static func numbers(_ version: String) -> [Int]? {
        let parts = version.split(separator: ".").map { Int($0.prefix { $0.isNumber }) }
        guard let first = parts.first, first != nil else { return nil }
        return parts.map { $0 ?? 0 }
    }
}
