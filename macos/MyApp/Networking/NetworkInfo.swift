import Foundation
import SystemConfiguration

/// Facts about this Mac's network, for display.
nonisolated enum NetworkInfo {

    /// This Mac's IPv4 address on its primary network (e.g. the phone's hotspot).
    static func primaryIPv4() -> String? {
        let interface = primaryInterface() ?? "en0"
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }
        for ptr in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let ifa = ptr.pointee
            guard let addr = ifa.ifa_addr,
                  addr.pointee.sa_family == UInt8(AF_INET),
                  String(cString: ifa.ifa_name) == interface else { continue }
            var buffer = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            getnameinfo(addr, socklen_t(addr.pointee.sa_len), &buffer, socklen_t(buffer.count),
                        nil, 0, NI_NUMERICHOST)
            return String(cString: buffer)
        }
        return nil
    }

    private static func primaryInterface() -> String? {
        guard let store = SCDynamicStoreCreate(nil, "NotifyBridge" as CFString, nil, nil),
              let global = SCDynamicStoreCopyValue(store, "State:/Network/Global/IPv4" as CFString) as? [String: Any]
        else { return nil }
        return global["PrimaryInterface"] as? String
    }
}
