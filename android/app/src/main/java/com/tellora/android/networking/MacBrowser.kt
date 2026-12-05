package com.tellora.android.networking

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Listens for computers announcing Tellora on the local network (Bonjour,
 * `_tellora._tcp`, with the computer's id in the TXT record).
 *
 * This finds the computer at once when it joins a network, where an address
 * scan can miss it: on a busy 2.4 GHz network, or while the Mac's Wi-Fi is
 * briefly away for AirDrop, its answer to one of many probes arrives too
 * late. The scan in [MacLocator] stays as the fallback, for networks that
 * block multicast.
 *
 * Runs only while the phone is looking for its computer.
 */
object MacBrowser {

    private const val TAG = "Tellora"
    private const val SERVICE_TYPE = "_tellora._tcp"

    /** A computer that announced itself: its id (if given) and an IPv4 address. */
    private class Seen(val id: String?, val host: String)

    /** Announced computers by service name. */
    private val seen = MutableStateFlow<Map<String, Seen>>(emptyMap())

    private var nsd: NsdManager? = null
    private var listener: NsdManager.DiscoveryListener? = null
    private var onFound: (() -> Unit)? = null
    /** Android 14+: live updates per service, unregistered on stop. */
    private val infoCallbacks = mutableMapOf<String, Any>()
    /** Before Android 14, resolves must not overlap. */
    private val resolver = Executors.newSingleThreadExecutor()

    /** Starts listening (no-op if already listening). [found] runs when a computer announces itself. */
    @Synchronized
    fun start(context: Context, found: () -> Unit) {
        onFound = found
        if (listener != null) return
        val manager = context.getSystemService(NsdManager::class.java) ?: return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                Log.i(TAG, "Listening for the computer's announcement")
            }
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Couldn't listen for announcements (error $errorCode); scanning only")
                synchronized(this@MacBrowser) { if (listener === this) listener = null }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) = resolve(manager, info)
            override fun onServiceLost(info: NsdServiceInfo) {
                seen.update { it - info.serviceName }
            }
        }
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
            nsd = manager
            listener = l
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't listen for announcements: $e")
        }
    }

    /** Stops listening and forgets what was seen (addresses change between networks). */
    @Synchronized
    fun stop() {
        val l = listener ?: return
        val manager = nsd
        listener = null
        try { manager?.stopServiceDiscovery(l) } catch (_: Exception) {}
        if (Build.VERSION.SDK_INT >= 34 && manager != null) {
            for (cb in infoCallbacks.values) {
                try { manager.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback) } catch (_: Exception) {}
            }
        }
        infoCallbacks.clear()
        seen.value = emptyMap()
    }

    /** How often an announced address that didn't answer is tried again. */
    private const val RETRY_MS = 2_000L

    /**
     * Waits until a computer with [expectedId] (any, if null) has announced
     * itself at an address that answers on the Tellora port and that
     * [skip] doesn't rule out, and returns that address.
     *
     * An announced address that doesn't answer yet is tried again every
     * [RETRY_MS]: a computer that just joined a network can announce itself
     * a moment before it is reachable.
     */
    suspend fun awaitReachable(expectedId: String?, skip: (String) -> Boolean): String {
        val lastTry = mutableMapOf<String, Long>()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val snapshot = seen.value
            val due = snapshot.values
                .filter { expectedId == null || it.id == null || it.id == expectedId }
                .map { it.host }
                .firstOrNull { !skip(it) && now - (lastTry[it] ?: 0L) >= RETRY_MS }
            if (due == null) {
                // Wait for a new announcement, or until an address is due again.
                withTimeoutOrNull(RETRY_MS) { seen.first { it != snapshot } }
                continue
            }
            lastTry[due] = now
            if (withContext(Dispatchers.IO) { MacLocator.isPortOpen(due, 1_500) }) {
                Log.i(TAG, "Found the computer by its announcement at $due")
                return due
            }
        }
    }

    private fun record(info: NsdServiceInfo, addresses: List<InetAddress>) {
        val host = pickIpv4(addresses) ?: return
        val id = info.attributes?.get("id")?.toString(Charsets.UTF_8)
        val name = info.serviceName
        var isNew = false
        seen.update { old ->
            isNew = old[name]?.host != host
            old + (name to Seen(id, host))
        }
        if (isNew) {
            Log.i(TAG, "Computer announced at $host")
            onFound?.invoke()
        }
    }

    /** A private IPv4 address, preferring one on a network the phone is on now. */
    private fun pickIpv4(addresses: List<InetAddress>): String? {
        val v4 = addresses.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
        val local = MacLocator.localSubnets().map { it.subnet }
        val best = v4.firstOrNull { a -> a.hostAddress?.let { h -> local.any { it.contains(h) } } == true } ?: v4.firstOrNull()
        return best?.hostAddress
    }

    private fun resolve(manager: NsdManager, info: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= 34) {
            val name = info.serviceName
            synchronized(this) {
                if (listener == null || name in infoCallbacks) return
                val cb = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                        synchronized(this@MacBrowser) { infoCallbacks.remove(name) }
                    }
                    override fun onServiceUpdated(serviceInfo: NsdServiceInfo) =
                        record(serviceInfo, serviceInfo.hostAddresses)
                    override fun onServiceLost() {
                        seen.update { it - name }
                    }
                    override fun onServiceInfoCallbackUnregistered() {}
                }
                infoCallbacks[name] = cb
                try {
                    manager.registerServiceInfoCallback(info, resolver, cb)
                } catch (e: Exception) {
                    infoCallbacks.remove(name)
                    Log.w(TAG, "Couldn't resolve the announcement: $e")
                }
            }
        } else {
            resolver.execute {
                val done = CountDownLatch(1)
                @Suppress("DEPRECATION")
                val l = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { done.countDown() }
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        serviceInfo.host?.let { record(serviceInfo, listOf(it)) }
                        done.countDown()
                    }
                }
                try {
                    @Suppress("DEPRECATION")
                    manager.resolveService(info, l)
                    done.await(5, TimeUnit.SECONDS)
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't resolve the announcement: $e")
                }
            }
        }
    }
}
