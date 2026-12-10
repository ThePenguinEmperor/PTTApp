package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers saved channels: random keys, encode and decode, and rejection of bad entries.
 * Run: ./gradlew testDebugUnitTest --tests "*ChannelTest"
 */
class ChannelTest {

    // region cases
    @Test
    fun createMakesHexKeyAndCleanName() {
        val made = Channel.create("  Team|A ")
        assertTrue(made.key.matches(Regex("[0-9a-f]{32}")))
        assertEquals("Team A", made.name)
        assertNotEquals(made.key, Channel.create("Team A").key)
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val made = Channel.create("Family")
        assertEquals(made, Channel.decode(made.encode()))
    }

    @Test
    fun badEntriesAreRejected() {
        assertNull(Channel.decode("nothex|Family"))
        assertNull(Channel.decode("0123456789abcdef0123456789abcdef|  "))
        assertNull(Channel.decode("0123456789abcdef0123456789abcdef"))
    }
    // endregion cases
}
