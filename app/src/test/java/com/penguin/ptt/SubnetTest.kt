package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/**
 * Covers the addresses a sweep visits and which addresses need no NAT keepalive.
 * Run: ./gradlew testDebugUnitTest --tests "*SubnetTest"
 */
class SubnetTest {

    // region cases
    @Test
    fun visitsEveryOtherHost() {
        val found = Subnet.hosts(address("192.168.1.199").address, 24).map { InetAddress.getByAddress(it).hostAddress }
        assertEquals(253, found.size)
        assertEquals("192.168.1.1", found.first())
        assertEquals("192.168.1.254", found.last())
        assertFalse("192.168.1.199" in found)
    }

    @Test
    fun largeNetworkStaysNearAndTinyOneIsSkipped() {
        val near = Subnet.hosts(address("10.0.7.5").address, 16).map { InetAddress.getByAddress(it).hostAddress }
        assertEquals(253, near.size)
        assertTrue(near.all { it!!.startsWith("10.0.7.") })
        assertTrue(Subnet.hosts(address("100.64.0.1").address, 32).isEmpty())
    }

    @Test
    fun privateAddressesAreNear() {
        assertTrue(Subnet.isNear(address("192.168.1.5")))
        assertTrue(Subnet.isNear(address("fd00::1")))
        assertTrue(Subnet.isNear(address("fe80::1")))
        assertFalse(Subnet.isNear(address("8.8.8.8")))
        assertFalse(Subnet.isNear(address("2001:4860::1")))
    }
    // endregion cases

    private fun address(text: String): InetAddress {
        val parsed = InetAddress.getByName(text)
        return parsed
    }
}
