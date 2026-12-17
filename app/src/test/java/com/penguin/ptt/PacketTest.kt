package com.penguin.ptt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Covers Packet encode and decode round trips and rejection of foreign data.
 * Run: ./gradlew testDebugUnitTest --tests "*PacketTest"
 */
class PacketTest {

    // region cases
    @Test
    fun roundTripKeepsAllFields() {
        val body = byteArrayOf(1, 2, 3, -4)
        val data = Packet(Packet.AUDIO, 7, -123456, body).encode()
        val packet = Packet.decode(data, data.size)!!
        assertEquals(Packet.AUDIO, packet.type)
        assertEquals(7, packet.channel)
        assertEquals(-123456, packet.sender)
        assertArrayEquals(body, packet.body)
    }

    @Test
    fun emptyBodyDecodes() {
        val data = Packet(Packet.BYE, 0, 42).encode()
        assertEquals(Packet.HEADER, data.size)
        assertEquals(0, Packet.decode(data, data.size)!!.body.size)
    }

    @Test
    fun lengthLimitsTheBody() {
        val data = Packet(Packet.HELLO, 1, 5, "abc".toByteArray()).encode() + ByteArray(10)
        val packet = Packet.decode(data, data.size - 10)!!
        assertEquals("abc", String(packet.body))
    }

    @Test
    fun foreignDataIsRejected() {
        assertNull(Packet.decode(ByteArray(10), 10))
        assertNull(Packet.decode(byteArrayOf(0x50, 1), 2))
        val bad = Packet(Packet.HELLO, 1, 1).encode()
        bad[1] = 10
        assertNull(Packet.decode(bad, bad.size))
    }
    @Test
    fun inviteIsAccepted() {
        val data = Packet(Packet.INVITE, 0, 3, "k|n|s".toByteArray()).encode()
        assertEquals(Packet.INVITE, Packet.decode(data, data.size)!!.type)
    }

    @Test
    fun probeIsAccepted() {
        val data = Packet(Packet.PROBE, 1, 3, "Al".toByteArray()).encode()
        assertEquals(Packet.PROBE, Packet.decode(data, data.size)!!.type)
    }

    @Test
    fun callIsAccepted() {
        val data = Packet(Packet.CALL, 1, 3, "Al".toByteArray()).encode()
        assertEquals(Packet.CALL, Packet.decode(data, data.size)!!.type)
    }
    // endregion cases
}
