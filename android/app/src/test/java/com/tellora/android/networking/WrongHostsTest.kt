package com.tellora.android.networking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WrongHostsTest {

    private var now = 1_000L
    private val hosts = WrongHosts(ttlMs = 10 * 60_000L, clock = { now })

    @Test
    fun unknownHostIsNotSkipped() {
        assertFalse(hosts.isWrong("10.0.0.5", "mac-a"))
    }

    @Test
    fun markedHostIsSkippedWhileLookingForAnotherComputer() {
        hosts.mark("10.104.219.115", "other")
        assertTrue(hosts.isWrong("10.104.219.115", "mac-a"))
        assertFalse(hosts.isWrong("10.104.218.184", "mac-a"))
    }

    @Test
    fun markedHostIsNotSkippedWhenLookingForTheComputerSeenThere() {
        // e.g. the user scans a QR code from that other computer
        hosts.mark("10.104.219.115", "other")
        assertFalse(hosts.isWrong("10.104.219.115", "other"))
    }

    @Test
    fun entryExpiresAfterTtl() {
        hosts.mark("10.104.219.115", "other")
        now += 10 * 60_000L - 1
        assertTrue(hosts.isWrong("10.104.219.115", "mac-a"))
        now += 1
        assertFalse(hosts.isWrong("10.104.219.115", "mac-a"))
    }

    @Test
    fun markingAgainExtendsTheEntry() {
        hosts.mark("h", "other")
        now += 9 * 60_000L
        hosts.mark("h", "other")
        now += 9 * 60_000L
        assertTrue(hosts.isWrong("h", "mac-a"))
    }

    @Test
    fun filterKeepsOrderAndDropsWrongHosts() {
        hosts.mark("10.0.0.3", "other")
        val result = hosts.filter(listOf("10.0.0.1", "10.0.0.3", "10.0.0.2"), "mac-a")
        assertEquals(listOf("10.0.0.1", "10.0.0.2"), result)
    }

    @Test
    fun clearForgetsEverything() {
        hosts.mark("h", "other")
        hosts.clear()
        assertFalse(hosts.isWrong("h", "mac-a"))
    }

    @Test
    fun silentHostIsSkippedWhateverTheComputerSought() {
        hosts.markSilent("10.104.219.115", forMs = 60_000L)
        assertTrue(hosts.isWrong("10.104.219.115", "mac-a"))
        assertTrue(hosts.isWrong("10.104.219.115", null))
        assertFalse(hosts.isWrong("10.104.218.184", "mac-a"))
    }

    @Test
    fun silentHostIsTriedAgainAfterAMinute() {
        hosts.markSilent("10.104.219.115", forMs = 60_000L)
        now += 59_999L
        assertTrue(hosts.isWrong("10.104.219.115", "mac-a"))
        now += 1
        assertFalse(hosts.isWrong("10.104.219.115", "mac-a"))
    }
}
