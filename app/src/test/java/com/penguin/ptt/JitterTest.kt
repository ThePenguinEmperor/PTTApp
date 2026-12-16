package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers playback start, recovery after a stall, new messages and short messages.
 * Run: ./gradlew testDebugUnitTest --tests "*JitterTest"
 */
class JitterTest {

    // region cases
    @Test
    fun startsAfterTheCushion() {
        val jitter = Jitter()
        assertEquals(Jitter.Step.WAIT, jitter.onFrame(1000, 0))
        assertEquals(Jitter.Step.START, jitter.onFrame(1040, 0))
        assertEquals(Jitter.Step.PLAY, jitter.onFrame(1080, 0))
    }

    @Test
    fun stallRefillsWithLargerCushion() {
        val jitter = started()
        assertEquals(Jitter.Step.REFILL, jitter.onFrame(1200, 1))
        assertEquals(Jitter.MIN_FRAMES + 1, jitter.cushion)
        assertEquals(Jitter.Step.WAIT, jitter.onFrame(1210, 1))
        assertEquals(Jitter.Step.START, jitter.onFrame(1220, 1))
    }

    @Test
    fun cushionHasALimit() {
        val jitter = started()
        for (i in 1..100) {
            jitter.onFrame(1040L + i * 40, i)
        }
        assertEquals(Jitter.MAX_FRAMES, jitter.cushion)
    }

    @Test
    fun newMessageRestartsWithSameCushion() {
        val jitter = started()
        assertEquals(Jitter.Step.RESTART, jitter.onFrame(1040 + Jitter.GAP_MS + 1, 3))
        assertEquals(Jitter.MIN_FRAMES, jitter.cushion)
        assertEquals(Jitter.Step.START, jitter.onFrame(1500, 3))
    }

    @Test
    fun shortMessageIsPlayedOnce() {
        val jitter = Jitter()
        assertFalse(jitter.onSilence())
        jitter.onFrame(1000, 0)
        assertTrue(jitter.onSilence())
        assertFalse(jitter.onSilence())
    }
    // endregion cases

    private fun started(): Jitter {
        val jitter = Jitter()
        jitter.onFrame(1000, 0)
        jitter.onFrame(1040, 0)
        return jitter
    }
}
