package com.tellora.android.networking

import android.os.SystemClock
import android.util.Log
import com.tellora.android.pairing.PairingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Finds the computer on the phone's local networks (Wi-Fi or the phone's
 * hotspot): by its Bonjour announcement ([MacBrowser]) or, failing that,
 * by looking.
 *
 * The phone can open connections to hotspot clients, but the hotspot
 * firewall blocks clients from connecting to the phone, so the phone looks
 * for the computer: first at the addresses that worked on the networks the
 * phone is on now, then at the last address that worked, then by trying
 * the Tellora port on every address of each local subnet. Addresses where a
 * different Tellora computer answered are skipped for a while ([wrongHosts]).
 */
object MacLocator {

    private const val TAG = "Tellora"

    /** Timeout for each remembered address, tried before any scan. */
    private const val REMEMBERED_TIMEOUT_MS = 1_200

    /**
     * USB mode: with the cable in and USB debugging allowed, the Mac runs
     * `adb reverse`, so Tellora's port on the phone itself leads to the Mac.
     */
    const val USB_HOST = "127.0.0.1"

    /** How long to stop trying the cable after it failed to reach the Mac. */
    private const val USB_RETRY_AFTER_MS = 30_000L

    @Volatile private var usbFailedAt = 0L

    fun isUsb(host: String): Boolean = host == USB_HOST

    /** The cable answered but the Mac didn't: use Wi-Fi for a while. */
    fun usbFailed() {
        usbFailedAt = SystemClock.elapsedRealtime()
    }

    /** True if the Mac is reachable over the USB cable (blocking, quick). */
    fun usbAvailable(): Boolean =
        (usbFailedAt == 0L || SystemClock.elapsedRealtime() - usbFailedAt > USB_RETRY_AFTER_MS) &&
            isPortOpen(USB_HOST, 300)

    /** Hosts where another Tellora computer answered recently. */
    val wrongHosts = WrongHosts(clock = { SystemClock.elapsedRealtime() })

    /** Remembers that the computer [seenId] answered at [host], so scans skip it. */
    fun markWrongComputer(host: String, seenId: String) {
        wrongHosts.mark(host, seenId)
        Log.i(TAG, "Skipping $host for ${WrongHosts.DEFAULT_TTL_MS / 60_000} min: a different computer answered there")
    }

    /** [host] accepted a connection but never said hello: skip it for a minute. */
    fun markSilent(host: String) {
        wrongHosts.markSilent(host)
        Log.i(TAG, "Skipping $host for ${WrongHosts.SILENT_TTL_MS / 1000} s: it didn't answer")
    }

    /**
     * Finds a host with the Tellora port open, skipping addresses where a
     * computer other than [expectedId] answered recently.
     *
     * First the computer's remembered address on each network the phone is
     * on now (hotspot first), then [lastKnownHost], each with a short
     * timeout; then the nearby addresses; then the rest of larger networks.
     * If the quick part finds nothing and [events] say a network only just
     * came up (Wi-Fi may still be settling), it waits a moment and runs the
     * quick part once more before the slow wide scan. The wide scan stops
     * early if a network becomes ready meanwhile; the caller then looks
     * again at once. [useMemory] is false when looking for a computer from a
     * new QR code, whose addresses aren't the remembered ones.
     */
    suspend fun find(
        lastKnownHost: String?,
        expectedId: String?,
        useMemory: Boolean = true,
        events: NetworkEvents = NetworkEvents.NONE,
    ): String? = coroutineScope {
        // The cable first: it needs no shared network.
        if (withContext(Dispatchers.IO) { usbAvailable() }) {
            Log.i(TAG, "Found the computer over the USB cable")
            return@coroutineScope USB_HOST
        }
        // Whichever is first: the computer's own announcement (MacBrowser),
        // or the remembered addresses and the scan.
        val announced = async { MacBrowser.awaitReachable(expectedId) { wrongHosts.isWrong(it, expectedId) } }
        val searched = async { search(lastKnownHost, expectedId, useMemory, events) }
        val host = select {
            announced.onAwait { it }
            searched.onAwait { it }
        }
        coroutineContext.cancelChildren()
        host
    }

    private suspend fun search(
        lastKnownHost: String?,
        expectedId: String?,
        useMemory: Boolean,
        events: NetworkEvents,
    ): String? = withContext(Dispatchers.IO) {
        quickPass(lastKnownHost, expectedId, useMemory)?.let { return@withContext it }
        if (events.justChanged()) {
            Log.i(TAG, "Second pass: nothing found right after a network change; " +
                "trying the remembered hosts and nearby addresses again in ${NetworkReadiness.SECOND_PASS_DELAY_MS / 1000}s")
            // Cut the pause short if a network becomes ready meanwhile.
            val readyBefore = events.lastReadyAt()
            val until = SystemClock.elapsedRealtime() + NetworkReadiness.SECOND_PASS_DELAY_MS
            while (SystemClock.elapsedRealtime() < until && events.lastReadyAt() == readyBefore) delay(100)
            quickPass(lastKnownHost, expectedId, useMemory)?.let { return@withContext it }
        }
        val subnets = localSubnets()
        val skip = rememberedCandidates(subnets, lastKnownHost, useMemory).map { it.host }.toSet()
        val wider = usable(widerHosts(subnets), skip, expectedId)
        if (wider.isEmpty()) return@withContext null
        val startedAt = SystemClock.elapsedRealtime()
        coroutineScope {
            val scanning = async { scan(wider, parallel = 64, timeoutMs = 700) }
            val watcher = launch {
                while (true) {
                    delay(250)
                    if (events.lastReadyAt() > startedAt) {
                        Log.i(TAG, "A network became ready during the wide scan; stopping it to look again")
                        scanning.cancel()
                        break
                    }
                }
            }
            val found = try {
                scanning.await()
            } catch (e: CancellationException) {
                if (!isActive) throw e
                null
            }
            watcher.cancel()
            found
        }
    }

    /** What the locator needs to know about the phone's network changes. */
    interface NetworkEvents {
        /** True right after a network came up. */
        fun justChanged(): Boolean
        /** When a network last became ready (elapsedRealtime), 0 if never. */
        fun lastReadyAt(): Long

        companion object {
            val NONE = object : NetworkEvents {
                override fun justChanged() = false
                override fun lastReadyAt() = 0L
            }
        }
    }

    /** The remembered hosts, then the nearby scan. */
    private suspend fun quickPass(lastKnownHost: String?, expectedId: String?, useMemory: Boolean): String? {
        val subnets = localSubnets()
        for (s in subnets) Log.i(TAG, "Local network ${s.name}: ${Ipv4.format(s.subnet.address)}/${s.subnet.prefix}")
        if (useMemory) {
            PairingStore.migrateLegacyHost(subnets.map { it.subnet })
                ?.let { Log.i(TAG, "Remembered $it (moved from the single last host)") }
        }
        val remembered = rememberedCandidates(subnets, lastKnownHost, useMemory)
        for (candidate in remembered) {
            if (wrongHosts.isWrong(candidate.host, expectedId)) {
                Log.i(TAG, "Skipped ${candidate.host}: a different computer answered there recently")
                continue
            }
            if (candidate.networkKey != null) {
                Log.i(TAG, "Trying remembered host ${candidate.host} for ${candidate.networkKey}")
            } else {
                Log.i(TAG, "Trying last host ${candidate.host}")
            }
            if (isPortOpen(candidate.host, REMEMBERED_TIMEOUT_MS)) return candidate.host
        }
        // Gently first: too many probes at once flood the Wi-Fi with ARP
        // requests and the computer's answer gets lost.
        val skip = remembered.map { it.host }.toSet()
        return scan(usable(nearbyHosts(subnets), skip, expectedId), parallel = 48, timeoutMs = 700)
    }

    private fun rememberedCandidates(
        subnets: List<LocalSubnet>,
        lastKnownHost: String?,
        useMemory: Boolean,
    ): List<HostMemory.Candidate> =
        (if (useMemory) PairingStore.hostMemory() else HostMemory()).candidates(subnets.map { it.subnet }, lastKnownHost)

    /**
     * The network key ([Subnet.key]) of the local network used to reach
     * [host]: the local address the system routes to it from, matched to
     * its interface for the prefix. Falls back to the local network that
     * contains [host].
     */
    suspend fun networkKeyFor(host: String): String? = withContext(Dispatchers.IO) {
        val viaRoute = try {
            DatagramSocket().use { socket ->
                // A UDP "connect" sends nothing; it only picks the route.
                socket.connect(InetAddress.getByName(host), NetworkConfig.PORT)
                val local = socket.localAddress as? Inet4Address
                val ni = local?.let { NetworkInterface.getByInetAddress(it) }
                val ia = ni?.interfaceAddresses?.firstOrNull { it.address == local }
                if (local != null && ia != null && isLocalInterface(ni.name)) Subnet.keyOf(local.hostAddress ?: "", ia.networkPrefixLength.toInt()) else null
            }
        } catch (e: Exception) {
            null
        }
        viaRoute ?: localSubnets().firstOrNull { it.subnet.contains(host) }?.subnet?.key
    }

    /** True if [host] answers and isn't known to be a different computer. */
    suspend fun isReachable(host: String, expectedId: String?): Boolean {
        if (wrongHosts.isWrong(host, expectedId)) {
            Log.i(TAG, "Skipped $host: a different computer answered there recently")
            return false
        }
        return withContext(Dispatchers.IO) { isPortOpen(host, 1500) }
    }

    private fun usable(hosts: List<String>, alreadyTried: Set<String>, expectedId: String?): List<String> {
        val candidates = hosts.filter { it !in alreadyTried }
        val kept = wrongHosts.filter(candidates, expectedId)
        if (kept.size != candidates.size) {
            val skipped = candidates - kept.toSet()
            Log.i(TAG, "Skipped ${skipped.joinToString()}: a different computer answered there recently")
        }
        return kept
    }

    private suspend fun scan(hosts: List<String>, parallel: Int, timeoutMs: Int): String? {
        if (hosts.isEmpty()) return null
        Log.i(TAG, "Scanning ${hosts.size} addresses for the Mac")
        val permits = Semaphore(parallel)
        return coroutineScope {
            val found = CompletableDeferred<String?>()
            val probes = hosts.map { host ->
                launch {
                    permits.withPermit {
                        if (!found.isCompleted && isPortOpen(host, timeoutMs)) found.complete(host)
                    }
                }
            }
            launch {
                probes.joinAll()
                found.complete(null)
            }
            val result = found.await()
            coroutineContext.cancelChildren()
            result
        }
    }

    /** A usable local IPv4 network and the interface it is on. */
    class LocalSubnet(val name: String, val subnet: Subnet)

    private val skipPrefixes = listOf("rmnet", "ccmni", "dummy", "tun", "lo", "p2p")

    /** True for the phone's hotspot interface (e.g. swlan0, ap0). */
    fun isHotspotInterface(name: String): Boolean = name.startsWith("swlan") || name.startsWith("ap")

    /** True for interfaces that can lead to the computer: Wi-Fi and the hotspot, not mobile data or VPNs. */
    fun isLocalInterface(name: String): Boolean = skipPrefixes.none { name.startsWith(it) }

    /** True if [address]/[prefix] is a private address on a network size the locator scans. */
    fun isUsableAddress(address: InetAddress, prefix: Int): Boolean =
        address is Inet4Address && address.isSiteLocalAddress && prefix in 16..30

    /**
     * The phone's local IPv4 networks: the hotspot (e.g. swlan0) and Wi-Fi,
     * not mobile data. The hotspot comes first: that's where the computer
     * usually is.
     */
    fun localSubnets(): List<LocalSubnet> {
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't list network interfaces: ${e.message}")
            emptyList()
        }
        val out = mutableListOf<LocalSubnet>()
        for (ni in interfaces.sortedBy { if (isHotspotInterface(it.name)) 0 else 1 }) {
            val up = try { ni.isUp && !ni.isLoopback } catch (e: Exception) { false }
            if (!up || !isLocalInterface(ni.name)) continue
            for (ia in ni.interfaceAddresses) {
                val addr = ia.address as? Inet4Address ?: continue
                val prefix = ia.networkPrefixLength.toInt()
                if (!isUsableAddress(addr, prefix)) continue
                val ip = Ipv4.fromBytes(addr.address) ?: continue
                out += LocalSubnet(ni.name, Subnet(ip, prefix, isHotspot = isHotspotInterface(ni.name)))
            }
        }
        return out
    }

    /** Every other address in the phone's own /24 on each network (or the whole network if smaller). */
    private fun nearbyHosts(subnets: List<LocalSubnet>): List<String> =
        subnets.flatMap { s ->
            val own = s.subnet.address
            range(own, maxOf(s.subnet.prefix, 24)).filter { it != own }.map(Ipv4::format)
        }.distinct()

    /** The rest of networks larger than /24 (routers often use /21–/23), up to /21. */
    private fun widerHosts(subnets: List<LocalSubnet>): List<String> {
        val nearby = nearbyHosts(subnets).toSet()
        return subnets.filter { it.subnet.prefix < 24 }.flatMap { s ->
            val own = s.subnet.address
            range(own, maxOf(s.subnet.prefix, 21)).filter { it != own }.map(Ipv4::format)
        }.distinct().filter { it !in nearby }
    }

    /** Host addresses of the /[prefix] network containing [own]. */
    private fun range(own: Int, prefix: Int): IntRange {
        val mask = -1 shl (32 - prefix)
        val network = own and mask
        return (network + 1) until (network or mask.inv())
    }

    fun isPortOpen(host: String, timeoutMs: Int): Boolean =
        try {
            Socket().use { it.connect(InetSocketAddress(host, NetworkConfig.PORT), timeoutMs) }
            true
        } catch (e: Exception) {
            false
        }
}
