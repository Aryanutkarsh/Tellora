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
}

/// `mirror_state`: phone → Mac.
nonisolated struct MirrorStatePayload: Codable, Sendable {
    /// asking, active, stopped, denied, error
    let state: String
    let width: Int?
    let height: Int?
    let message: String?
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

    private(set) var state: State = .idle
    /// The video size, for the window's shape.
    private(set) var videoSize: CGSize?

    @ObservationIgnored let renderer = H264Renderer()
    @ObservationIgnored private weak var connection: ConnectionManager?
    @ObservationIgnored private var lastKeyFrameRequest = Date.distantPast
    @ObservationIgnored private let log = Logger(subsystem: "com.notifybridge.mac", category: "mirror")

    func attach(_ connection: ConnectionManager) { self.connection = connection }

    func start() {
        guard let connection, connection.state.isConnected else {
            state = .failed("Your phone isn't connected.")
            return
        }
        state = .asking
        renderer.reset()
        Task {
            do {
                try await connection.sendToPhone(MirrorMessage.start, MirrorStartPayload())
            } catch {
                state = .failed("Couldn't reach the phone.")
            }
        }
    }

    func stop() {
        guard state != .idle else { return }
        state = .idle
        videoSize = nil
        renderer.reset()
        guard let connection, connection.state.isConnected else { return }
        Task { try? await connection.sendToPhone(MirrorMessage.stop, EmptyPayload()) }
    }

    func phoneDisconnected() {
        if state != .idle { state = .failed("The phone disconnected.") }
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
        return true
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

    init() {
        layer.videoGravity = .resizeAspect
        layer.backgroundColor = CGColor.black
    }

    func reset() {
        format = nil
        sps = nil
        pps = nil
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
