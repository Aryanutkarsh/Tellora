import Darwin
import Foundation
import Network

/// Watches the Mac's network: tells [onChange] when it changes (Wi-Fi
/// joined or left, cable in or out), and lists the Mac's local IPv4
/// addresses for comparing with the phone's networks.
///
/// No Wi-Fi names: reading them needs Location permission on both devices,
/// so networks are compared by address range instead.
final class NetworkWatch {

    private let monitor = NWPathMonitor()
    var onChange: (() -> Void)?

    func start() {
        monitor.pathUpdateHandler = { [weak self] _ in
            MainActor.assumeIsolated { self?.onChange?() }
        }
        monitor.start(queue: .main)
    }

    /// The Mac's IPv4 addresses on Wi-Fi and Ethernet (`en*`), as host-order integers.
    nonisolated static func localAddresses() -> [UInt32] {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let first = list else { return [] }
        defer { freeifaddrs(list) }
        var out: [UInt32] = []
        for entry in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let ifa = entry.pointee
            let flags = Int32(ifa.ifa_flags)
            guard flags & IFF_UP != 0, flags & IFF_RUNNING != 0, flags & IFF_LOOPBACK == 0,
                  String(cString: ifa.ifa_name).hasPrefix("en"),
                  let addr = ifa.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) else { continue }
            let ip = addr.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { UInt32(bigEndian: $0.pointee.sin_addr.s_addr) }
            // Skip self-assigned 169.254.x.x: no network yet.
            if ip >> 16 == 0xA9FE { continue }
            out.append(ip)
        }
        return out
    }

    /// True if [address] is inside [cidr] ("10.38.84.0/24").
    nonisolated static func contains(_ cidr: String, _ address: UInt32) -> Bool {
        let parts = cidr.split(separator: "/")
        guard parts.count == 2, let prefix = Int(parts[1]), (0...32).contains(prefix) else { return false }
        let octets = parts[0].split(separator: ".").compactMap { UInt32($0) }
        guard octets.count == 4, octets.allSatisfy({ $0 <= 255 }) else { return false }
        let network = octets.reduce(0) { $0 << 8 | $1 }
        let mask: UInt32 = prefix == 0 ? 0 : ~UInt32(0) << UInt32(32 - prefix)
        return network & mask == address & mask
    }
}
