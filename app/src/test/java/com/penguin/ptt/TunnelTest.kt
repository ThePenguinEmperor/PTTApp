package com.penguin.ptt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the tunnel's length prefix and proxy answer check.
 * Run: ./gradlew testDebugUnitTest --tests "*TunnelTest"
 */
class TunnelTest {

    // region frame
    @Test
    fun frameStartsWithTheLength() {
        val framed = Tunnel.frame(ByteArray(300) { 7 })
        assertEquals(302, framed.size)
        assertArrayEquals(byteArrayOf(1, 44, 7), framed.copyOf(3))
    }

    @Test
    fun emptyFrameIsTwoZeros() {
        assertArrayEquals(byteArrayOf(0, 0), Tunnel.frame(ByteArray(0)))
    }
    // endregion frame

    // region proxy
    @Test
    fun onlyStatus200Opens() {
        assertTrue(Tunnel.isOpened("HTTP/1.1 200 Connection established\r\n\r\n"))
        assertFalse(Tunnel.isOpened("HTTP/1.1 502 Bad Gateway\r\n\r\n"))
        assertFalse(Tunnel.isOpened("\r\n\r\n"))
    }
    // endregion proxy
}
