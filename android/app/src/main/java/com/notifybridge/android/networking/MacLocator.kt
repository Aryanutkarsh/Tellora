package com.notifybridge.android.networking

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
 * Finds the Mac on the phone's local networks (normally the hotspot).
 *
 * The phone can open connections to hotspot clients, but the hotspot
 * firewall blocks clients from connecting to the phone, so the phone looks
 * for the Mac: first at the last address that worked, then by trying the
 * NotifyBridge port on every address of each local subnet.
 */
object MacLocator {

    private const val TAG = "NotifyBridge"

    suspend fun find(lastKnownHost: String?): String? = withContext(Dispatchers.IO) {
        if (lastKnownHost != null && isPortOpen(lastKnownHost, 1500)) return@withContext lastKnownHost

        val (nearby, wider) = candidateHosts()
        // Gently first: too many probes at once flood the Wi-Fi with ARP
        // requests and the Mac's answer gets lost.
        scan(nearby.filter { it != lastKnownHost }, parallel = 48, timeoutMs = 700)
            ?: scan(wider.filter { it != lastKnownHost }, parallel = 64, timeoutMs = 700)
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

    suspend fun isReachable(host: String): Boolean = withContext(Dispatchers.IO) { isPortOpen(host, 1500) }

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
