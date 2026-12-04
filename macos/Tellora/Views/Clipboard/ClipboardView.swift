import SwiftUI

struct ClipboardView: View {
    @Environment(ConnectionManager.self) private var connection

    private var clipboard: ClipboardService { connection.clipboard }

    var body: some View {
        @Bindable var clipboard = clipboard

        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Clipboard")
                        .font(.largeTitle.bold())
                    Text("Copy on one device, paste on the other. Text and images.")
                        .foregroundStyle(.secondary)
                }

                VStack(alignment: .leading, spacing: 14) {
                    Toggle(isOn: $clipboard.autoSend) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Send Mac clipboard to phone automatically")
                            Text("Items marked private by password managers are never sent.")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .toggleStyle(.switch)

                    accessNote

                    Divider()

                    VStack(alignment: .leading, spacing: 4) {
                        Text("From the phone").font(.headline)
                        Text("Select text and tap **Send to computer**, use **Share → Send to computer**, tap **Send clipboard to computer** in Tellora's notification, or just open the Tellora app.")
                            .font(.callout)
                            .foregroundStyle(.secondary)
                    }

                    Button {
                        clipboard.sendPasteboard()
                    } label: {
                        Label("Send Mac Clipboard Now", systemImage: "arrow.up.doc.on.clipboard")
                    }
                    .disabled(!connection.state.isConnected)
                }
                .padding(18)
                .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))

                if !clipboard.history.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text("Recent").font(.title2.bold())
                            Spacer()
                            Button("Clear") { clipboard.clearHistory() }
                                .buttonStyle(.borderless)
                        }
                        VStack(spacing: 0) {
                            ForEach(clipboard.history) { entry in
                                ClipboardRow(entry: entry) { clipboard.copyAgain(entry) }
                                if entry.id != clipboard.history.last?.id { Divider().padding(.leading, 44) }
                            }
                        }
                        .padding(.vertical, 4)
                        .background(.quaternary.opacity(0.4), in: RoundedRectangle(cornerRadius: 14))
                    }
                }
            }
            .padding(28)
        }
        .navigationTitle("Clipboard")
    }

    @ViewBuilder
    private var accessNote: some View {
        switch clipboard.accessBehavior {
        case .alwaysAllow:
            Label("macOS allows Tellora to read the clipboard.", systemImage: "checkmark.circle.fill")
                .font(.caption)
                .foregroundStyle(.green)
        case .alwaysDeny:
            Label("macOS is blocking Tellora from reading the clipboard. Allow it in System Settings → Privacy & Security.",
                  systemImage: "xmark.octagon.fill")
                .font(.caption)
                .foregroundStyle(.red)
        default:
            Label("macOS asks before Tellora reads the clipboard. To stop the prompts, set Tellora to Always Allow in System Settings → Privacy & Security.",
                  systemImage: "info.circle")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }
}

private struct ClipboardRow: View {
    let entry: ClipboardService.Entry
    let copy: () -> Void
    @State private var hovering = false

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: entry.direction == .toPhone ? "arrow.up.right" : "arrow.down.left")
                .foregroundStyle(entry.direction == .toPhone ? .blue : .green)
                .frame(width: 20)
                .padding(.top, 2)
            VStack(alignment: .leading, spacing: 3) {
                if entry.isImage {
                    HStack(alignment: .center, spacing: 10) {
                        if let thumbnail = entry.thumbnail {
                            Image(nsImage: thumbnail)
                                .resizable()
                                .aspectRatio(contentMode: .fit)
                                .frame(maxWidth: 64, maxHeight: 48, alignment: .leading)
                                .clipShape(RoundedRectangle(cornerRadius: 4))
                                .overlay(RoundedRectangle(cornerRadius: 4).strokeBorder(.quaternary))
                        } else {
                            Image(systemName: "photo")
                                .font(.title2)
                                .foregroundStyle(.secondary)
                                .frame(width: 48, height: 36)
                        }
                        VStack(alignment: .leading, spacing: 1) {
                            Text(entry.direction == .toPhone ? "Image to phone" : "Image from phone")
                            if let size = entry.imageSize {
                                Text("\(Int(size.width)) × \(Int(size.height))")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                } else {
                    Text(entry.text)
                        .lineLimit(3)
                        .textSelection(.enabled)
                }
                HStack(spacing: 6) {
                    Text(entry.direction == .toPhone ? "To phone" : "From phone")
                    Text("·")
                    Text(entry.date, format: .dateTime.hour().minute().second())
                    statusLabel
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
            Spacer()
            Button(action: copy) { Image(systemName: "doc.on.doc") }
                .buttonStyle(.borderless)
                .opacity(hovering && (!entry.isImage || entry.png != nil) ? 1 : 0)
                .help("Copy again")
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .onHover { hovering = $0 }
    }

    @ViewBuilder
    private var statusLabel: some View {
        switch entry.status {
        case .sending: Text("· sending…")
        case .delivered: EmptyView()
        case .failed(let reason): Text("· failed: \(reason)").foregroundStyle(.red)
        }
    }
}
