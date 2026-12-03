import AppKit
import SwiftUI

/// The "Phone Screen" window: the phone's screen, live.
struct MirrorWindow: View {
    @Environment(ConnectionManager.self) private var connection

    private var mirror: MirrorService { connection.mirror }

    var body: some View {
        ZStack {
            Color.black
            MirrorVideoView(layer: mirror.renderer.layer, videoSize: mirror.videoSize)
                .opacity(mirror.state == .active ? 1 : 0)
            if mirror.state != .active {
                overlay
                    .padding(24)
            }
        }
        .frame(minWidth: 220, minHeight: 300)
        .navigationTitle(connection.phone?.deviceName ?? "Phone Screen")
        .onAppear {
            if mirror.state == .idle, connection.state.isConnected { mirror.start() }
        }
        .onDisappear { mirror.stop() }
    }

    @ViewBuilder
    private var overlay: some View {
        VStack(spacing: 14) {
            switch mirror.state {
            case .asking:
                ProgressView().controlSize(.large)
                Text("Check your phone")
                    .font(.title3.weight(.semibold))
                Text("Tap **Start** (or **Start now**) to share the screen with your Mac. Android asks every time.")
                    .multilineTextAlignment(.center)
                    .foregroundStyle(.secondary)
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
        }
        .foregroundStyle(.white)
        .environment(\.colorScheme, .dark)
    }

    private var startButton: some View {
        Button("Start Mirroring") { mirror.start() }
            .buttonStyle(.borderedProminent)
            .disabled(!connection.state.isConnected)
    }
}

/// Hosts the decoding layer and keeps the window shaped like the phone screen.
private struct MirrorVideoView: NSViewRepresentable {
    let layer: CALayer
    let videoSize: CGSize?

    func makeNSView(context: Context) -> NSView {
        let view = NSView()
        view.wantsLayer = true
        view.layer?.backgroundColor = .black
        layer.frame = view.bounds
        layer.autoresizingMask = [.layerWidthSizable, .layerHeightSizable]
        view.layer?.addSublayer(layer)
        return view
    }

    func updateNSView(_ view: NSView, context: Context) {
        guard let videoSize, videoSize.width > 0, videoSize.height > 0 else { return }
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
