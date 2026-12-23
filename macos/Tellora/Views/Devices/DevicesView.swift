import SwiftUI

struct DevicesView: View {
    @Environment(ConnectionManager.self) private var connection
    @State private var showingPairing = false
    @State private var deviceToRemove: PairedDevice?

    private var pairing: PairingStore { connection.pairing }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                HStack(alignment: .firstTextBaseline) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Devices")
                            .font(.largeTitle.bold())
                        Text("Phones paired with this Mac. Only paired phones can connect.")
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button {
                        showingPairing = true
                    } label: {
                        Label("Pair Phone", systemImage: "qrcode")
                    }
                    .buttonStyle(.borderedProminent)
                }

                if pairing.devices.isEmpty {
                    ContentUnavailableView {
                        Label("No paired phones", systemImage: "iphone.slash")
                    } description: {
                        Text("Pair your phone by scanning a QR code with the Tellora Android app.")
                    } actions: {
                        Button("Pair Phone") { showingPairing = true }
                    }
                    .frame(maxWidth: .infinity, minHeight: 260)
                } else {
                    VStack(spacing: 10) {
                        ForEach(pairing.devices) { device in
                            PairedDeviceRow(device: device,
                                            isConnected: connection.phone?.deviceId == device.id
                                                && connection.state.isConnected,
                                            host: connection.state.host,
                                            appVersion: connection.phone?.appVersion) {
                                deviceToRemove = device
                            }
                        }
                    }
                }
            }
            .padding(28)
        }
        .navigationTitle("Devices")
        .sheet(isPresented: $showingPairing) {
            PairingSheet()
        }
        .confirmationDialog(
            "Remove \(deviceToRemove?.name ?? "this phone")?",
            isPresented: Binding(get: { deviceToRemove != nil }, set: { if !$0 { deviceToRemove = nil } }),
            presenting: deviceToRemove
        ) { device in
            Button("Remove", role: .destructive) { connection.forget(deviceId: device.id) }
        } message: { _ in
            Text("The phone will disconnect and must scan a new QR code to connect again.")
        }
    }
}

private struct PairedDeviceRow: View {
    let device: PairedDevice
    let isConnected: Bool
    let host: String?
    /// Tellora's version on the phone, while connected.
    let appVersion: String?
    let onRemove: () -> Void

    var body: some View {
        HStack(spacing: 16) {
            Image(systemName: "smartphone")
                .font(.system(size: 24))
                .frame(width: 48, height: 48)
                .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))

            VStack(alignment: .leading, spacing: 4) {
                Text(device.name).font(.headline)
                Text(details)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Spacer()

            if isConnected {
                Label("Connected", systemImage: "lock.fill")
                    .foregroundStyle(.green)
                    .help("Connected and encrypted")
            } else if let lastSeen = device.lastSeen {
                Text("Last seen \(lastSeen.formatted(.relative(presentation: .named)))")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            Button("Remove…", action: onRemove)
                .buttonStyle(.borderless)
        }
        .padding()
        .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
    }

    private var details: String {
        var parts = [device.model, "Paired \(device.pairedAt.formatted(date: .abbreviated, time: .omitted))"]
        if isConnected, let host { parts.append(host) }
        if isConnected, let appVersion { parts.append("Tellora \(appVersion)") }
        return parts.joined(separator: " · ")
    }
}
