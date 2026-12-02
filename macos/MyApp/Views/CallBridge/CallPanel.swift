import AppKit
import SwiftUI

/// A small floating panel for the current call. It stays above other
/// windows on every Space and doesn't take focus from the app you're in.
final class CallPanelController {
    private let service: CallService
    private var panel: NSPanel?

    init(service: CallService) {
        self.service = service
    }

    func show() {
        let panel = self.panel ?? makePanel()
        self.panel = panel
        position(panel)
        panel.orderFrontRegardless()
    }

    func hide() {
        panel?.orderOut(nil)
    }

    private func makePanel() -> NSPanel {
        let panel = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 340, height: 96),
                            styleMask: [.nonactivatingPanel, .fullSizeContentView, .borderless],
                            backing: .buffered, defer: false)
        panel.isFloatingPanel = true
        panel.level = .statusBar
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary]
        panel.isMovableByWindowBackground = true
        panel.backgroundColor = .clear
        panel.isOpaque = false
        panel.hasShadow = true
        panel.hidesOnDeactivate = false
        let hosting = NSHostingView(rootView: CallPanelView(service: service))
        hosting.sizingOptions = [.preferredContentSize]
        panel.contentView = hosting
        return panel
    }

    /// Top-right of the main screen, under the menu bar.
    private func position(_ panel: NSPanel) {
        guard let screen = NSScreen.main else { return }
        let size = panel.contentView?.fittingSize ?? panel.frame.size
        let frame = screen.visibleFrame
        panel.setFrame(NSRect(x: frame.maxX - size.width - 16, y: frame.maxY - size.height - 12,
                              width: size.width, height: size.height), display: true)
    }
}

struct CallPanelView: View {
    let service: CallService

    var body: some View {
        if let call = service.current {
            HStack(spacing: 12) {
                CallerAvatar(call: call, image: service.photo(for: call), size: 44)

                VStack(alignment: .leading, spacing: 2) {
                    Text(call.displayName)
                        .font(.headline)
                        .lineLimit(1)
                    Group {
                        if call.state == .ringing {
                            Text(call.direction == .incoming ? "Incoming call" : "Calling…")
                        } else if let since = service.activeSince {
                            Text(timerInterval: since...Date.distantFuture, countsDown: false)
                                .monospacedDigit()
                        }
                    }
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                if call.state == .ringing && call.direction == .incoming {
                    CallButton(symbol: "phone.down.fill", color: .red, help: "Decline",
                               busy: service.pendingAction == "decline", action: service.decline)
                    CallButton(symbol: "phone.fill", color: .green, help: "Answer on phone",
                               busy: service.pendingAction == "answer", action: service.answer)
                } else {
                    CallButton(symbol: "phone.down.fill", color: .red, help: "End call",
                               busy: service.pendingAction == "end", action: service.end)
                }
            }
            .padding(14)
            .frame(width: 340)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(.white.opacity(0.08)))
            .environment(\.colorScheme, .dark)
        }
    }
}

struct CallButton: View {
    let symbol: String
    let color: Color
    let help: String
    var busy = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ZStack {
                Circle().fill(color)
                if busy {
                    ProgressView().controlSize(.small).tint(.white)
                } else {
                    Image(systemName: symbol)
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                }
            }
            .frame(width: 40, height: 40)
        }
        .buttonStyle(.plain)
        .disabled(busy)
        .help(help)
    }
}

struct CallerAvatar: View {
    let call: PhoneCall
    let image: NSImage?
    let size: CGFloat

    var body: some View {
        Group {
            if let image {
                Image(nsImage: image).resizable().scaledToFill()
            } else {
                ZStack {
                    Circle().fill(.quaternary)
                    if let initial = call.name?.first {
                        Text(String(initial)).font(.system(size: size * 0.42, weight: .medium))
                    } else {
                        Image(systemName: "person.fill").font(.system(size: size * 0.4))
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
    }
}
