package com.bitlakelab.cavchat.cavcode

import com.bitlakelab.cavchat.cavcode.local.FoundComputer
import com.bitlakelab.cavchat.cavcode.local.PrivateAddresses
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The computer list: the relay's plus those found on this network, by device id (DIRECT.md §5.5 step 3). */
class NearbyMergeTest {
    private val mac = RemoteHost("rh_1", name = "MacBook", deviceId = "dev_1", publicKey = "key")
    private val pc = RemoteHost("rh_2", name = "Desktop", deviceId = "dev_2", publicKey = "key2")

    @Test
    fun aListedComputerFoundHereIsMarkedNearby() {
        val merged = mergeNearby(listOf(mac, pc), listOf(FoundComputer("e1", "MacBook", "dev_1", listOf("192.168.0.62:4000"))))
        assertEquals(listOf(mac.copy(nearby = true), pc), merged)
        assertFalse(merged[0].localOnly)
    }

    @Test
    fun aComputerFoundOnlyHereIsAdded() {
        val merged = mergeNearby(listOf(pc), listOf(FoundComputer("e1", "MacBook", "dev_1", listOf("192.168.0.62:4000"))))
        assertEquals(2, merged.size)
        val nearby = merged[1]
        assertEquals(LOCAL_ID_PREFIX + "dev_1", nearby.id)
        assertEquals("MacBook", nearby.name)
        assertEquals("dev_1", nearby.deviceId)
        assertTrue(nearby.nearby && nearby.localOnly)
        assertEquals("", nearby.publicKey)
    }

    @Test
    fun nothingFoundLeavesTheListAsIs() {
        assertEquals(listOf(mac), mergeNearby(listOf(mac), emptyList()))
    }

    @Test
    fun dialsUsePrivateAddressesIpv4First() {
        val addrs = listOf("[fd00::5]:4000", "203.0.113.7:4000", "[fe80::1]:4000", "192.168.0.62:4000", "192.168.0.62:4000", "10.0.0.2:4000")
        assertEquals(listOf("192.168.0.62:4000", "10.0.0.2:4000", "[fd00::5]:4000"), PrivateAddresses.forDial(addrs))
        assertEquals("192.168.0.62", PrivateAddresses.hostOf("192.168.0.62:4000"))
        assertEquals("fd00::5", PrivateAddresses.hostOf("[fd00::5]:4000"))
    }
}
