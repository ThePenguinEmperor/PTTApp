package com.penguin.ptt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Covers the start of playback, order, asking again, lost frames, stalls and number wrap.
 * Run: ./gradlew testDebugUnitTest --tests "*InboxTest"
 */
class InboxTest {

    private val inbox = Inbox(3, 10)

    private fun frame(value: Int): ByteArray {
        return byteArrayOf(value.toByte())
    }

    // region start
    @Test
    fun waitsForTheCushion() {
        inbox.put(0, 0, frame(0), 1000)
        inbox.put(0, 1, frame(1), 1000)
        assertNull(inbox.take(1000, true))
        inbox.put(0, 2, frame(2), 1000)
        assertArrayEquals(frame(0), inbox.take(1000, true))
    }

    @Test
    fun completeShortMessagePlaysAtOnce() {
        inbox.put(5, 5, frame(5), 1000)
        inbox.put(5, 6, null, 1000)
        assertArrayEquals(frame(5), inbox.take(1000, false))
    }

    @Test
    fun silenceEndsTheWait() {
        inbox.put(0, 0, frame(0), 1000)
        assertNull(inbox.take(1000 + Inbox.GAP_MS, false))
        assertNotNull(inbox.take(1001 + Inbox.GAP_MS, false))
    }
    // endregion start

    // region holes
    @Test
    fun asksForHolesAndFillsThem() {
        inbox.put(0, 0, frame(0), 1000)
        inbox.put(0, 2, frame(2), 1000)
        assertEquals(listOf(1), inbox.missing(1000))
        assertEquals(emptyList<Int>(), inbox.missing(1050))
        inbox.put(0, 1, frame(1), 1100)
        val played = (0..2).map { inbox.take(1100, false)!![0].toInt() }
        assertEquals(listOf(0, 1, 2), played)
    }

    @Test
    fun lostFirstFrameIsAskedFor() {
        inbox.put(7, 8, frame(8), 1000)
        assertEquals(listOf(7), inbox.missing(1000))
    }

    @Test
    fun urgentHoleIsReplaced() {
        inbox.put(0, 0, frame(0), 1000)
        inbox.put(0, 2, frame(2), 1000)
        assertArrayEquals(frame(0), inbox.take(1000, false))
        assertNull(inbox.take(1000, false))
        assertArrayEquals(frame(0), inbox.take(1000, true))
        assertArrayEquals(frame(2), inbox.take(1000, true))
        assertEquals(1, inbox.lost)
    }
    // endregion holes

    // region stalls
    @Test
    fun stallGrowsTheCushion() {
        (0..2).forEach { inbox.put(0, it, frame(it), 1000) }
        repeat(3) { inbox.take(1000, false) }
        assertNull(inbox.take(1000, true))
        assertEquals(5, inbox.cushion)
    }

    @Test
    fun numbersWrapAround() {
        listOf(65535, 0, 1).forEach { inbox.put(65535, it, frame(it), 1000) }
        val played = (0..2).map { inbox.take(1000, false)!![0].toInt() }
        assertEquals(listOf(-1, 0, 1), played)
    }
    // endregion stalls
}
