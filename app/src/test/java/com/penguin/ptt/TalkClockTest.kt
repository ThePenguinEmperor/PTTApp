package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers the talk button text while talking.
 * Run: ./gradlew testDebugUnitTest --tests "*TalkClockTest"
 */
class TalkClockTest {

    // region label
    @Test
    fun showsTimeTalked() {
        assertEquals("TALKING\n0:05", TalkClock.label(5400, true))
        assertEquals("TALKING\n1:10", TalkClock.label(70000, true))
    }

    @Test
    fun countsDownBeforeTheLimit() {
        assertEquals("STOPS IN\n10 s", TalkClock.label(110000, true))
        assertEquals("STOPS IN\n0 s", TalkClock.label(125000, true))
    }

    @Test
    fun keepsCountingWithoutLimit() {
        assertEquals("TALKING\n2:05", TalkClock.label(125000, false))
    }
    // endregion label
}
