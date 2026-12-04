import Foundation
import Observation
import Security
import os

// MARK: - Protocol

/// `mirror_helper`: Mac → phone. Where the helper listens, and the token it was started with.
nonisolated struct MirrorHelperPayload: Codable, Sendable {
    let port: Int
    let token: String
}

/// `mirror_helper_state`: phone → Mac. Whether the phone app is connected to its helper.
nonisolated struct MirrorHelperStatePayload: Codable, Sendable {
    /// none, connecting, ready, gone
    let state: String
    let desktop: Bool?
    let message: String?
}

nonisolated enum RemoteControlMessage {
    static let helper = "mirror_helper"
    static let helperStop = "mirror_helper_stop"
    static let helperState = "mirror_helper_state"
    static let capability = "remote_control"
    static let desktopCapability = "desktop_mode"
}

// MARK: - adb

/// Runs the adb bundled in Tellora.app/Contents/Helpers. It runs inside the app's
/// sandbox (USB entitlement; HOME is the app container, where adb keeps its key).
nonisolated struct ADB: Sendable {
    let url: URL

    static var bundled: ADB? {
        let url = Bundle.main.bundleURL.appendingPathComponent("Contents/Helpers/adb")
        return FileManager.default.isExecutableFile(atPath: url.path) ? ADB(url: url) : nil
    }

    struct Output: Sendable {
        let status: Int32
        let text: String
    }

    struct TimedOut: LocalizedError {
        var errorDescription: String? { "adb didn't answer in time." }
    }

    /// Runs adb with [args] and returns its exit status and combined output.
    /// Output goes to a file, not a pipe: `adb start-server` leaves a daemon
    /// running that would otherwise hold the pipe open.
    func run(_ args: [String], timeout: TimeInterval = 20) async throws -> Output {
        try await Task.detached(priority: .userInitiated) {
            let outURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("adb-\(UUID().uuidString).txt")
            FileManager.default.createFile(atPath: outURL.path, contents: nil)
            defer { try? FileManager.default.removeItem(at: outURL) }
            let out = try FileHandle(forWritingTo: outURL)
            defer { try? out.close() }

            let process = Process()
            process.executableURL = url
            process.arguments = args
            var env = ProcessInfo.processInfo.environment
            env["HOME"] = NSHomeDirectory()   // the sandbox container: adb keeps ~/.android/adbkey here
            env["ADB_MDNS"] = "0"
            process.environment = env
            process.standardOutput = out
            process.standardError = out
            process.standardInput = FileHandle.nullDevice
            try process.run()

            let deadline = Date.now.addingTimeInterval(timeout)
            while process.isRunning {
                if Date.now > deadline {
                    process.terminate()
                    throw TimedOut()
                }
                try await Task.sleep(for: .milliseconds(50))
            }
            let data = (try? Data(contentsOf: outURL)) ?? Data()
            return Output(status: process.terminationStatus, text: String(decoding: data, as: UTF8.self))
        }.value
    }
}

/// `adb devices -l` parsing and the choice of phone. Pure, for testing.
nonisolated enum ADBDevices {
    struct Device: Equatable, Sendable {
        let serial: String
        /// device, unauthorized, offline, no permissions, …
        let state: String
        let model: String?
    }

    static func parse(_ text: String) -> [Device] {
        var devices: [Device] = []
        for line in text.split(whereSeparator: \.isNewline) {
            let trimmed = line.trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty || trimmed.hasPrefix("List of devices") || trimmed.hasPrefix("*") { continue }
            let fields = trimmed.split(whereSeparator: { $0 == " " || $0 == "\t" }).map(String.init)
            guard fields.count >= 2 else { continue }
            var state = fields[1]
            if state == "no", fields.count > 2, fields[2].hasPrefix("permissions") { state = "no permissions" }
            let model = fields.first { $0.hasPrefix("model:") }.map { String($0.dropFirst("model:".count)) }
            devices.append(Device(serial: fields[0], state: state, model: model))
        }
        return devices
    }

    /// Letters and digits only, upper-cased: "samsung SM-S921E" and adb's "SM_S921E" compare equal on the model part.
    static func normalize(_ model: String) -> String {
        String(model.uppercased().unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) })
    }

    /// The paired phone's device among [devices]: the one whose model matches
    /// [phoneModel] (the phone's `hello.model`, "<manufacturer> <model>"), else the only one.
    static func choose(_ devices: [Device], phoneModel: String?) -> Device? {
        let usable = devices.filter { $0.state == "device" || $0.state == "unauthorized" }
        if let phoneModel {
            let wanted = normalize(phoneModel)
            let matches = usable.filter { device in
                guard let model = device.model.map(normalize), !model.isEmpty else { return false }
                return wanted.hasSuffix(model)
            }
            if matches.count == 1 { return matches[0] }
            if let ready = matches.first(where: { $0.state == "device" }) { return ready }
        }
        return usable.count == 1 ? usable[0] : nil
    }

    /// The shell command that starts the helper, detached so it survives unplugging USB.
    /// The class name is split so `pkill` (which removes an older helper) can't match this shell itself.
    static func launchCommand(apkPath: String, token: String, port: Int) -> String {
        "pkill -f 'tellora.android.helper.Helpe[r]'; " +
        "H=com.tellora.android.helper; " +
        "CLASSPATH='\(apkPath)' setsid nohup app_process / \"$H.Helper\" \(token) \(port) " +
        ">/dev/null 2>&1 </dev/null &"
    }
}

// MARK: - Service

/// "Start remote control": starts Tellora's helper on the phone over USB with
/// the bundled adb, then tells the phone app where to find it. After that,
/// mirroring needs no consent dialog and the Mac can control the phone, with
/// or without the cable.
@Observable
final class RemoteControlService {
    enum Phase: Equatable {
        case idle
        case starting(String)
        case needsCable
        case needsAuthorization
        case ready
        case failed(String, hint: String?)
    }

    private(set) var phase: Phase = .idle
    /// The phone app is connected to a running helper.
    private(set) var helperReady = false
    /// When remote control last became ready from "Start", to show the
    /// "you can unplug the cable" hint only right after starting.
    private(set) var readySince: Date?
    /// The helper can create a desktop display.
    private(set) var desktopSupported = false
    /// Why the helper is gone, when it was running before (e.g. the phone restarted).
    private(set) var goneMessage: String?

    @ObservationIgnored private weak var connection: ConnectionManager?
    @ObservationIgnored private var task: Task<Void, Never>?
    @ObservationIgnored private let log = Logger(subsystem: "com.tellora.mac", category: "remote")

    func attach(_ connection: ConnectionManager) { self.connection = connection }

    /// The connected phone app can do remote control.
    var phoneSupportsIt: Bool {
        connection?.phone?.capabilities.contains(RemoteControlMessage.capability) == true
    }

    var isBusy: Bool {
        switch phase {
        case .starting, .needsCable, .needsAuthorization: true
        default: false
        }
    }

    // MARK: Phone messages

    func phoneConnected(_ hello: HelloPayload) {
        desktopSupported = hello.capabilities.contains(RemoteControlMessage.desktopCapability)
    }

    func phoneDisconnected() {
        helperReady = false
    }

    /// Handles `mirror_helper_state`. Returns false for other message types.
    func handle(type: String, raw: String) -> Bool {
        guard type == RemoteControlMessage.helperState else { return false }
        guard let payload = try? MessageCodec.payload(MirrorHelperStatePayload.self, from: raw) else { return true }
        log.info("Phone helper state: \(payload.state, privacy: .public)")
        switch payload.state {
        case "ready":
            helperReady = true
            goneMessage = nil
            desktopSupported = payload.desktop ?? false
            if case .starting = phase {
                phase = .ready
                readySince = .now
            }
        case "connecting":
            break
        case "gone":
            let wasReady = helperReady || phase == .ready
            helperReady = false
            desktopSupported = false
            if wasReady || phase == .idle { goneMessage = payload.message }
            if phase == .ready { phase = .idle }
        default:   // none
            helperReady = false
            desktopSupported = false
            if phase == .ready { phase = .idle }
        }
        return true
    }

    // MARK: Start / stop

    func start() {
        guard task == nil else { return }
        goneMessage = nil
        task = Task {
            await run()
            task = nil
        }
    }

    func cancel() {
        task?.cancel()
        task = nil
        if isBusy { phase = .idle }
    }

    /// Ends the helper on the phone.
    func stopHelper() {
        guard let connection, connection.state.isConnected else { return }
        Task { try? await connection.sendToPhone(RemoteControlMessage.helperStop, EmptyPayload()) }
        helperReady = false
        phase = .idle
    }

    private func run() async {
        guard let connection, connection.state.isConnected else {
            phase = .failed("Your phone isn't connected.", hint: "Open Tellora on the phone, then try again.")
            return
        }
        guard phoneSupportsIt else {
            phase = .failed("Update Tellora on the phone.", hint: "Remote control needs Tellora 2.1 or later on the phone.")
            return
        }
        guard let adb = ADB.bundled else {
            phase = .failed("adb is missing from Tellora.", hint: "Reinstall Tellora.")
            return
        }
        phase = .starting("Starting…")
        do {
            let server = try await adb.run(["start-server"], timeout: 30)
            if server.status != 0 {
                log.error("adb start-server failed: \(server.text, privacy: .public)")
                phase = .failed("adb couldn't start.", hint: server.text.trimmingCharacters(in: .whitespacesAndNewlines))
                return
            }

            // Wait for the phone on USB, and for "Allow USB debugging" to be accepted.
            let deadline = Date.now.addingTimeInterval(180)
            var device: ADBDevices.Device?
            while !Task.isCancelled {
                let list = try await adb.run(["devices", "-l"])
                let devices = ADBDevices.parse(list.text)
                log.info("adb devices: \(devices.map { "\($0.serial) \($0.state)" }.joined(separator: ", "), privacy: .public)")
                if let found = ADBDevices.choose(devices, phoneModel: connection.phone?.model) {
                    if found.state == "device" {
                        device = found
                        break
                    }
                    phase = .needsAuthorization
                } else if devices.contains(where: { $0.state == "no permissions" || $0.state == "offline" }) {
                    phase = .needsAuthorization
                } else {
                    phase = .needsCable
                }
                if Date.now > deadline {
                    phase = .failed(phase == .needsCable ? "No phone found on USB." : "USB debugging wasn't allowed.",
                                    hint: "Plug in the phone with USB, turn on USB debugging in Developer options, and tap Allow.")
                    return
                }
                try await Task.sleep(for: .seconds(2))
            }
            guard let device, !Task.isCancelled else { return }

            phase = .starting("Starting…")
            let paths = try await adb.run(["-s", device.serial, "shell", "pm", "path", "com.tellora.android"])
            guard let apk = paths.text.split(whereSeparator: \.isNewline)
                .map({ $0.trimmingCharacters(in: .whitespaces) })
                .first(where: { $0.hasPrefix("package:") && $0.hasSuffix("base.apk") })?
                .dropFirst("package:".count) else {
                phase = .failed("Tellora isn't installed on the phone on USB.",
                                hint: "Is the phone on USB the one paired with this Mac?")
                return
            }

            let token = Self.randomHex(32)
            let port = Int.random(in: 20_000...45_000)
            let command = ADBDevices.launchCommand(apkPath: String(apk), token: token, port: port)
            let launch = try await adb.run(["-s", device.serial, "shell", command], timeout: 20)
            if launch.status != 0 {
                phase = .failed("The phone couldn't start remote control.", hint: launch.text)
                return
            }
            log.notice("Started the helper on \(device.serial, privacy: .public) port \(port)")

            // Give it a moment to listen, then tell the phone app over the encrypted link.
            try await Task.sleep(for: .milliseconds(800))
            helperReady = false
            try await connection.sendToPhone(RemoteControlMessage.helper, MirrorHelperPayload(port: port, token: token))
            for _ in 0..<40 where !helperReady && !Task.isCancelled {
                try await Task.sleep(for: .milliseconds(250))
            }
            if helperReady {
                phase = .ready
            } else {
                phase = .failed("The phone app couldn't reach remote control.",
                                hint: "Try again. If it keeps failing, restart the phone.")
            }
        } catch is CancellationError {
            return
        } catch {
            log.error("Remote control failed: \(error.localizedDescription, privacy: .public)")
            phase = .failed("Remote control couldn't start.", hint: error.localizedDescription)
        }
    }

    private static func randomHex(_ count: Int) -> String {
        var bytes = [UInt8](repeating: 0, count: count)
        _ = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        return bytes.map { String(format: "%02x", $0) }.joined()
    }
}
