import AppKit
import SwiftUI

/// A floating, notification-style panel for the current call. It stays
/// above other windows on every Space and doesn't take focus.
final class CallPanelController {
    static let size = NSSize(width: 360, height: 104)
    private static let cornerRadius: CGFloat = 18

    private let service: CallService
    private var panel: NSPanel?
    /// Called when the panel body is clicked (opens CallBridge).
    var onOpen: (() -> Void)?

    init(service: CallService) {
        self.service = service
    }

    func show() {
        if let panel, panel.isVisible { return }
        let panel = self.panel ?? makePanel()
        self.panel = panel

        // Slide in from the right edge, like a notification banner.
        let target = targetFrame()
        panel.setFrame(target.offsetBy(dx: target.width + 24, dy: 0), display: false)
        panel.alphaValue = 0
        panel.orderFrontRegardless()
        NSAnimationContext.runAnimationGroup { context in
            context.duration = 0.35
            context.timingFunction = CAMediaTimingFunction(name: .easeOut)
            panel.animator().setFrame(target, display: true)
            panel.animator().alphaValue = 1
        }
    }

    func hide() {
        guard let panel, panel.isVisible else { return }
        let frame = panel.frame
        NSAnimationContext.runAnimationGroup({ context in
            context.duration = 0.25
            panel.animator().setFrame(frame.offsetBy(dx: frame.width + 24, dy: 0), display: true)
            panel.animator().alphaValue = 0
        }, completionHandler: {
            panel.orderOut(nil)
        })
    }

    private func makePanel() -> NSPanel {
        let panel = NSPanel(contentRect: NSRect(origin: .zero, size: Self.size),
                            styleMask: [.nonactivatingPanel, .borderless, .fullSizeContentView],
                            backing: .buffered, defer: false)
        panel.isFloatingPanel = true
        panel.level = .statusBar
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary, .ignoresCycle]
        panel.backgroundColor = .clear
        panel.isOpaque = false
        panel.hasShadow = true
        panel.hidesOnDeactivate = false
        panel.appearance = NSAppearance(named: .darkAqua)

        // Native blur that stays vivid while the app is inactive
        // (SwiftUI materials turn flat grey in a non-key panel).
        let blur = NSVisualEffectView(frame: NSRect(origin: .zero, size: Self.size))
        blur.material = .hudWindow
        blur.blendingMode = .behindWindow
        blur.state = .active
        blur.wantsLayer = true
        blur.layer?.cornerRadius = Self.cornerRadius
        blur.layer?.cornerCurve = .continuous
        blur.layer?.masksToBounds = true
        blur.layer?.borderWidth = 0.5
        blur.layer?.borderColor = NSColor.white.withAlphaComponent(0.12).cgColor
        blur.autoresizingMask = [.width, .height]

        let hosting = NSHostingView(rootView: CallPanelView(service: service, onOpen: { [weak self] in self?.onOpen?() }))
        hosting.frame = blur.bounds
        hosting.autoresizingMask = [.width, .height]
        hosting.sizingOptions = []   // fixed size; never resize the panel
        blur.addSubview(hosting)

        panel.contentView = blur
        return panel
    }

    /// Top-right of the screen with the mouse, under the menu bar.
    private func targetFrame() -> NSRect {
        let screen = NSScreen.screens.first { $0.frame.contains(NSEvent.mouseLocation) } ?? NSScreen.main
        let visible = screen?.visibleFrame ?? .zero
        return NSRect(x: visible.maxX - Self.size.width - 14,
                      y: visible.maxY - Self.size.height - 10,
                      width: Self.size.width, height: Self.size.height)
    }
}

struct CallPanelView: View {
    let service: CallService
    let onOpen: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            // Header, like a notification: app icon, app name, time.
            HStack(spacing: 6) {
                Image(nsImage: NSApp.applicationIconImage)
                    .resizable()
                    .frame(width: 16, height: 16)
                Text("NOTIFYBRIDGE · PHONE")
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundStyle(.secondary)
                Spacer()
                Text(statusText)
                    .font(.system(size: 11))
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
            }

            if let call = service.current {
                HStack(spacing: 12) {
                    CallerAvatar(call: call, image: service.photo(for: call), size: 42)

                    VStack(alignment: .leading, spacing: 1) {
                        Text(call.displayName)
                            .font(.system(size: 14, weight: .semibold))
                            .lineLimit(1)
                        // Ticks every second for the call timer.
                        TimelineView(.periodic(from: .now, by: 1)) { _ in
                            Text(subtitle(call))
                                .font(.system(size: 12))
                                .monospacedDigit()
                                .foregroundStyle(call.state == .active ? .green : .secondary)
                                .lineLimit(1)
                        }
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
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(width: CallPanelController.size.width, height: CallPanelController.size.height,
               alignment: .topLeading)
        .contentShape(Rectangle())
        .onTapGesture(perform: onOpen)
        .environment(\.colorScheme, .dark)
    }

    private var statusText: String {
        guard let call = service.current else { return "" }
        switch call.state {
        case .ringing: return call.direction == .incoming ? "Incoming call" : "Calling…"
        case .dialing: return "Outgoing call"
        case .active: return "On call"
        case .ended: return "Ended"
        }
    }

    private func subtitle(_ call: PhoneCall) -> String {
        if call.state == .active, let since = service.activeSince {
            let elapsed = Int(Date.now.timeIntervalSince(since))
            let time = String(format: "%d:%02d", elapsed / 60, elapsed % 60)
            return [time, call.secondaryText].compactMap { $0 }.joined(separator: " · ")
        }
        if call.state == .dialing {
            return ["Calling…", call.secondaryText].compactMap { $0 }.joined(separator: " · ")
        }
        return call.secondaryText ?? (call.direction == .incoming ? "Mobile" : "Outgoing call")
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
