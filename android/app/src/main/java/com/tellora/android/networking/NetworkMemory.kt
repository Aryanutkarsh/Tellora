package com.tellora.android.networking

/**
 * Pure helpers for finding the computer quickly after a network change:
 * subnet keys, the per-network memory of the computer's address, and the
 * readiness timing rules. No Android calls here, so they are unit-tested on
 * the JVM.
 */

/** IPv4 addresses as Ints (big-endian), and back. */
object Ipv4 {
    fun parse(text: String): Int? {
        val parts = text.trim().split('.')
        if (parts.size != 4) return null
        var value = 0
        for (part in parts) {
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            val octet = part.toInt()
            if (octet > 255) return null
            value = (value shl 8) or octet
        }
        return value
    }

    fun fromBytes(bytes: ByteArray): Int? {
        if (bytes.size != 4) return null
        return bytes.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
    }

    fun format(ip: Int): String =
        "${(ip ushr 24) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 8) and 0xFF}.${ip and 0xFF}"
}

/**
 * One of the phone's local IPv4 networks: [address] is the phone's own
 * address on it, [prefix] the prefix length. [key] (network address and
 * prefix, e.g. "10.63.122.0/24") names the network without needing the
 * Wi-Fi name, which would need the location permission.
 */
data class Subnet(val address: Int, val prefix: Int, val isHotspot: Boolean = false) {
    init {
        require(prefix in 0..32) { "Bad prefix $prefix" }
    }

    private val mask: Int get() = if (prefix == 0) 0 else -1 shl (32 - prefix)

    val network: Int get() = address and mask

    val key: String get() = "${Ipv4.format(network)}/$prefix"

    fun contains(ip: Int): Boolean = (ip and mask) == network

    fun contains(host: String): Boolean = Ipv4.parse(host)?.let { contains(it) } ?: false

    companion object {
        /** The key of the network containing [address] with this [prefix], or null if malformed. */
        fun keyOf(address: String, prefix: Int): String? {
            if (prefix !in 0..32) return null
            return Ipv4.parse(address)?.let { Subnet(it, prefix).key }
        }
    }
}

/**
 * The computer's last address on each network the phone has used: network
 * key ([Subnet.key]) → host, oldest first. Capped at [capacity] networks;
 * remembering a host moves its network to the newest place and drops the
 * oldest beyond the cap.
 */
class HostMemory(entries: List<Pair<String, String>> = emptyList(), val capacity: Int = DEFAULT_CAPACITY) {

    private val map = LinkedHashMap<String, String>()

    init {
        for ((key, host) in entries) put(key, host)
    }

    val entries: List<Pair<String, String>> get() = map.entries.map { it.key to it.value }

    val size: Int get() = map.size

    fun isEmpty(): Boolean = map.isEmpty()

    fun hostFor(key: String): String? = map[key]

    /** Remembers that the computer answered at [host] on the network [key]. */
    fun remember(key: String, host: String) = put(key, host)

    private fun put(key: String, host: String) {
        if (key.isBlank() || host.isBlank()) return
        map.remove(key)
        map[key] = host
        while (map.size > capacity) map.remove(map.keys.first())
    }

    /**
     * Where to look first, in order: the remembered host of each of the
     * phone's current networks ([current], hotspot first), then the global
     * [lastHost]. Each host once; the label says why it is tried.
     */
    fun candidates(current: List<Subnet>, lastHost: String?): List<Candidate> {
        val out = mutableListOf<Candidate>()
        val ordered = current.sortedBy { if (it.isHotspot) 0 else 1 }
        for (subnet in ordered) {
            val host = map[subnet.key] ?: continue
            if (out.none { it.host == host }) out += Candidate(host, subnet.key)
        }
        if (!lastHost.isNullOrBlank() && out.none { it.host == lastHost }) out += Candidate(lastHost, null)
        return out
    }

    /** One line per network: `key=host`, oldest first. */
    fun encode(): String = map.entries.joinToString("\n") { "${it.key}=${it.value}" }

    /** A host to try before scanning. [networkKey] is null for the old global last host. */
    data class Candidate(val host: String, val networkKey: String?)

    companion object {
        const val DEFAULT_CAPACITY = 8

        fun decode(text: String?, capacity: Int = DEFAULT_CAPACITY): HostMemory {
            if (text.isNullOrBlank()) return HostMemory(capacity = capacity)
            val entries = text.lineSequence().mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0 || i == line.length - 1) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
            }.toList()
            return HostMemory(entries, capacity)
        }

        /**
         * Before 2.0.5 only one last host was stored. Files it under the
         * current network that contains it, if any; null means "can't yet"
         * (the phone isn't on that host's network now), so try again later.
         */
        fun migrate(legacyHost: String?, current: List<Subnet>, capacity: Int = DEFAULT_CAPACITY): HostMemory? {
            if (legacyHost.isNullOrBlank()) return HostMemory(capacity = capacity)
            val subnet = current.firstOrNull { it.contains(legacyHost) } ?: return null
            return HostMemory(listOf(subnet.key to legacyHost), capacity)
        }
    }
}

/** Timing rules for reacting to a network change. */
object NetworkReadiness {
    /** Wait at most this long for a new network to get an IPv4 address. */
    const val MAX_WAIT_MS = 6_000L
    /** Pause before the second quick pass after a network change. */
    const val SECOND_PASS_DELAY_MS = 2_000L
    /** A search starting within this time of a network change gets a second quick pass. */
    const val RECENT_CHANGE_MS = 20_000L

    enum class Decision { WAIT, READY, TIMED_OUT }

    /** Whether to keep waiting for a network that is [ready] or not, [elapsedMs] after the change. */
    fun decide(elapsedMs: Long, ready: Boolean, maxWaitMs: Long = MAX_WAIT_MS): Decision = when {
        ready -> Decision.READY
        elapsedMs >= maxWaitMs -> Decision.TIMED_OUT
        else -> Decision.WAIT
    }

    /**
     * Whether a search that found nothing in its quick pass should wait and
     * try once more before the slow wide scan: only right after a network
     * came up (Wi-Fi may still be settling). [lastChangeAt] is 0 if none.
     */
    fun shouldRetryQuickPass(now: Long, lastChangeAt: Long, window: Long = RECENT_CHANGE_MS): Boolean =
        lastChangeAt > 0 && now >= lastChangeAt && now - lastChangeAt <= window
}
