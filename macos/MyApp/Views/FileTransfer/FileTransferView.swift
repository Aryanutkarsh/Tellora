import SwiftUI
import UniformTypeIdentifiers

struct FileTransferView: View {
    @Environment(ConnectionManager.self) private var connection
    @State private var dropTargeted = false
    @State private var choosingFiles = false

    private var files: FileTransferService { connection.files }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("File Transfer")
                        .font(.largeTitle.bold())
                    Text("Files from the phone are saved to Downloads › NotifyBridge.")
                        .foregroundStyle(.secondary)
                }

                dropZone

                if !files.transfers.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text("Transfers").font(.title2.bold())
                            Spacer()
                            if files.transfers.contains(where: { $0.status.isFinished }) {
                                Button("Clear Finished") { files.clearFinished() }
                                    .buttonStyle(.borderless)
                            }
                        }
                        VStack(spacing: 0) {
                            ForEach(files.transfers) { transfer in
                                TransferRow(transfer: transfer)
                                if transfer.id != files.transfers.last?.id { Divider().padding(.leading, 52) }
                            }
                        }
                        .padding(.vertical, 4)
                        .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
                    }
                }
            }
            .padding(28)
        }
        .navigationTitle("File Transfer")
        .fileImporter(isPresented: $choosingFiles, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            if case .success(let urls) = result { send(urls) }
        }
    }

    private var dropZone: some View {
        VStack(spacing: 12) {
            Image(systemName: "arrow.up.doc")
                .font(.system(size: 34, weight: .light))
                .foregroundStyle(dropTargeted ? Color.accentColor : .secondary)
            Text(connection.state.isConnected ? "Drop files here to send them to your phone" : "Connect your phone to send files")
                .font(.headline)
            Text("Or share from the phone: Share → Send file to Mac")
                .font(.caption)
                .foregroundStyle(.secondary)
            Button("Choose Files…") { choosingFiles = true }
                .disabled(!connection.state.isConnected)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 30)
        .background(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(style: StrokeStyle(lineWidth: 1.5, dash: [6, 5]))
                .foregroundStyle(dropTargeted ? Color.accentColor : Color.secondary.opacity(0.4))
        )
        .background(dropTargeted ? Color.accentColor.opacity(0.06) : .clear, in: RoundedRectangle(cornerRadius: 14))
        .dropDestination(for: URL.self) { urls, _ in
            guard connection.state.isConnected else { return false }
            send(urls)
            return true
        } isTargeted: { dropTargeted = $0 }
        .animation(.easeOut(duration: 0.15), value: dropTargeted)
    }

    private func send(_ urls: [URL]) {
        // Picked files are security-scoped. Keep access while the app runs so
        // queued and resumed transfers can still read them.
        for url in urls { _ = url.startAccessingSecurityScopedResource() }
        files.send(urls)
    }
}

private struct TransferRow: View {
    @Environment(ConnectionManager.self) private var connection
    let transfer: FileTransferService.Transfer

    var body: some View {
        HStack(spacing: 12) {
            Image(nsImage: NSWorkspace.shared.icon(for: UTType(mimeType: transfer.mimeType) ?? .data))
                .resizable()
                .frame(width: 32, height: 32)

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Image(systemName: transfer.direction == .toPhone ? "arrow.up.right" : "arrow.down.left")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(transfer.direction == .toPhone ? .blue : .green)
                    Text(transfer.name).lineLimit(1).truncationMode(.middle)
                }
                if !transfer.status.isFinished && transfer.status != .queued {
                    ProgressView(value: transfer.fraction)
                        .progressViewStyle(.linear)
                        .controlSize(.small)
                }
                Text(detail)
                    .font(.caption)
                    .foregroundStyle(statusColor)
                    .lineLimit(1)
            }

            Spacer()

            if transfer.status == .completed, transfer.direction == .fromPhone {
                Button { connection.files.revealInFinder(transfer) } label: { Image(systemName: "magnifyingglass") }
                    .buttonStyle(.borderless)
                    .help("Show in Finder")
            } else if !transfer.status.isFinished {
                Button { connection.files.cancel(transfer.id) } label: { Image(systemName: "xmark.circle.fill") }
                    .buttonStyle(.borderless)
                    .foregroundStyle(.secondary)
                    .help("Cancel")
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
    }

    private var size: String { ByteCountFormatter.string(fromByteCount: transfer.size, countStyle: .file) }

    private var detail: String {
        let done = ByteCountFormatter.string(fromByteCount: transfer.transferred, countStyle: .file)
        switch transfer.status {
        case .queued: return "\(size) · Waiting to send"
        case .preparing: return "\(size) · Preparing…"
        case .transferring:
            let speed = transfer.speed > 0
                ? " · \(ByteCountFormatter.string(fromByteCount: Int64(transfer.speed), countStyle: .file))/s" : ""
            return "\(done) of \(size)\(speed)"
        case .verifying: return "\(size) · Verifying…"
        case .completed: return "\(size) · \(transfer.direction == .toPhone ? "Sent" : "Saved to Downloads › NotifyBridge")"
        case .waiting(let why): return "\(done) of \(size) · \(why)"
        case .failed(let why): return "Failed: \(why)"
        case .cancelled: return "Cancelled"
        }
    }

    private var statusColor: Color {
        switch transfer.status {
        case .failed: .red
        case .completed: .secondary
        default: .secondary
        }
    }
}
