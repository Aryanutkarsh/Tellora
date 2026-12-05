import Foundation
import IOKit
import IOKit.usb
import Observation
import os

/// USB mode. While an Android phone with USB debugging allowed is plugged
/// in, runs `adb reverse tcp:8765 tcp:8765`, so port 8765 on the phone itself
/// leads to this Mac's Tellora and the phone app can connect over the cable.
///
/// Wi-Fi is untouched: the listener and Bonjour keep running, and the phone
/// uses Wi-Fi or its hotspot whenever the cable isn't there.
///
/// adb runs only when a USB interface that speaks adb is plugged in (vendor
/// class 0xFF, subclass 0x42, protocol 1), so a Mac with no phone plugged in
/// never starts it. IOKit won't match a vendor class by class alone, so this
/// watches every USB interface and checks those numbers itself.
@Observable
final class USBLink {

    /// Serials of phones whose port is reversed now.
    private(set) var reversed: Set<String> = []

    @ObservationIgnored private var notifyPort: IONotificationPortRef?
    @ObservationIgnored private var iterators: [io_iterator_t] = []
    @ObservationIgnored private var syncTask: Task<Void, Never>?
    @ObservationIgnored private var checkTask: Task<Void, Never>?
    @ObservationIgnored private let log = Logger(subsystem: "com.tellora.mac", category: "usb")

    private static let rule = "tcp:\(ProtocolInfo.port)"

    func start() {
        guard notifyPort == nil, let port = IONotificationPortCreate(kIOMainPortDefault) else { return }
        notifyPort = port
        IONotificationPortSetDispatchQueue(port, .main)
        let context = Unmanaged.passUnretained(self).toOpaque()
        for type in [kIOFirstMatchNotification, kIOTerminatedNotification] {
            let match = IOServiceMatching("IOUSBHostInterface")
            var iterator: io_iterator_t = 0
            let result = IOServiceAddMatchingNotification(port, type, match, { context, iterator in
                _ = USBLink.drain(iterator)
                guard let context else { return }
                let link = Unmanaged<USBLink>.fromOpaque(context).takeUnretainedValue()
                MainActor.assumeIsolated { link.usbChanged() }
            }, context, &iterator)
            guard result == KERN_SUCCESS else {
                log.error("Couldn't watch USB: \(result)")
                continue
            }
            // Draining arms the notification.
            _ = USBLink.drain(iterator)
            iterators.append(iterator)
        }
        if USBLink.adbInterfacePresent() { usbChanged() }
    }

    /// True if a phone with USB debugging on is plugged in now.
    private nonisolated static func adbInterfacePresent() -> Bool {
        var iterator: io_iterator_t = 0
        guard IOServiceGetMatchingServices(kIOMainPortDefault, IOServiceMatching("IOUSBHostInterface"), &iterator) == KERN_SUCCESS
        else { return false }
        defer { IOObjectRelease(iterator) }
        var found = false
        while case let service = IOIteratorNext(iterator), service != 0 {
            defer { IOObjectRelease(service) }
            func number(_ key: String) -> Int? {
                IORegistryEntryCreateCFProperty(service, key as CFString, kCFAllocatorDefault, 0)?
                    .takeRetainedValue() as? Int
            }
            if number("bInterfaceClass") == 0xFF, number("bInterfaceSubClass") == 0x42, number("bInterfaceProtocol") == 1 {
                found = true
            }
        }
        return found
    }

    private nonisolated static func drain(_ iterator: io_iterator_t) -> Int {
        var count = 0
        while case let service = IOIteratorNext(iterator), service != 0 {
            IOObjectRelease(service)
            count += 1
        }
        return count
    }

    /// A USB interface came or went: if it may be a phone's, bring the
    /// reverse rules in line (after a moment, as a device adds its interfaces one by one).
    private func usbChanged() {
        guard USBLink.adbInterfacePresent() || !reversed.isEmpty else { return }
        syncTask?.cancel()
        syncTask = Task { [weak self] in
            // The phone shows "Allow USB debugging?" on first use; keep checking
            // for two minutes while it isn't allowed yet.
            try? await Task.sleep(for: .seconds(1))
            for _ in 0..<60 {
                guard let self, !Task.isCancelled else { return }
                let waiting = await self.sync()
                if !waiting { break }
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }

    /// Reverses the port on every ready phone. Returns true while a phone is
    /// plugged in but not ready yet (not allowed, or still starting).
    private func sync() async -> Bool {
        guard let adb = ADB.bundled else { return false }
        do {
            _ = try await adb.run(["start-server"], timeout: 30)
            let devices = ADBDevices.parse(try await adb.run(["devices", "-l"]).text)
            let ready = Set(devices.filter { $0.state == "device" }.map(\.serial))
            for gone in reversed.subtracting(ready) {
                reversed.remove(gone)
                log.notice("USB: \(gone, privacy: .public) unplugged")
            }
            for serial in ready.subtracting(reversed) {
                let out = try await adb.run(["-s", serial, "reverse", Self.rule, Self.rule])
                if out.status == 0 {
                    reversed.insert(serial)
                    log.notice("USB: the phone can reach Tellora over the cable (\(serial, privacy: .public))")
                } else {
                    log.error("USB: adb reverse failed: \(out.text, privacy: .public)")
                }
            }
            scheduleCheck()
            // Not ready yet: listed but not allowed, or plugged in but not listed yet.
            return devices.contains { $0.state != "device" } || (devices.isEmpty && Self.adbInterfacePresent())
        } catch {
            log.error("USB: \(error.localizedDescription, privacy: .public)")
            return Self.adbInterfacePresent()
        }
    }

    /// While a phone is reversed, re-check every 30 s: restarting the adb
    /// server (e.g. from Terminal) drops the rules.
    private func scheduleCheck() {
        if reversed.isEmpty {
            checkTask?.cancel()
            checkTask = nil
            return
        }
        guard checkTask == nil else { return }
        checkTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(30))
                guard let self, !Task.isCancelled, let adb = ADB.bundled else { return }
                var lost = false
                for serial in self.reversed {
                    let list = try? await adb.run(["-s", serial, "reverse", "--list"])
                    if list?.text.contains(Self.rule) != true {
                        self.reversed.remove(serial)
                        lost = true
                    }
                }
                if lost { _ = await self.sync() }
                if self.reversed.isEmpty {
                    self.checkTask = nil
                    return
                }
            }
        }
    }
}
