import AppKit
import SwiftUI

/// The "Phone Screen" window: the phone's screen, live. With remote control
/// running it also takes the mouse, trackpad and keyboard, and can show a
/// separate desktop display instead of the phone's screen.
struct MirrorWindow: View {
    @Environment(ConnectionManager.self) private var connection
    @State private var host = VideoHost()
    @AppStorage(MirrorService.Quality.defaultsKey) private var quality: MirrorService.Quality = .smooth

    private var mirror: MirrorService { connection.mirror }
    private var remote: RemoteControlService { connection.remote }

    var body: some View {
        ZStack {
            Color.black
            MirrorVideoView(host: host, layer: mirror.renderer.layer, videoSize: mirror.videoSize,
                            desktop: mirror.mode == .desktop,
                            interactive: mirror.remoteControl && mirror.state == .active,
                            onInput: { mirror.send($0) },
                            onResizeEnd: { mirror.resizeDesktop(points: $0) })
                .opacity(mirror.state == .active ? 1 : 0)
            if mirror.state != .active {
                overlay
                    .padding(24)
            }
        }
        .frame(minWidth: 220, minHeight: 300)
        .navigationTitle(connection.phone?.deviceName ?? "Phone Screen")
        .toolbar { toolbar }
        .onAppear {
            if mirror.state == .idle, connection.state.isConnected { mirror.start() }
        }
        .onDisappear { mirror.stop() }
        .onChange(of: quality) { _, _ in mirror.qualityChanged() }
        .onChange(of: remote.helperReady) { _, ready in
            // Remote control just became available: switch to it (no consent dialog, input works).
            guard ready, connection.state.isConnected, !mirror.remoteControl else { return }
            switch mirror.state {
            case .asking, .active, .failed: mirror.start(mode: .phone)
            case .idle: break
            }
        }
    }

    // MARK: Toolbar

    /// Fits a phone-shaped window: Back, Home and Recents stay visible; Volume,
    /// Power and the picture quality sit in a menu; the display switch is one
    /// labelled button, so nothing gets squeezed into the overflow menu without a name.
    @ToolbarContentBuilder
    private var toolbar: some ToolbarContent {
        if mirror.state == .active {
            ToolbarItemGroup(placement: .primaryAction) {
                if mirror.remoteControl {
                    keyButton("Back", "chevron.backward", AndroidKey.back)
                    keyButton("Home", "circle", AndroidKey.home)
                    keyButton("Recent Apps", "square.on.square", AndroidKey.appSwitch)
                }
                Menu {
                    if mirror.remoteControl {
                        keyButton("Volume Up", "speaker.plus", AndroidKey.volumeUp)
                        keyButton("Volume Down", "speaker.minus", AndroidKey.volumeDown)
                        Divider()
                        keyButton("Power", "power", AndroidKey.power)
                        Divider()
                    }
                    Picker("Quality", selection: $quality) {
                        Text("Smooth (less delay)").tag(MirrorService.Quality.smooth)
                        Text("Sharp").tag(MirrorService.Quality.sharp)
                    }
                    .pickerStyle(.inline)
                } label: {
                    Label("More", systemImage: "ellipsis.circle")
                }
                .help(mirror.remoteControl ? "Volume, Power and quality" : "Quality")
            }
        }
        if remote.helperReady && remote.desktopSupported && mirror.state == .active {
            ToolbarItem(placement: .primaryAction) {
                let toDesktop = mirror.mode == .phone
                Button {
                    switchMode(toDesktop ? .desktop : .phone)
                } label: {
                    Label(toDesktop ? "Switch to Desktop" : "Switch to Phone",
                          systemImage: toDesktop ? "desktopcomputer" : "iphone")
                }
                .help(toDesktop ? "Open a separate desktop (DeX) on the Mac" : "Show the phone's own screen")
            }
        }
    }

    private func keyButton(_ title: String, _ symbol: String, _ code: Int) -> some View {
        Button {
            mirror.send(.key(code))
        } label: {
            Label(title, systemImage: symbol)
        }
        .help(title)
    }

    private func switchMode(_ mode: MirrorService.Mode) {
        guard mode != mirror.mode || mirror.state != .active else { return }
        var points: CGSize?
        if mode == .desktop, let window = host.view?.window {
            // A 16:10 desktop that fits on the screen.
            window.contentResizeIncrements = NSSize(width: 1, height: 1)
            var size = CGSize(width: 1280, height: 800)
            if let screen = window.screen?.visibleFrame {
                let scale = min(1, (screen.width - 40) / size.width, (screen.height - 80) / size.height)
                size = CGSize(width: (size.width * scale).rounded(), height: (size.height * scale).rounded())
            }
            window.setContentSize(size)
            points = size
        }
        mirror.start(mode: mode, desktopPoints: points)
    }

    // MARK: Overlay

    @ViewBuilder
    private var overlay: some View {
        VStack(spacing: 14) {
            switch mirror.state {
            case .asking:
                ProgressView().controlSize(.large)
                if remote.helperReady {
                    Text("Starting…")
                        .font(.title3.weight(.semibold))
                } else {
                    Text("Check your phone")
                        .font(.title3.weight(.semibold))
                    Text("Tap **Start** (or **Start now**) to share the screen with your Mac. Android asks every time.")
                        .multilineTextAlignment(.center)
                        .foregroundStyle(.secondary)
                }
            case .failed(let reason):
                Image(systemName: "rectangle.on.rectangle.slash")
                    .font(.system(size: 36))
                    .foregroundStyle(.secondary)
                Text(reason)
                    .multilineTextAlignment(.center)
                    .foregroundStyle(.secondary)
                startButton
            case .idle:
                Image(systemName: "rectangle.on.rectangle")
                    .font(.system(size: 36))
                    .foregroundStyle(.secondary)
                Text(connection.state.isConnected ? "See your phone's screen here." : "Your phone isn't connected.")
                    .foregroundStyle(.secondary)
                startButton
            case .active:
                EmptyView()
            }
            if connection.state.isConnected, remote.phoneSupportsIt, !remote.helperReady {
                Divider().frame(width: 200).padding(.vertical, 4)
                RemoteControlPanel(compact: false)
            }
        }
        .foregroundStyle(.white)
        .environment(\.colorScheme, .dark)
    }

    private var startButton: some View {
        Button("Start Mirroring") { mirror.start(mode: remote.helperReady ? mirror.mode : .phone) }
            .buttonStyle(.borderedProminent)
            .disabled(!connection.state.isConnected)
    }
}

/// "Start Remote Control" and its progress; in the Phone Screen window and the Overview.
struct RemoteControlPanel: View {
    @Environment(ConnectionManager.self) private var connection
    let compact: Bool

    private var remote: RemoteControlService { connection.remote }

    var body: some View {
        VStack(alignment: compact ? .trailing : .center, spacing: 6) {
            switch remote.phase {
            case .starting(let text):
                status(text, symbol: nil, progress: true)
            case .needsCable:
                status("Plug in your phone with USB", symbol: nil, progress: true)
                if !compact {
                    Text("USB debugging must be on (Settings → Developer options).")
                        .font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
                }
                Button("Cancel") { remote.cancel() }.controlSize(.small)
            case .needsAuthorization:
                status("Allow USB debugging on the phone", symbol: nil, progress: true)
                if !compact {
                    Text("Tap **Allow** on the phone (tick “Always allow from this computer”).")
                        .font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
                }
                Button("Cancel") { remote.cancel() }.controlSize(.small)
            case .ready:
                // The cable hint only makes sense just after starting (the phone
                // is still plugged in); afterwards it just says it's on.
                TimelineView(.periodic(from: .now, by: 5)) { context in
                    let fresh = remote.readySince.map { context.date.timeIntervalSince($0) < 60 } ?? false
                    status(fresh ? "Ready, you can unplug the cable" : "Remote control is on",
                           symbol: "checkmark.circle.fill", progress: false)
                        .foregroundStyle(.green)
                }
            case .failed(let message, let hint):
                Label(message, systemImage: "exclamationmark.triangle.fill")
                    .foregroundStyle(.red)
                    .font(compact ? .caption.weight(.semibold) : .callout.weight(.semibold))
                if let hint, !hint.isEmpty {
                    Text(hint)
                        .font(.caption).foregroundStyle(.secondary)
                        .multilineTextAlignment(compact ? .trailing : .center)
                        .lineLimit(3)
                }
                startButton
            case .idle:
                if let gone = remote.goneMessage, !compact {
                    Text(gone).font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
                }
                if remote.helperReady {
                    if !compact {
                        Label("Remote control is on", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
                    }
                } else {
                    startButton
                }
            }
        }
    }

    private func status(_ text: String, symbol: String?, progress: Bool) -> some View {
        HStack(spacing: 6) {
            if progress { ProgressView().controlSize(.small) }
            if let symbol { Image(systemName: symbol) }
            Text(text)
        }
        .font(compact ? .caption : .callout)
    }

    private var startButton: some View {
        Button {
            remote.start()
        } label: {
            Label("Start Remote Control", systemImage: "cursorarrow.click.2")
        }
        .controlSize(compact ? .small : .regular)
        .buttonStyle(.bordered)
        .help("Control the phone from this Mac, with no screen-sharing prompt. Needs the phone on USB once.")
        .disabled(!connection.state.isConnected || remote.isBusy)
    }
}

/// Lets the window reach the hosting NSView (for its NSWindow).
final class VideoHost {
    weak var view: MirrorInputView?
}

/// Hosts the decoding layer, keeps the window shaped like the phone screen,
/// and turns mouse, trackpad and keyboard into `mirror_input`.
private struct MirrorVideoView: NSViewRepresentable {
    let host: VideoHost
    let layer: CALayer
    let videoSize: CGSize?
    let desktop: Bool
    let interactive: Bool
    let onInput: (MirrorInputPayload) -> Void
    let onResizeEnd: (CGSize) -> Void

    func makeNSView(context: Context) -> MirrorInputView {
        let view = MirrorInputView(videoLayer: layer)
        host.view = view
        return view
    }

    func updateNSView(_ view: MirrorInputView, context: Context) {
        view.videoSize = videoSize
        view.interactive = interactive
        view.desktop = desktop
        view.onInput = onInput
        view.onResizeEnd = onResizeEnd
        if interactive { DispatchQueue.main.async { view.window?.makeFirstResponder(view) } }
        guard let videoSize, videoSize.width > 0, videoSize.height > 0 else { return }
        if desktop {
            // The desktop follows the window, not the other way round.
            DispatchQueue.main.async { view.window?.contentResizeIncrements = NSSize(width: 1, height: 1) }
            return
        }
        // Wait for the view to be in its window, then match the video's shape.
        DispatchQueue.main.async {
            guard let window = view.window, window.contentAspectRatio != videoSize else { return }
            window.contentAspectRatio = videoSize
            let content = window.contentRect(forFrameRect: window.frame)
            let height = content.height
            let width = (height * videoSize.width / videoSize.height).rounded()
            var frame = window.frameRect(forContentRect: NSRect(x: content.minX, y: content.minY,
                                                                width: width, height: height))
            // Keep it on screen after turning sideways.
            if let screen = window.screen?.visibleFrame, frame.width > screen.width {
                let scale = screen.width / frame.width
                frame.size = CGSize(width: frame.width * scale, height: frame.height * scale)
            }
            window.setFrame(frame, display: true, animate: true)
        }
    }
}

/// The video, and the mouse / trackpad / keyboard on top of it.
final class MirrorInputView: NSView {
    private let videoLayer: CALayer
    var videoSize: CGSize?
    var interactive = false
    var desktop = false
    var onInput: ((MirrorInputPayload) -> Void)?
    var onResizeEnd: ((CGSize) -> Void)?

    private var touching = false
    private var scrollX = 0.0
    private var scrollY = 0.0
    private var lastScrollSent = Date.distantPast

    init(videoLayer: CALayer) {
        self.videoLayer = videoLayer
        super.init(frame: .zero)
        wantsLayer = true
        layer?.backgroundColor = .black
        videoLayer.frame = bounds
        videoLayer.autoresizingMask = [.layerWidthSizable, .layerHeightSizable]
        layer?.addSublayer(videoLayer)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    override var isFlipped: Bool { true }
    override var acceptsFirstResponder: Bool { true }
    override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }

    /// Keep the video exactly the view's size. Relying on the layer's
    /// autoresizing left it at a stale, bigger size after zoom / full screen,
    /// which cut off the bottom of the picture (the DeX taskbar).
    override func layout() {
        super.layout()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        videoLayer.frame = bounds
        CATransaction.commit()
        // Zoom and full screen change the size without a live resize: tell the
        // desktop once the size settles.
        if desktop, !inLiveResize, bounds.size != lastReportedSize {
            resizeDebounce?.invalidate()
            resizeDebounce = Timer.scheduledTimer(withTimeInterval: 0.4, repeats: false) { [weak self] _ in
                MainActor.assumeIsolated {
                    guard let self, self.desktop, !self.inLiveResize else { return }
                    self.reportSize()
                }
            }
        }
    }

    override func viewDidEndLiveResize() {
        super.viewDidEndLiveResize()
        if desktop { reportSize() }
    }

    private var lastReportedSize = CGSize.zero
    private var resizeDebounce: Timer?

    private func reportSize() {
        guard bounds.width > 0, bounds.height > 0, bounds.size != lastReportedSize else { return }
        lastReportedSize = bounds.size
        onResizeEnd?(bounds.size)
    }

    private func position(_ event: NSEvent, clamp: Bool) -> CGPoint? {
        guard let videoSize else { return nil }
        let point = convert(event.locationInWindow, from: nil)
        return VideoMapping.normalized(point, bounds: bounds, videoSize: videoSize, clamp: clamp)
    }

    // MARK: Mouse and trackpad → touch

    override func mouseDown(with event: NSEvent) {
        window?.makeFirstResponder(self)
        guard interactive, let p = position(event, clamp: false) else { return }
        touching = true
        onInput?(.touch("down", p))
    }

    override func mouseDragged(with event: NSEvent) {
        guard touching, let p = position(event, clamp: true) else { return }
        onInput?(.touch("move", p))
    }

    override func mouseUp(with event: NSEvent) {
        guard touching else { return }
        touching = false
        if let p = position(event, clamp: true) { onInput?(.touch("up", p)) }
    }

    /// Right click: Back, like a mouse on Android.
    override func rightMouseDown(with event: NSEvent) {
        guard interactive else { return super.rightMouseDown(with: event) }
        onInput?(.key(AndroidKey.back))
    }

    override func scrollWheel(with event: NSEvent) {
        guard interactive, let p = position(event, clamp: true) else { return }
        // Android: positive vertical scroll shows what's above; positive horizontal, what's to the right.
        var dx = Double(event.scrollingDeltaX)
        var dy = Double(event.scrollingDeltaY)
        if event.hasPreciseScrollingDeltas {
            dx /= 24
            dy /= 24
        }
        scrollX -= dx
        scrollY += dy
        let due = Date.now.timeIntervalSince(lastScrollSent) > 0.016
        guard due, abs(scrollX) >= 0.05 || abs(scrollY) >= 0.05 else { return }
        onInput?(.scroll(p, dx: scrollX, dy: scrollY))
        lastScrollSent = .now
        scrollX = 0
        scrollY = 0
    }

    // MARK: Keyboard

    /// Mac virtual key codes → Android key codes.
    private static let specialKeys: [UInt16: Int] = [
        36: AndroidKey.enter, 76: AndroidKey.enter, 51: AndroidKey.del, 117: AndroidKey.forwardDel,
        48: AndroidKey.tab, 123: AndroidKey.dpadLeft, 124: AndroidKey.dpadRight,
        125: AndroidKey.dpadDown, 126: AndroidKey.dpadUp, 115: AndroidKey.moveHome, 119: AndroidKey.moveEnd,
        116: AndroidKey.pageUp, 121: AndroidKey.pageDown,
    ]

    override func keyDown(with event: NSEvent) {
        guard interactive else { return super.keyDown(with: event) }
        let flags = event.modifierFlags.intersection(.deviceIndependentFlagsMask)
        if flags.contains(.command) { return super.keyDown(with: event) }
        if event.keyCode == 53 {
            // Escape: Back on the phone's screen, Escape on the desktop.
            onInput?(.key(desktop ? AndroidKey.escape : AndroidKey.back))
            return
        }
        if let code = Self.specialKeys[event.keyCode] {
            onInput?(.key(code))
            return
        }
        if flags.contains(.control) { return }
        guard let text = event.characters, !text.isEmpty,
              text.unicodeScalars.allSatisfy({ $0.value >= 0x20 && $0.value != 0x7F && !(0xF700...0xF8FF).contains($0.value) })
        else { return }
        onInput?(.text(text))
    }

    /// Edit → Paste (⌘V): types the Mac's clipboard text on the phone.
    @objc func paste(_ sender: Any?) {
        guard interactive, let text = NSPasteboard.general.string(forType: .string), !text.isEmpty else { return }
        onInput?(.text(String(text.prefix(10_000))))
    }
}
