import AppKit
import ServiceManagement
import SwiftUI

struct SettingsView: View {
    @Environment(ConnectionManager.self) private var connection
    @AppStorage("showMenuBarExtra") private var showMenuBarExtra = true
    @AppStorage(MirrorService.Quality.defaultsKey) private var mirrorQuality: MirrorService.Quality = .smooth
    @State private var launchAtLogin = SMAppService.mainApp.status == .enabled
    @State private var launchError: String?
    @State private var macAddress = NetworkInfo.primaryIPv4()
    @State private var choosingApps = false

    var body: some View {
        @Bindable var notifications = connection.notifications
        @Bindable var calls = connection.calls
        @Bindable var clipboard = connection.clipboard

        Form {
            Section("General") {
                Toggle("Open Tellora at login", isOn: $launchAtLogin)
                    .onChange(of: launchAtLogin) { _, enabled in setLaunchAtLogin(enabled) }
                if SMAppService.mainApp.status == .requiresApproval {
                    Text("Approve Tellora in System Settings → General → Login Items.")
                        .font(.caption)
                        .foregroundStyle(.orange)
                }
                if let launchError {
                    Text(launchError).font(.caption).foregroundStyle(.red)
                }
                Toggle("Show in menu bar", isOn: $showMenuBarExtra)
                Text("With the menu bar icon, Tellora keeps running when you close its window.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            Section("Connection") {
                LabeledContent("Status", value: connection.state.title)
                LabeledContent("This Mac", value: macAddress.map { "\($0), port \(String(ProtocolInfo.port))" } ?? "Not on a network")
                LabeledContent("Paired phones", value: "\(connection.pairing.devices.count)")
                Button("Restart Connection") { connection.restart() }
            }

            Section("Notifications") {
                Toggle("Show banners for phone notifications", isOn: $notifications.bannersEnabled)
                LabeledContent("Apps on the Mac") {
                    Button("Choose Apps…") { choosingApps = true }
                }
                Toggle("Alert when the phone's battery is low or full", isOn: $notifications.batteryAlertsEnabled)
            }

            Section("CallBridge") {
                Toggle("Show the floating call panel", isOn: $calls.panelEnabled)
                Text("Missed calls appear as banners when notification banners are on.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            Section("Clipboard") {
                Toggle("Send Mac clipboard to phone automatically", isOn: $clipboard.autoSend)
            }

            Section("Remote Control") {
                Picker("Quality", selection: $mirrorQuality) {
                    ForEach(MirrorService.Quality.allCases) { Text($0.title).tag($0) }
                }
                .pickerStyle(.segmented)
                .onChange(of: mirrorQuality) { _, _ in connection.mirror.qualityChanged() }
                Text("Smooth: less delay and fewer stalls on a busy network. Sharp: a sharper picture, more data. Applies to the phone's screen and the desktop.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            Section("File Transfer") {
                LabeledContent("Received files", value: "Downloads › Tellora")
                Button("Open Folder") { openDownloads() }
            }

            Section("About") {
                LabeledContent("Version", value: appVersion)
                LabeledContent("Phone app included", value: connection.updater.bundled?.versionName ?? "None")
                LabeledContent("Protocol", value: "v\(ProtocolInfo.version), encrypted (AES-256-GCM)")
                Text("Tellora connects your Android phone to your Mac over your local Wi-Fi or the phone's hotspot. Nothing goes through the internet or a cloud service.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text("Remote control uses Android's adb (Android SDK Platform-Tools, © The Android Open Source Project, Apache License 2.0), bundled in the app, and a phone-side technique from scrcpy (© Genymobile and Romain Vimont, Apache License 2.0).")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Button("adb License and Notices") { openADBNotice() }
                    .controlSize(.small)
            }
        }
        .formStyle(.grouped)
        .sheet(isPresented: $choosingApps) {
            NotificationAppsSheet().environment(connection)
        }
        .navigationTitle("Settings")
        .onAppear {
            launchAtLogin = SMAppService.mainApp.status == .enabled
            macAddress = NetworkInfo.primaryIPv4()
        }
    }

    private func openADBNotice() {
        if let url = Bundle.main.url(forResource: "adb-NOTICE", withExtension: "txt") {
            NSWorkspace.shared.open(url)
        }
    }

    private var appVersion: String {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(version) (\(build))"
    }

    private func setLaunchAtLogin(_ enabled: Bool) {
        do {
            if enabled { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() }
            launchError = nil
        } catch {
            launchError = "Couldn't change the login item: \(error.localizedDescription)"
            launchAtLogin = SMAppService.mainApp.status == .enabled
        }
    }

    private func openDownloads() {
        let home = getpwuid(getuid()).map { URL(fileURLWithPath: String(cString: $0.pointee.pw_dir)) }
            ?? FileManager.default.homeDirectoryForCurrentUser
        let folder = home.appendingPathComponent("Downloads/Tellora", isDirectory: true)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        NSWorkspace.shared.open(folder)
    }
}
