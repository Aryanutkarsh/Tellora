package com.tellora.android.networking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkMemoryTest {

    private fun subnet(address: String, prefix: Int, hotspot: Boolean = false) =
        Subnet(Ipv4.parse(address)!!, prefix, hotspot)

    private val home = subnet("10.104.218.183", 21)
    private val hotspot = subnet("10.63.122.38", 24, hotspot = true)

    // MARK: Subnet keys

    @Test
    fun subnetKeyIsNetworkAddressAndPrefix() {
        assertEquals("10.104.216.0/21", home.key)
        assertEquals("10.63.122.0/24", hotspot.key)
        assertEquals("192.168.1.0/24", Subnet.keyOf("192.168.1.77", 24))
        assertEquals("172.16.0.0/16", Subnet.keyOf("172.16.200.3", 16))
        assertEquals("10.0.0.4/30", Subnet.keyOf("10.0.0.6", 30))
    }

    @Test
    fun subnetKeyIsTheSameForEveryAddressOnTheNetwork() {
        assertEquals(home.key, Subnet.keyOf("10.104.218.184", 21))
        assertEquals(home.key, Subnet.keyOf("10.104.223.254", 21))
        assertEquals("10.104.224.0/21", Subnet.keyOf("10.104.224.1", 21))
    }

    @Test
    fun malformedAddressesHaveNoKey() {
        assertNull(Subnet.keyOf("10.104.218", 24))
        assertNull(Subnet.keyOf("10.104.218.256", 24))
        assertNull(Subnet.keyOf("10.104.218.+1", 24))
        assertNull(Subnet.keyOf("fe80::1", 64))
        assertNull(Subnet.keyOf("10.0.0.1", 33))
    }

    @Test
    fun subnetContainsItsHostsOnly() {
        assertTrue(home.contains("10.104.218.184"))
        assertTrue(home.contains("10.104.219.115"))
        assertFalse(home.contains("10.104.224.1"))
        assertTrue(hotspot.contains("10.63.122.245"))
        assertFalse(hotspot.contains("10.63.123.245"))
        assertFalse(hotspot.contains("not an address"))
    }

    @Test
    fun ipv4RoundTrips() {
        for (text in listOf("0.0.0.0", "10.63.122.245", "192.168.1.1", "255.255.255.255")) {
            assertEquals(text, Ipv4.format(Ipv4.parse(text)!!))
        }
        assertEquals(Ipv4.parse("10.63.122.38"), Ipv4.fromBytes(byteArrayOf(10, 63, 122, 38)))
        assertEquals(Ipv4.parse("192.168.200.255"), Ipv4.fromBytes(byteArrayOf(192.toByte(), 168.toByte(), 200.toByte(), 255.toByte())))
    }

    // MARK: Host memory

    @Test
    fun remembersHostPerNetwork() {
        val memory = HostMemory()
        memory.remember(home.key, "10.104.218.184")
        memory.remember(hotspot.key, "10.63.122.245")
        assertEquals("10.104.218.184", memory.hostFor("10.104.216.0/21"))
        assertEquals("10.63.122.245", memory.hostFor("10.63.122.0/24"))
        assertNull(memory.hostFor("192.168.1.0/24"))
        memory.remember(home.key, "10.104.218.190")
        assertEquals("10.104.218.190", memory.hostFor(home.key))
        assertEquals(2, memory.size)
    }

    @Test
    fun candidatesTryHotspotFirstThenOtherNetworksThenTheLastHost() {
        val memory = HostMemory()
        memory.remember(hotspot.key, "10.63.122.245")
        memory.remember(home.key, "10.104.218.184")
        // Phone on both, listed Wi-Fi first: the hotspot still comes first.
        val candidates = memory.candidates(listOf(home, hotspot), lastHost = "192.168.1.9")
        assertEquals(
            listOf(
                HostMemory.Candidate("10.63.122.245", "10.63.122.0/24"),
                HostMemory.Candidate("10.104.218.184", "10.104.216.0/21"),
                HostMemory.Candidate("192.168.1.9", null),
            ),
            candidates,
        )
    }

    @Test
    fun candidatesOnlyIncludeNetworksThePhoneIsOnNow() {
        val memory = HostMemory()
        memory.remember(hotspot.key, "10.63.122.245")
        memory.remember(home.key, "10.104.218.184")
        val candidates = memory.candidates(listOf(home), lastHost = "10.63.122.245")
        assertEquals(
            listOf(HostMemory.Candidate("10.104.218.184", "10.104.216.0/21"), HostMemory.Candidate("10.63.122.245", null)),
            candidates,
        )
    }

    @Test
    fun candidatesDoNotRepeatTheLastHost() {
        val memory = HostMemory()
        memory.remember(home.key, "10.104.218.184")
        assertEquals(
            listOf(HostMemory.Candidate("10.104.218.184", home.key)),
            memory.candidates(listOf(home), lastHost = "10.104.218.184"),
        )
        assertEquals(emptyList<HostMemory.Candidate>(), HostMemory().candidates(emptyList(), lastHost = null))
    }

    @Test
    fun capDropsTheOldestNetwork() {
        val memory = HostMemory(capacity = 8)
        for (i in 1..8) memory.remember("192.168.$i.0/24", "192.168.$i.10")
        memory.remember("192.168.1.0/24", "192.168.1.11")   // refreshed: now the newest
        memory.remember("192.168.9.0/24", "192.168.9.10")
        assertEquals(8, memory.size)
        assertNull(memory.hostFor("192.168.2.0/24"))
        assertEquals("192.168.1.11", memory.hostFor("192.168.1.0/24"))
        assertEquals("192.168.9.10", memory.hostFor("192.168.9.0/24"))
        assertEquals("192.168.3.0/24", memory.entries.first().first)
    }

    @Test
    fun encodesAndDecodesInOrder() {
        val memory = HostMemory()
        memory.remember(home.key, "10.104.218.184")
        memory.remember(hotspot.key, "10.63.122.245")
        val decoded = HostMemory.decode(memory.encode())
        assertEquals(memory.entries, decoded.entries)
        assertTrue(HostMemory.decode(null).isEmpty())
        assertTrue(HostMemory.decode("").isEmpty())
        assertEquals(listOf("10.0.0.0/24" to "10.0.0.2"), HostMemory.decode("garbage\n=x\nk=\n10.0.0.0/24=10.0.0.2").entries)
    }

    @Test
    fun decodeAppliesTheCap() {
        val text = (1..12).joinToString("\n") { "10.0.$it.0/24=10.0.$it.5" }
        val memory = HostMemory.decode(text)
        assertEquals(8, memory.size)
        assertEquals("10.0.5.0/24", memory.entries.first().first)
    }

    @Test
    fun migrationFilesTheOldLastHostUnderItsNetwork() {
        val migrated = HostMemory.migrate("10.104.218.184", listOf(hotspot, home))!!
        assertEquals(listOf("10.104.216.0/21" to "10.104.218.184"), migrated.entries)
    }

    @Test
    fun migrationWaitsWhileThePhoneIsOnAnotherNetwork() {
        assertNull(HostMemory.migrate("10.104.218.184", listOf(hotspot)))
        assertNull(HostMemory.migrate("10.104.218.184", emptyList()))
    }

    @Test
    fun migrationWithNoOldHostIsEmpty() {
        assertTrue(HostMemory.migrate(null, listOf(home))!!.isEmpty())
    }

    // MARK: Readiness

    @Test
    fun readinessWaitsUntilReadyOrTheCap() {
        assertEquals(NetworkReadiness.Decision.WAIT, NetworkReadiness.decide(0, ready = false))
        assertEquals(NetworkReadiness.Decision.WAIT, NetworkReadiness.decide(5_999, ready = false))
        assertEquals(NetworkReadiness.Decision.TIMED_OUT, NetworkReadiness.decide(6_000, ready = false))
        assertEquals(NetworkReadiness.Decision.TIMED_OUT, NetworkReadiness.decide(60_000, ready = false))
        assertEquals(NetworkReadiness.Decision.READY, NetworkReadiness.decide(0, ready = true))
        assertEquals(NetworkReadiness.Decision.READY, NetworkReadiness.decide(9_000, ready = true))
    }

    @Test
    fun secondQuickPassOnlyRightAfterANetworkCameUp() {
        assertFalse(NetworkReadiness.shouldRetryQuickPass(now = 50_000, lastChangeAt = 0))
        assertTrue(NetworkReadiness.shouldRetryQuickPass(now = 50_000, lastChangeAt = 49_000))
        assertTrue(NetworkReadiness.shouldRetryQuickPass(now = 50_000, lastChangeAt = 30_000))
        assertFalse(NetworkReadiness.shouldRetryQuickPass(now = 50_000, lastChangeAt = 29_999))
    }
}
