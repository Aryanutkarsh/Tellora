package com.tellora.android.networking

/**
 * Addresses where a *different* Tellora computer answered (its `hello` named
 * another computer id). The locator skips them for [ttlMs] so a shared Wi-Fi
 * with several Tellora computers doesn't keep sending the phone to the wrong
 * one. Keyed by host; an entry only applies while the phone is looking for a
 * computer other than the one seen there, so scanning a QR code from that
 * computer still works.
 *
 * Also addresses that accepted a connection but never said hello (a computer
 * asleep or stuck, or another program on the port): skipped whatever the
 * phone is looking for, for a shorter time, as the computer there is unknown.
 */
class WrongHosts(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long,
) {
    /** [seenId] null: it never said who it is. */
    private class Entry(val seenId: String?, val until: Long)

    private val entries = HashMap<String, Entry>()

    /** Remembers that the computer with id [seenId] answered at [host]. */
    @Synchronized
    fun mark(host: String, seenId: String) {
        entries[host] = Entry(seenId, clock() + ttlMs)
    }

    /** Remembers that [host] accepted a connection but never said hello. */
    @Synchronized
    fun markSilent(host: String, forMs: Long = SILENT_TTL_MS) {
        entries[host] = Entry(null, clock() + forMs)
    }

    /** True if [host] should be skipped while looking for [expectedId]. */
    @Synchronized
    fun isWrong(host: String, expectedId: String?): Boolean {
        val entry = entries[host] ?: return false
        if (clock() >= entry.until) {
            entries.remove(host)
            return false
        }
        return entry.seenId == null || expectedId == null || entry.seenId != expectedId
    }

    /** [hosts] without the ones to skip, in the same order. */
    fun filter(hosts: List<String>, expectedId: String?): List<String> =
        hosts.filterNot { isWrong(it, expectedId) }

    @Synchronized
    fun clear() = entries.clear()

    companion object {
        const val DEFAULT_TTL_MS = 10 * 60 * 1000L
        const val SILENT_TTL_MS = 60 * 1000L
    }
}
