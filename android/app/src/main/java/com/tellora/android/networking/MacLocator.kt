package com.tellora.android.networking

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Finds the computer on the phone's local networks (Wi-Fi or the phone's
 * hotspot).
 *
 * The phone can open connections to hotspot clients, but the hotspot
 * firewall blocks clients from connecting to the phone, so the phone looks
 * for the computer: first at the last address that worked, then by trying
 * the Tellora port on every address of each local subnet. Addresses where a
 * different Tellora computer answered are skipped for a while ([wrongHosts]).
 */
object MacLocator {

    private const val TAG = "Tellora"

    /** Hosts where another Tellora computer answered recently. */
    val wrongHosts = WrongHosts(clock = { SystemClock.elapsedRealtime() })

    /** Remembers that the computer [seenId] answered at [host], so scans skip it. */
    fun markWrongComputer(host: String, seenId: String) {
        wrongHosts.mark(host, seenId)
        Log.i(TAG, "Skipping $host for ${WrongHosts.DEFAULT_TTL_MS / 60_000} min: a different computer answered there")
    }

    /**
     * Finds a host with the Tellora port open, skipping addresses where a
     * computer other than [expectedId] answered recently.
     */
    suspend fun find(lastKnownHost: String?, expectedId: String?): String? = withContext(Dispatchers.IO) {
        if (lastKnownHost != null) {
            if (wrongHosts.isWrong(lastKnownHost, expectedId)) {
                Log.i(TAG, "Skipped $lastKnownHost: a different computer answered there recently")
            } else if (isPortOpen(lastKnownHost, 1500)) {
                return@withContext lastKnownHost
            }
        }

        val (nearby, wider) = candidateHosts()
        // Gently first: too many probes at once flood the Wi-Fi with ARP
        // requests and the computer's answer gets lost.
        scan(usable(nearby, lastKnownHost, expectedId), parallel = 48, timeoutMs = 700)
            ?: scan(usable(wider, lastKnownHost, expectedId), parallel = 64, timeoutMs = 700)
    }

    /** True if [host] answers and isn't known to be a different computer. */
    suspend fun isReachable(host: String, expectedId: String?): Boolean {
        if (wrongHosts.isWrong(host, expectedId)) {
            Log.i(TAG, "Skipped $host: a different computer answered there recently")
            return false
        }
        return withContext(Dispatchers.IO) { isPortOpen(host, 1500) }
    }

    private fun usable(hosts: List<String>, lastKnownHost: String?, expectedId: String?): List<String> {
        val candidates = hosts.filter { it != lastKnownHost }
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

    /**
     * Every other address on the phone's local IPv4 subnets: the hotspot
     * (e.g. swlan0) and Wi-Fi, not mobile data. Ordered so the likely ones
     * come first: the hotspot, then the phone's own /24 on each network, then
     * the rest of larger networks (routers often use /21–/23), up to /21.
     */
    private fun candidateHosts(): Pair<List<String>, List<String>> {
        val skipPrefixes = listOf("rmnet", "ccmni", "dummy", "tun", "lo", "p2p")
        val nearby = mutableListOf<String>()
        val wider = mutableListOf<String>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't list network interfaces: ${e.message}")
            emptyList()
        }
        // The hotspot interface first: that's where the Mac usually is.
        val ordered = interfaces.sortedBy { if (it.name.startsWith("swlan") || it.name.startsWith("ap")) 0 else 1 }
        for (ni in ordered) {
            if (!ni.isUp || ni.isLoopback || skipPrefixes.any { ni.name.startsWith(it) }) continue
            for (ia in ni.interfaceAddresses) {
                val addr = ia.address as? Inet4Address ?: continue
                if (!addr.isSiteLocalAddress) continue
                val prefix = ia.networkPrefixLength.toInt()
                if (prefix !in 16..30) continue
                Log.i(TAG, "Local network ${ni.name}: ${addr.hostAddress}/$prefix")
                val own = addr.toInt()
                val inner = range(own, maxOf(prefix, 24))
                for (ip in inner) if (ip != own) nearby += ip.toDotted()
                if (prefix < 24) {
                    for (ip in range(own, maxOf(prefix, 21))) {
                        if (ip != own && ip !in inner) wider += ip.toDotted()
                    }
                }
            }
        }
        val first = nearby.distinct()
        return first to (wider.distinct() - first.toSet())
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

    private fun Inet4Address.toInt(): Int =
        address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }

    private fun Int.toDotted(): String =
        "${(this ushr 24) and 0xFF}.${(this ushr 16) and 0xFF}.${(this ushr 8) and 0xFF}.${this and 0xFF}"
}
