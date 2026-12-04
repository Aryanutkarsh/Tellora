import AVFoundation
import AppKit
import Foundation
import os

/// The Mac's monotonic clock in seconds (mach_absolute_time, the same clock as
/// `CACurrentMediaTime` and `CADisplayLink` timestamps).
nonisolated enum MonoClock {
    static func now() -> Double { Double(clock_gettime_nsec_np(CLOCK_UPTIME_RAW)) / 1e9 }
}

/// Latency measurement for mirroring, off unless
/// `defaults write com.tellora.mac MirrorTiming -bool YES`.
///
/// The phone stamps each frame header with its monotonic clock (capture,
/// encoded, received by the app, handed to the WebSocket); `mirror_clock`
/// round trips line the two clocks up (the probe with the shortest round trip
/// wins). The Mac adds received (network), handled (main thread), decrypted,
/// enqueued and displayed (the display link sees a new image in the layer).
/// Every 5 s one line with the median and 95th percentile of each stage is
/// logged; raw rows go to `mirror-timing.csv` in the app's temporary folder.
final class MirrorTiming: NSObject {
    nonisolated static var enabled: Bool { UserDefaults.standard.bool(forKey: "MirrorTiming") }

    private let log = Logger(subsystem: "com.tellora.mac", category: "mirror-timing")
    private weak var renderer: H264Renderer?
    private var send: ((Int) -> Void)?

    // Clock offset: phone µs - Mac µs, from the probe with the shortest round trip.
    private var probeSentAt: [Int: Double] = [:]
    private var nextProbe = 0
    private var bestRTT = Double.infinity
    private(set) var offsetUs: Double?
    private var probeTask: Task<Void, Never>?

    struct FrameRecord {
        var n: Int
        var key: Bool
        var bytes: Int
        /// Phone stages, already in Mac seconds.
        var captured, encoded, appReceived, wsSent: Double
        var received, handled, decrypted, enqueued: Double
        var displayed: Double?
        var input: InputRecord?
    }

    struct InputRecord {
        var id: Int
        var event: Double
        var sent: Double
        var appReceived: Double
        var injected: Double
    }

    private var pending: [FrameRecord] = []
    private var window: [FrameRecord] = []
    private var windowStart = MonoClock.now()
    private var droppedOnMac = 0
    private var lastFrameNumber: Int?
    private var phoneGaps = 0
    private var replaced = 0

    // Input ids → when the event happened and when it went out.
    private var nextInputId = 1
    private var inputs: [Int: (event: Double, sent: Double?)] = [:]

    private var displayLink: CADisplayLink?
    private var checking = false
    private let checkQueue = DispatchQueue(label: "com.tellora.mirror-timing")
    private var lastDisplayed: CVPixelBuffer?
    private var displayDetection = true
    private var csv: FileHandle?

    func begin(renderer: H264Renderer, sendProbe: @escaping (Int) -> Void) {
        self.renderer = renderer
        send = sendProbe
        bestRTT = .infinity
        offsetUs = nil
        pending.removeAll()
        window.removeAll()
        windowStart = MonoClock.now()
        lastFrameNumber = nil
        openCSV()
        probeTask?.cancel()
        // 30 probes now, then 5 every 10 s; keep the best.
        probeTask = Task { [weak self] in
            for i in 0..<10_000 {
                guard let self, !Task.isCancelled else { return }
                self.probe()
                let pause: Duration = i < 30 ? .milliseconds(40) : (i % 5 == 4 ? .seconds(10) : .milliseconds(40))
                try? await Task.sleep(for: pause)
            }
        }
        if displayLink == nil, let screen = NSScreen.main {
            let link = screen.displayLink(target: self, selector: #selector(tick(_:)))
            link.add(to: .main, forMode: .common)
            displayLink = link
        }
        log.notice("Timing on")
    }

    func end() {
        probeTask?.cancel()
        probeTask = nil
        displayLink?.invalidate()
        displayLink = nil
        try? csv?.close()
        csv = nil
    }

    private func probe() {
        let n = nextProbe
        nextProbe += 1
        probeSentAt[n] = MonoClock.now()
        send?(n)
    }

    /// `mirror_clock` came back; [receivedAt] is when the network delivered it.
    func clockReply(n: Int, phoneUs: Int64, receivedAt: Double) {
        guard let sent = probeSentAt.removeValue(forKey: n) else { return }
        let rtt = receivedAt - sent
        // Old measurements age: allow a slightly longer round trip after a while.
        if rtt <= bestRTT {
            bestRTT = rtt
            offsetUs = Double(phoneUs) - (sent + receivedAt) / 2 * 1e6
            log.info("Clock offset \(Int(self.offsetUs ?? 0)) µs (round trip \(String(format: "%.1f", rtt * 1000), privacy: .public) ms)")
        }
    }

    private func mac(_ phoneUs: Int64?) -> Double {
        guard let phoneUs, let offsetUs else { return .nan }
        return (Double(phoneUs) - offsetUs) / 1e6
    }

    // MARK: Input

    /// Gives an input a measurement id.
    func tagInput() -> Int {
        let id = nextInputId
        nextInputId += 1
        inputs[id] = (MonoClock.now(), nil)
        if inputs.count > 500 { inputs.removeAll() }
        return id
    }

    func inputSent(id: Int) {
        inputs[id]?.sent = MonoClock.now()
    }

    // MARK: Frames

    func frame(_ h: MirrorFrameHeader, bytes: Int, received: Double, handled: Double, decrypted: Double,
               enqueued: Double, shown: Bool) {
        guard let n = h.n else { return }
        if let last = lastFrameNumber, n > last + 1 { phoneGaps += n - last - 1 }
        lastFrameNumber = n
        if !shown {
            droppedOnMac += 1
            return
        }
        var record = FrameRecord(n: n, key: h.key == true, bytes: bytes,
                                 captured: mac(h.tc), encoded: mac(h.te), appReceived: mac(h.ta), wsSent: mac(h.tw),
                                 received: received, handled: handled, decrypted: decrypted, enqueued: enqueued)
        if let id = h.in, let sent = inputs.removeValue(forKey: id) {
            record.input = InputRecord(id: id, event: sent.event, sent: sent.sent ?? sent.event,
                                       appReceived: mac(h.ar), injected: mac(h.ij))
        }
        pending.append(record)
        if !displayDetection { finish(displayedAt: nil) }
    }

    /// Each display refresh: if the layer shows a new image, the newest frame
    /// enqueued before now is on screen from the next refresh.
    @objc private func tick(_ link: CADisplayLink) {
        guard displayDetection, let renderer else { return }
        guard #available(macOS 14.4, *) else {
            displayDetection = false
            return
        }
        guard let buffer = renderer.video.displayedPixelBuffer() else { return }
        if buffer === lastDisplayed { return }
        if lastDisplayed == nil {
            log.notice("Display refresh \(String(format: "%.1f", 1 / max(link.duration, 0.001)), privacy: .public) Hz")
        }
        lastDisplayed = buffer
        finish(displayedAt: link.targetTimestamp)
    }

    private func finish(displayedAt: Double?, count: Int? = nil) {
        let count = min(count ?? pending.count, pending.count)
        guard count > 0 else { return }
        let now = MonoClock.now()
        // Only the newest frame enqueued before this image appeared reached the
        // screen; older ones were replaced before the next refresh.
        for (i, var r) in pending.prefix(count).enumerated() {
            if i == count - 1 { r.displayed = displayedAt } else { replaced += 1 }
            record(r)
        }
        pending.removeFirst(count)
        if now - windowStart >= 5 { flushWindow(now) }
    }

    private func record(_ r: FrameRecord) {
        window.append(r)
        writeCSV(r)
        if let input = r.input {
            let parts = [
                ("event→sent", input.sent - input.event),
                ("sent→phone", input.appReceived - input.sent),
                ("phone→injected", input.injected - input.appReceived),
                ("injected→captured", r.captured - input.injected),
                ("captured→displayed", r.displayed.map { $0 - r.captured }),
                ("total", r.displayed.map { $0 - input.event }),
            ]
            let text = parts.map { "\($0.0) \(Self.ms($0.1))" }.joined(separator: ", ")
            log.notice("Input \(input.id): \(text, privacy: .public) (\(r.bytes) bytes)")
        }
    }

    private func flushWindow(_ now: Double) {
        let frames = window
        let elapsed = now - windowStart
        window.removeAll()
        windowStart = now
        guard !frames.isEmpty else { return }
        func stage(_ name: String, _ f: (FrameRecord) -> Double?) -> String {
            let values = frames.compactMap(f).filter { $0.isFinite }.sorted()
            guard !values.isEmpty else { return "\(name) –" }
            let med = values[values.count / 2], p95 = values[min(values.count - 1, values.count * 95 / 100)]
            return "\(name) \(Self.ms(med))/\(Self.ms(p95))"
        }
        let keys = frames.filter(\.key)
        let bytes = frames.reduce(0) { $0 + $1.bytes }
        let line = [
            String(format: "%.1f fps %d kbit/s key %d×%d KB", Double(frames.count) / elapsed,
                   Int(Double(bytes) * 8 / elapsed / 1000), keys.count,
                   keys.isEmpty ? 0 : keys.reduce(0) { $0 + $1.bytes } / keys.count / 1024),
            stage("cap→enc", { $0.encoded - $0.captured }),
            stage("enc→app", { $0.appReceived - $0.encoded }),
            stage("app→ws", { $0.wsSent - $0.appReceived }),
            stage("ws→mac", { $0.received - $0.wsSent }),
            stage("mac→main", { $0.handled - $0.received }),
            stage("decrypt", { $0.decrypted - $0.handled }),
            stage("enqueue", { $0.enqueued - $0.decrypted }),
            stage("enq→disp", { r in r.displayed.map { $0 - r.enqueued } }),
            stage("cap→disp", { r in r.displayed.map { $0 - r.captured } }),
            "dropped mac \(droppedOnMac) phone \(phoneGaps), replaced \(replaced)",
        ].joined(separator: ", ")
        droppedOnMac = 0
        phoneGaps = 0
        replaced = 0
        log.notice("Timing (median/p95 ms): \(line, privacy: .public)")
    }

    private static func ms(_ seconds: Double?) -> String {
        guard let seconds, seconds.isFinite else { return "–" }
        return String(format: "%.1f", seconds * 1000)
    }

    // MARK: CSV

    private func openCSV() {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("mirror-timing.csv")
        if !FileManager.default.fileExists(atPath: url.path) {
            FileManager.default.createFile(atPath: url.path, contents: Data(
                "wall,n,key,bytes,captured,encoded,appReceived,wsSent,received,handled,decrypted,enqueued,displayed,input,event,sent,inAppReceived,injected\n".utf8))
        }
        csv = try? FileHandle(forWritingTo: url)
        _ = try? csv?.seekToEnd()
    }

    private func writeCSV(_ r: FrameRecord) {
        guard let csv else { return }
        func f(_ v: Double?) -> String { v.map { $0.isFinite ? String(format: "%.6f", $0) : "" } ?? "" }
        let i = r.input
        let row = [String(format: "%.3f", Date.now.timeIntervalSince1970), "\(r.n)", r.key ? "1" : "0", "\(r.bytes)",
                   f(r.captured), f(r.encoded), f(r.appReceived), f(r.wsSent), f(r.received), f(r.handled),
                   f(r.decrypted), f(r.enqueued), f(r.displayed), i.map { "\($0.id)" } ?? "", f(i?.event), f(i?.sent),
                   f(i?.appReceived), f(i?.injected)].joined(separator: ",") + "\n"
        try? csv.write(contentsOf: Data(row.utf8))
    }
}
