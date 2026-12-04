package com.tellora.android.networking

/**
 * Addresses where a *different* Tellora computer answered (its `hello` named
 * another computer id). The locator skips them for [ttlMs] so a shared Wi-Fi
 * with several Tellora computers doesn't keep sending the phone to the wrong
 * one. Keyed by host; an entry only applies while the phone is looking for a
 * computer other than the one seen there, so scanning a QR code from that
 * computer still works.
 */
class WrongHosts(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long,
) {
    private class Entry(val seenId: String, val until: Long)

    private val entries = HashMap<String, Entry>()

    /** Remembers that the computer with id [seenId] answered at [host]. */
    @Synchronized
    fun mark(host: String, seenId: String) {
        entries[host] = Entry(seenId, clock() + ttlMs)
    }

    /** True if [host] should be skipped while looking for [expectedId]. */
    @Synchronized
    fun isWrong(host: String, expectedId: String?): Boolean {
        val entry = entries[host] ?: return false
        if (clock() >= entry.until) {
            entries.remove(host)
            return false
        }
        return expectedId == null || entry.seenId != expectedId
    }

    /** [hosts] without the ones to skip, in the same order. */
    fun filter(hosts: List<String>, expectedId: String?): List<String> =
        hosts.filterNot { isWrong(it, expectedId) }

    @Synchronized
    fun clear() = entries.clear()

    companion object {
        const val DEFAULT_TTL_MS = 10 * 60 * 1000L
    }
}
