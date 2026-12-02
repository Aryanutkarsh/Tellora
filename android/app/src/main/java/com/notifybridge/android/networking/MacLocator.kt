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

        val hosts = candidateHosts().filter { it != lastKnownHost }
        Log.i(TAG, "Scanning ${hosts.size} addresses for the Mac")
        if (hosts.isEmpty()) return@withContext null

        val permits = Semaphore(48)
        coroutineScope {
            val found = CompletableDeferred<String?>()
            val probes = hosts.map { host ->
                launch {
                    permits.withPermit {
                        if (!found.isCompleted && isPortOpen(host, 700)) found.complete(host)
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
     * (e.g. swlan0) and Wi-Fi, not mobile data. Subnets larger than /24 are
     * narrowed to the phone's own /24.
     */
    private fun candidateHosts(): List<String> {
        val skipPrefixes = listOf("rmnet", "ccmni", "dummy", "tun", "lo", "p2p")
        val hosts = mutableListOf<String>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't list network interfaces: ${e.message}")
            emptyList()
        }
        for (ni in interfaces) {
            if (!ni.isUp || ni.isLoopback || skipPrefixes.any { ni.name.startsWith(it) }) continue
            for (ia in ni.interfaceAddresses) {
                val addr = ia.address as? Inet4Address ?: continue
                if (!addr.isSiteLocalAddress) continue
                val prefix = ia.networkPrefixLength.toInt()
                if (prefix !in 16..30) continue
                val effective = maxOf(prefix, 24)
                val own = addr.toInt()
                val mask = (-1 shl (32 - effective))
                val network = own and mask
                val broadcast = network or mask.inv()
                Log.i(TAG, "Local network ${ni.name}: ${addr.hostAddress}/$prefix")
                for (ip in (network + 1) until broadcast) {
                    if (ip != own) hosts += ip.toDotted()
                }
            }
        }
        return hosts.distinct()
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
