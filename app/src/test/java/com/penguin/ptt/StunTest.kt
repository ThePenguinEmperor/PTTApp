package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/**
 * Covers the STUN request layout and parsing of XOR-MAPPED and MAPPED addresses.
 * Run: ./gradlew testDebugUnitTest --tests "*StunTest"
 */
class StunTest {

    // region cases
    @Test
    fun requestIsBindingWithCookie() {
        val request = ByteBuffer.wrap(Stun.request())
        assertEquals(20, request.capacity())
        assertEquals(1, request.getShort(0).toInt())
        assertEquals(0x2112A442, request.getInt(4))
    }

    @Test
    fun parsesXorMappedAddress() {
        val data = response(0x0020, (40000 xor 0x2112), 0x01020304 xor 0x2112A442)
        assertTrue(Stun.isResponse(data, data.size))
        assertEquals("1.2.3.4 40000", Stun.parse(data, data.size))
    }

    @Test
    fun parsesPlainMappedAddress() {
        val data = response(0x0001, 5000, 0x0A000001)
        assertEquals("10.0.0.1 5000", Stun.parse(data, data.size))
    }

    @Test
    fun rejectsOtherData() {
        val data = Packet(Packet.HELLO, 1, 1, ByteArray(20)).encode()
        assertFalse(Stun.isResponse(data, data.size))
        val empty = response(0x8022, 0, 0)
        assertNull(Stun.parse(empty, empty.size))
    }
    // endregion cases

    private fun response(type: Int, port: Int, ip: Int): ByteArray {
        val buffer = ByteBuffer.allocate(32)
        buffer.putShort(0x0101).putShort(12).putInt(0x2112A442).put(ByteArray(12))
        buffer.putShort(type.toShort()).putShort(8).put(0).put(1).putShort(port.toShort()).putInt(ip)
        return buffer.array()
    }
}
