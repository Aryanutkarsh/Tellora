package com.notifybridge.windows.core

import java.net.Inet4Address
import java.net.NetworkInterface

/** One IPv4 address of this PC that a phone might reach. */
data class NetworkAddress(
    val address: String,
    /** Java's interface name, e.g. "wlan2". */
    val interfaceName: String,
    /** The adapter's name as Windows shows it, e.g. "Intel(R) Wi-Fi 6 AX201 160MHz". */
    val displayName: String,
    val kind: Kind,
) {
    enum class Kind(val label: String) { WIFI("Wi-Fi"), ETHERNET("Ethernet"), OTHER("Network") }
}

/**
 * Finds this PC's addresses for the pairing QR code. Windows PCs often have
 * several adapters (Hyper-V, WSL, VPNs, Bluetooth); the phone can only reach
 * the one on its Wi-Fi or hotspot, so those virtual ones are skipped and
 * Wi-Fi is preferred.
 */
object NetworkInfo {

    /** Adapters that never face the phone. Matched against the name and description. */
    private val virtualPatterns = listOf(
        "vethernet", "hyper-v", "wsl", "virtualbox", "vbox", "vmware", "bluetooth", "teredo",
        "zerotier", "tailscale", "wireguard", "docker", "isatap", "6to4", "loopback", "npcap",
        "pseudo", "wan miniport", "virtual", "vpn", "utun", "awdl", "llw", "bridge100", "anyconnect",
    ).map { Regex(Regex.escape(it), RegexOption.IGNORE_CASE) } +
        // "tap" as a whole word only: "TAP-Windows Adapter" yes, "adapter" no.
        Regex("\\btap\\b", RegexOption.IGNORE_CASE)

    private val wifiPatterns = listOf("wi-fi", "wifi", "wireless", "802.11", "wlan", "centrino", "killer", "airport")
    private val ethernetPatterns = listOf("ethernet", "gbe", "gigabit", "realtek pcie", "lan", "usb 10/100")

    /** Candidate addresses, best guess first. */
    fun candidates(): List<NetworkAddress> {
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: Exception) {
            Log.w("Network", "Couldn't list network adapters: $e")
            return emptyList()
        }
        return interfaces.asSequence()
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual && !it.isPointToPoint }.getOrDefault(false) }
            .filter { nif -> virtualPatterns.none { it.containsMatchIn(nif.name) || it.containsMatchIn(nif.displayName.orEmpty()) } }
            .flatMap { nif ->
                nif.inetAddresses.toList().asSequence()
                    .filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress && !it.isMulticastAddress }
                    .map { NetworkAddress(it.hostAddress, nif.name, nif.displayName.orEmpty().ifBlank { nif.name }, kindOf(nif)) }
            }
            .sortedByDescending { score(it) }
            .distinctBy { it.address }
            .toList()
    }

    /** The best candidate, or the user's choice if it's still available. */
    fun best(preferred: String? = null): String? {
        val all = candidates()
        return all.firstOrNull { it.address == preferred }?.address ?: all.firstOrNull()?.address
    }

    private fun kindOf(nif: NetworkInterface): NetworkAddress.Kind {
        val text = "${nif.name} ${nif.displayName.orEmpty()}".lowercase()
        return when {
            wifiPatterns.any { it in text } -> NetworkAddress.Kind.WIFI
            ethernetPatterns.any { it in text } || nif.name.startsWith("eth") -> NetworkAddress.Kind.ETHERNET
            // macOS (development): en0 is usually Wi-Fi.
            nif.name == "en0" -> NetworkAddress.Kind.WIFI
            nif.name.startsWith("en") -> NetworkAddress.Kind.ETHERNET
            else -> NetworkAddress.Kind.OTHER
        }
    }

    private fun score(a: NetworkAddress): Int {
        var score = when (a.kind) {
            NetworkAddress.Kind.WIFI -> 30
            NetworkAddress.Kind.ETHERNET -> 20
            NetworkAddress.Kind.OTHER -> 0
        }
        // Home Wi-Fi and phone hotspots use private ranges.
        val parts = a.address.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size == 4) {
            val private = parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31)
            if (private) score += 5
            // 192.168.56.x is VirtualBox's host-only default; 172.17+ often Docker/WSL.
            if (parts[0] == 192 && parts[1] == 168 && parts[2] == 56) score -= 10
        }
        return score
    }
}
