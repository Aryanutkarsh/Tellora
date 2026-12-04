import AVFoundation
import CoreMedia
import Foundation
import Observation
import os

// MARK: - Protocol

/// `mirror_start`: Mac → phone, asks the phone to start sending its screen.
nonisolated struct MirrorStartPayload: Codable, Sendable {
    var maxSize = 1600
    var bitrate = 8_000_000
    var fps = 60
    /// "phone" (the phone's screen) or "desktop" (a new desktop display; needs the helper).
    var mode: String? = nil
    /// Desktop mode: the display's size in pixels and density.
    var width: Int? = nil
    var height: Int? = nil
    var dpi: Int? = nil
}

/// `mirror_resize`: Mac → phone, desktop mode: the window changed size.
nonisolated struct MirrorResizePayload: Codable, Sendable {
    let width: Int
    let height: Int
    let dpi: Int
}

/// `mirror_input`: Mac → phone (remote control). Positions are 0…1 across the video.
nonisolated struct MirrorInputPayload: Codable, Sendable, Equatable {
    /// touch, scroll, key, text, wake
    var kind: String
    var action: String? = nil
    var x: Double? = nil
    var y: Double? = nil
    var dx: Double? = nil
    var dy: Double? = nil
    var code: Int? = nil
    var meta: Int? = nil
    var text: String? = nil

    static func touch(_ action: String, _ point: CGPoint) -> Self {
        MirrorInputPayload(kind: "touch", action: action, x: Double(point.x), y: Double(point.y))
    }
    static func scroll(_ point: CGPoint, dx: Double, dy: Double) -> Self {
        MirrorInputPayload(kind: "scroll", x: Double(point.x), y: Double(point.y), dx: dx, dy: dy)
    }
    static func key(_ code: Int, action: String = "press") -> Self {
        MirrorInputPayload(kind: "key", action: action, code: code)
    }
    static func text(_ text: String) -> Self { MirrorInputPayload(kind: "text", text: text) }
    static let wake = MirrorInputPayload(kind: "wake")
}

/// Android key codes (android.view.KeyEvent) the Mac sends.
nonisolated enum AndroidKey {
    static let home = 3, back = 4, volumeUp = 24, volumeDown = 25, power = 26
    static let dpadUp = 19, dpadDown = 20, dpadLeft = 21, dpadRight = 22
    static let tab = 61, enter = 66, del = 67, escape = 111, forwardDel = 112
    static let pageUp = 92, pageDown = 93, moveHome = 122, moveEnd = 123
    static let appSwitch = 187
}

/// Maps a point in a view showing the video with aspect-fit letterboxing to 0…1
/// across the video. Pure, for testing.
nonisolated enum VideoMapping {
    /// The rectangle the video occupies inside [bounds] (`resizeAspect`).
    static func videoRect(bounds: CGRect, videoSize: CGSize) -> CGRect {
        guard videoSize.width > 0, videoSize.height > 0, bounds.width > 0, bounds.height > 0 else { return bounds }
        let scale = min(bounds.width / videoSize.width, bounds.height / videoSize.height)
        let size = CGSize(width: videoSize.width * scale, height: videoSize.height * scale)
        return CGRect(x: bounds.midX - size.width / 2, y: bounds.midY - size.height / 2,
                      width: size.width, height: size.height)
    }

    /// [point] in a view whose origin is at the top left (flipped), as 0…1 across the
    /// video; nil if it's on the black bars, unless [clamp].
    static func normalized(_ point: CGPoint, bounds: CGRect, videoSize: CGSize, clamp: Bool) -> CGPoint? {
        let rect = videoRect(bounds: bounds, videoSize: videoSize)
        guard rect.width > 0, rect.height > 0 else { return nil }
        var x = (point.x - rect.minX) / rect.width
        var y = (point.y - rect.minY) / rect.height
        if !clamp, !(0...1).contains(x) || !(0...1).contains(y) { return nil }
        x = min(max(x, 0), 1)
        y = min(max(y, 0), 1)
        return CGPoint(x: x, y: y)
    }
}

/// `mirror_state`: phone → Mac.
nonisolated struct MirrorStatePayload: Codable, Sendable {
    /// asking, active, stopped, denied, error
    let state: String
    let width: Int?
    let height: Int?
    let message: String?
    /// "helper" (remote control, no consent) or "projection" (MediaProjection). Phones before 2.1 omit it.
    let source: String?
    /// "phone" or "desktop".
    let mode: String?
}

/// Header of a `mirror_frame` binary frame; the payload is H.264 Annex B.
nonisolated struct MirrorFrameHeader: Codable, Sendable {
    let type: String
    let key: Bool?
    let pts: Int64?
    let w: Int?
    let h: Int?
}

nonisolated enum MirrorMessage {
    static let start = "mirror_start"
    static let stop = "mirror_stop"
    static let keyFrame = "mirror_keyframe"
    static let state = "mirror_state"
    static let frame = "mirror_frame"
    static let input = "mirror_input"
    static let resize = "mirror_resize"
}

// MARK: - Service

/// Shows the phone's screen in a window (view only).
@Observable
final class MirrorService {
    enum State: Equatable {
        case idle
        /// Waiting for the user to allow it on the phone.
        case asking
        case active
        case failed(String)
    }

    enum Mode: String {
        case phone, desktop
    }

    private(set) var state: State = .idle
    /// The video size, for the window's shape.
    private(set) var videoSize: CGSize?
    /// What's being shown: the phone's screen, or the desktop display.
    private(set) var mode: Mode = .phone
    /// True when the phone mirrors through its remote-control helper (input works).
    private(set) var remoteControl = false

    @ObservationIgnored let renderer = H264Renderer()
    @ObservationIgnored private weak var connection: ConnectionManager?
    @ObservationIgnored private var lastKeyFrameRequest = Date.distantPast
    @ObservationIgnored private let log = Logger(subsystem: "com.tellora.mac", category: "mirror")

    // Input goes out one message at a time, in order.
    @ObservationIgnored private var inputContinuation: AsyncStream<MirrorInputPayload>.Continuation?
    @ObservationIgnored private var lastMoveSent = Date.distantPast
    @ObservationIgnored private var pendingMove: MirrorInputPayload?

    // Frame statistics, logged every 5 s while frames arrive.
    @ObservationIgnored private var statsStart = Date.now
    @ObservationIgnored private var statsFrames = 0
    @ObservationIgnored private var statsBytes = 0
    /// When the last input went out, to log how long until the next frame (latency).
    @ObservationIgnored private var inputSentAt: Date?
    /// Keeps App Nap from throttling the app while video is coming in (it stalls
    /// decoding and the heartbeat until the phone gives up on the connection).
    @ObservationIgnored private var activity: NSObjectProtocol?

    private func holdActivity(_ on: Bool) {
        if on, activity == nil {
            activity = ProcessInfo.processInfo.beginActivity(options: [.userInitiated, .latencyCritical],
                                                             reason: "Showing the phone's screen")
        } else if !on, let activity {
            ProcessInfo.processInfo.endActivity(activity)
            self.activity = nil
        }
    }

    func attach(_ connection: ConnectionManager) {
        self.connection = connection
        let (stream, continuation) = AsyncStream.makeStream(of: MirrorInputPayload.self, bufferingPolicy: .bufferingNewest(256))
        inputContinuation = continuation
        Task { [weak self] in
            for await input in stream {
                guard let connection = self?.connection else { continue }
                try? await connection.sendToPhone(MirrorMessage.input, input)
            }
        }
    }

    /// Desktop display size for a window of [points]: 1.5 pixels per point at 240 dpi,
    /// so one Android dp is one Mac point.
    static func desktopPixels(for points: CGSize) -> (width: Int, height: Int, dpi: Int) {
        let w = Int((points.width * 1.5).rounded()) / 2 * 2
        let h = Int((points.height * 1.5).rounded()) / 2 * 2
        return (min(max(w, 640), 3840), min(max(h, 480), 2160), 240)
    }

    func start(mode: Mode = .phone, desktopPoints: CGSize? = nil) {
        guard let connection, connection.state.isConnected else {
            state = .failed("Your phone isn't connected.")
            return
        }
        self.mode = mode
        state = .asking
        holdActivity(true)
        renderer.reset()
        var payload = MirrorStartPayload()
        if connection.remote.helperReady { payload.mode = mode.rawValue }
        if mode == .desktop {
            let size = Self.desktopPixels(for: desktopPoints ?? CGSize(width: 1280, height: 800))
            payload.maxSize = 2560
            payload.bitrate = 12_000_000
            payload.width = size.width
            payload.height = size.height
            payload.dpi = size.dpi
        }
        log.info("Starting mirroring (\(mode.rawValue, privacy: .public), helper \(connection.remote.helperReady))")
        Task {
            do {
                try await connection.sendToPhone(MirrorMessage.start, payload)
            } catch {
                state = .failed("Couldn't reach the phone.")
            }
        }
    }

    /// Desktop mode: the window settled on a new size.
    func resizeDesktop(points: CGSize) {
        guard mode == .desktop, state == .active, let connection else { return }
        let size = Self.desktopPixels(for: points)
        log.info("Resizing the desktop to \(size.width)x\(size.height)")
        Task { try? await connection.sendToPhone(MirrorMessage.resize, MirrorResizePayload(width: size.width, height: size.height, dpi: size.dpi)) }
    }

    /// Sends input to the phone (remote control). Finger moves are limited to about 120 a second.
    func send(_ input: MirrorInputPayload) {
        guard remoteControl || input.kind != "touch" else { return }
        if input.kind == "touch", input.action == "move" {
            if Date.now.timeIntervalSince(lastMoveSent) < 0.008 {
                pendingMove = input
                return
            }
            lastMoveSent = .now
        } else if input.kind == "touch", let move = pendingMove {
            // Don't lose the last position before the finger lifts.
            inputContinuation?.yield(move)
        }
        pendingMove = nil
        if input.kind != "touch" || input.action != "move" { inputSentAt = .now }
        inputContinuation?.yield(input)
    }

    /// Sends input regardless of the current state (debug URLs).
    func sendDebugInput(_ input: MirrorInputPayload) {
        inputSentAt = .now
        inputContinuation?.yield(input)
    }

    func stop() {
        guard state != .idle else { return }
        state = .idle
        videoSize = nil
        remoteControl = false
        holdActivity(false)
        renderer.reset()
        guard let connection, connection.state.isConnected else { return }
        Task { try? await connection.sendToPhone(MirrorMessage.stop, EmptyPayload()) }
    }

    func phoneDisconnected() {
        if state != .idle { state = .failed("The phone disconnected.") }
        remoteControl = false
        holdActivity(false)
        renderer.reset()
    }

    /// Handles `mirror_state`. Returns false for other message types.
    func handle(type: String, raw: String) -> Bool {
        guard type == MirrorMessage.state else { return false }
        guard let payload = try? MessageCodec.payload(MirrorStatePayload.self, from: raw) else { return true }
        switch payload.state {
        case "asking":
            if state != .idle { state = .asking }
        case "active":
            // The phone may still be sending after the window closed; tell it to stop.
            if state == .idle {
                if let connection { Task { try? await connection.sendToPhone(MirrorMessage.stop, EmptyPayload()) } }
                return true
            }
            state = .active
            remoteControl = payload.source == "helper"
            if let m = payload.mode.flatMap(Mode.init(rawValue:)) { mode = m }
            log.info("Mirroring active: \(payload.width ?? 0)x\(payload.height ?? 0), source \(payload.source ?? "projection", privacy: .public), mode \(payload.mode ?? "phone", privacy: .public)")
            if let w = payload.width, let h = payload.height { videoSize = CGSize(width: w, height: h) }
        case "denied":
            if state != .idle { state = .failed(payload.message ?? "Screen mirroring wasn't allowed on the phone.") }
        case "stopped":
            if state != .idle { state = .failed("Mirroring was stopped on the phone.") }
        default:
            if state != .idle { state = .failed(payload.message ?? "The phone couldn't mirror its screen.") }
        }
        return true
    }

    /// Handles a `mirror_frame` binary frame. Returns false for other frames.
    func handleFrame(header: Data, payload: Data) -> Bool {
        guard let frame = try? JSONDecoder().decode(MirrorFrameHeader.self, from: header),
              frame.type == MirrorMessage.frame else { return false }
        guard state == .active || state == .asking else { return true }
        if state == .asking { state = .active }
        if let w = frame.w, let h = frame.h {
            let size = CGSize(width: w, height: h)
            if videoSize != size { videoSize = size }
        }
        if !renderer.enqueue(annexB: payload, pts: frame.pts ?? 0) {
            requestKeyFrame()
        }
        countFrame(bytes: payload.count, key: frame.key == true)
        return true
    }

    private func countFrame(bytes: Int, key: Bool) {
        if let sent = inputSentAt {
            inputSentAt = nil
            log.info("First frame \(Int(Date.now.timeIntervalSince(sent) * 1000)) ms after input (\(bytes) bytes)")
        }
        statsFrames += 1
        statsBytes += bytes
        let elapsed = Date.now.timeIntervalSince(statsStart)
        if elapsed >= 5 {
            log.info("Mirror frames: \(String(format: "%.1f", Double(self.statsFrames) / elapsed), privacy: .public) fps, \(self.statsBytes * 8 / Int(elapsed * 1000)) kbit/s, \(Int(self.videoSize?.width ?? 0))x\(Int(self.videoSize?.height ?? 0))")
            statsStart = .now
            statsFrames = 0
            statsBytes = 0
        }
    }

    /// Asks for a fresh key frame (after a decode error), at most once a second.
    private func requestKeyFrame() {
        guard Date.now.timeIntervalSince(lastKeyFrameRequest) > 1, let connection else { return }
        lastKeyFrameRequest = .now
        log.info("Requesting a key frame")
        Task { try? await connection.sendToPhone(MirrorMessage.keyFrame, EmptyPayload()) }
    }
}

// MARK: - Decoding and display

/// Turns H.264 Annex B frames into sample buffers for a hardware-decoding display layer.
final class H264Renderer {
    let layer = AVSampleBufferDisplayLayer()
    private var format: CMVideoFormatDescription?
    private var sps: Data?
    private var pps: Data?
    /// A frame was dropped; skip to the next key frame.
    private var needsKeyFrame = false

    init() {
        layer.videoGravity = .resizeAspect
        layer.backgroundColor = CGColor.black
    }

    func reset() {
        format = nil
        sps = nil
        pps = nil
        needsKeyFrame = false
        flush()
    }

    /// Returns false when the frame couldn't be shown (a key frame is needed).
    func enqueue(annexB: Data, pts: Int64) -> Bool {
        var units: [Data] = []
        var newSPS: Data?
        var newPPS: Data?
        for nal in Self.nalUnits(annexB) {
            guard let first = nal.first else { continue }
            switch first & 0x1F {
            case 7: newSPS = nal
            case 8: newPPS = nal
            default: units.append(nal)
            }
        }
        if let newSPS, let newPPS, newSPS != sps || newPPS != pps {
            sps = newSPS
            pps = newPPS
            format = Self.makeFormat(sps: newSPS, pps: newPPS)
        }
        guard let format else { return false }
        guard !units.isEmpty else { return true }
        // While the layer can't take more (not on screen, or behind), drop frames
        // rather than queue them, then restart at a key frame.
        let isKey = units.contains { ($0.first ?? 0) & 0x1F == 5 }
        if !isReadyForMoreMediaData {
            needsKeyFrame = true
            return false
        }
        if needsKeyFrame {
            guard isKey else { return false }
            needsKeyFrame = false
        }

        // AVCC: each NAL unit with a 4-byte big-endian length.
        var avcc = Data(capacity: annexB.count + units.count * 4)
        for nal in units {
            var length = UInt32(nal.count).bigEndian
            withUnsafeBytes(of: &length) { avcc.append(contentsOf: $0) }
            avcc.append(nal)
        }
        guard let sample = Self.makeSample(avcc, format: format, pts: pts) else { return false }

        if status == .failed {
            flush()
            return false
        }
        if #available(macOS 15.0, *) {
            layer.sampleBufferRenderer.enqueue(sample)
        } else {
            layer.enqueue(sample)
        }
        return true
    }

    private var isReadyForMoreMediaData: Bool {
        if #available(macOS 15.0, *) { return layer.sampleBufferRenderer.isReadyForMoreMediaData }
        return layer.isReadyForMoreMediaData
    }

    private var status: AVQueuedSampleBufferRenderingStatus {
        if #available(macOS 15.0, *) { return layer.sampleBufferRenderer.status }
        return layer.status
    }

    private func flush() {
        if #available(macOS 15.0, *) {
            layer.sampleBufferRenderer.flush(removingDisplayedImage: false, completionHandler: nil)
        } else {
            layer.flush()
        }
    }

    /// Splits Annex B data on 00 00 01 / 00 00 00 01 start codes.
    static func nalUnits(_ data: Data) -> [Data] {
        let bytes = [UInt8](data)
        var units: [Data] = []
        var start: Int?
        var i = 0
        while i + 2 < bytes.count {
            if bytes[i] == 0, bytes[i + 1] == 0, bytes[i + 2] == 1 {
                if let s = start {
                    var end = i
                    if end > s, bytes[end - 1] == 0 { end -= 1 }   // 4-byte start code
                    if end > s { units.append(Data(bytes[s..<end])) }
                }
                i += 3
                start = i
            } else {
                i += 1
            }
        }
        if let s = start, s < bytes.count { units.append(Data(bytes[s...])) }
        return units
    }

    private static func makeFormat(sps: Data, pps: Data) -> CMVideoFormatDescription? {
        var format: CMVideoFormatDescription?
        let status = sps.withUnsafeBytes { spsBuf in
            pps.withUnsafeBytes { ppsBuf in
                let pointers = [spsBuf.bindMemory(to: UInt8.self).baseAddress!,
                                ppsBuf.bindMemory(to: UInt8.self).baseAddress!]
                let sizes = [sps.count, pps.count]
                return CMVideoFormatDescriptionCreateFromH264ParameterSets(
                    allocator: kCFAllocatorDefault, parameterSetCount: 2,
                    parameterSetPointers: pointers, parameterSetSizes: sizes,
                    nalUnitHeaderLength: 4, formatDescriptionOut: &format)
            }
        }
        return status == noErr ? format : nil
    }

    private static func makeSample(_ data: Data, format: CMVideoFormatDescription, pts: Int64) -> CMSampleBuffer? {
        var block: CMBlockBuffer?
        guard CMBlockBufferCreateWithMemoryBlock(
            allocator: kCFAllocatorDefault, memoryBlock: nil, blockLength: data.count,
            blockAllocator: kCFAllocatorDefault, customBlockSource: nil, offsetToData: 0,
            dataLength: data.count, flags: kCMBlockBufferAssureMemoryNowFlag, blockBufferOut: &block) == noErr,
              let block else { return nil }
        let copied = data.withUnsafeBytes { buf in
            CMBlockBufferReplaceDataBytes(with: buf.baseAddress!, blockBuffer: block,
                                          offsetIntoDestination: 0, dataLength: data.count)
        }
        guard copied == noErr else { return nil }

        var sample: CMSampleBuffer?
        var timing = CMSampleTimingInfo(duration: .invalid,
                                        presentationTimeStamp: CMTime(value: pts, timescale: 1_000_000),
                                        decodeTimeStamp: .invalid)
        var size = data.count
        guard CMSampleBufferCreateReady(
            allocator: kCFAllocatorDefault, dataBuffer: block, formatDescription: format,
            sampleCount: 1, sampleTimingEntryCount: 1, sampleTimingArray: &timing,
            sampleSizeEntryCount: 1, sampleSizeArray: &size, sampleBufferOut: &sample) == noErr,
              let sample else { return nil }

        // Show each frame as soon as it's decoded: this is live video, not a movie.
        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary: true),
           CFArrayGetCount(attachments) > 0 {
            let dict = unsafeBitCast(CFArrayGetValueAtIndex(attachments, 0), to: CFMutableDictionary.self)
            CFDictionarySetValue(dict,
                                 Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
                                 Unmanaged.passUnretained(kCFBooleanTrue).toOpaque())
        }
        return sample
    }
}
