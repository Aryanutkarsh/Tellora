import CoreImage.CIFilterBuiltins
import SwiftUI

/// Shows a single-use QR code for the phone to scan.
struct PairingSheet: View {
    @Environment(ConnectionManager.self) private var connection
    @Environment(\.dismiss) private var dismiss
    @State private var macAddress = NetworkInfo.primaryIPv4()

    private var pairing: PairingStore { connection.pairing }

    private var pairedDevice: PairedDevice? {
        guard let id = pairing.lastPairedDeviceId else { return nil }
        return pairing.devices.first { $0.id == id }
    }

    var body: some View {
        VStack(spacing: 20) {
            if let device = pairedDevice {
                success(device)
            } else if let offer = pairing.offer, !offer.isExpired {
                qrCode(offer)
            } else if macAddress == nil {
                ContentUnavailableView("No network",
                                       systemImage: "wifi.slash",
                                       description: Text("Join your phone's hotspot, then try again."))
            } else {
                expired
            }
        }
        .padding(28)
        .frame(width: 420)
        .onAppear(perform: makeOffer)
        .onDisappear { pairing.cancelPairing() }
    }

    // MARK: States

    private func qrCode(_ offer: PairingOffer) -> some View {
        VStack(spacing: 18) {
            Text("Pair Your Phone")
                .font(.title2.bold())
            Text("Open Tellora on your phone, tap **Pair with PC or Mac**, and scan this code.")
                .multilineTextAlignment(.center)
                .foregroundStyle(.secondary)

            if let image = QRCode.image(for: offer.url) {
                Image(nsImage: image)
                    .interpolation(.none)
                    .resizable()
                    .frame(width: 240, height: 240)
                    .padding(12)
                    .background(.white, in: RoundedRectangle(cornerRadius: 12))
            }

            HStack(spacing: 4) {
                Text("Expires")
                Text(offer.expiresAt, style: .relative)
                Text("· \(offer.host)")
            }
            .font(.caption)
            .foregroundStyle(.secondary)

            Text("The code contains a one-time key. Don't share it.")
                .font(.caption)
                .foregroundStyle(.tertiary)

            HStack {
                Button("Cancel") { dismiss() }
                    .keyboardShortcut(.cancelAction)
                Spacer()
                Button("New Code", action: makeOffer)
            }
        }
        // Refresh when the code expires.
        .task(id: offer.expiresAt) {
            try? await Task.sleep(until: .now + .seconds(max(0, offer.expiresAt.timeIntervalSinceNow)),
                                  clock: .continuous)
            makeOffer()
        }
    }

    private func success(_ device: PairedDevice) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 52))
                .foregroundStyle(.green)
            Text("Paired with \(device.name)")
                .font(.title2.bold())
            Text("Your phone will connect to this Mac automatically, encrypted.")
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Button("Done") { dismiss() }
                .keyboardShortcut(.defaultAction)
                .buttonStyle(.borderedProminent)
        }
    }

    private var expired: some View {
        VStack(spacing: 14) {
            Text("The code expired.")
                .font(.headline)
            HStack {
                Button("Cancel") { dismiss() }
                Button("New Code", action: makeOffer)
                    .buttonStyle(.borderedProminent)
            }
        }
    }

    private func makeOffer() {
        macAddress = NetworkInfo.primaryIPv4()
        guard let macAddress else { return }
        pairing.startPairing(host: macAddress)
    }
}

enum QRCode {
    static func image(for text: String) -> NSImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage,
              let cgImage = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return NSImage(cgImage: cgImage, size: NSSize(width: output.extent.width, height: output.extent.height))
    }
}
