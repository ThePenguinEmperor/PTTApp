package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers when the service wakes and which locks it holds.
 * Run: ./gradlew testDebugUnitTest --tests "*CadenceTest"
 */
class CadenceTest {

    // region cases
    @Test
    fun idleHasNoTimerAndNoLock() {
        assertEquals(Cadence.NONE, Cadence.delay(watched = false, busy = false, farPeers = false))
        assertEquals(Cadence.Need(false, false, false), Cadence.need(false, false, false, false))
    }

    @Test
    fun farMembersKeepOnlyTheCpu() {
        assertEquals(Cadence.KEEPALIVE_MS, Cadence.delay(watched = false, busy = false, farPeers = true))
        assertEquals(Cadence.Need(true, false, false), Cadence.need(false, false, true, false))
    }

    @Test
    fun voiceAndScreenRunEverySecond() {
        assertEquals(Cadence.BUSY_MS, Cadence.delay(watched = false, busy = true, farPeers = true))
        assertEquals(Cadence.BUSY_MS, Cadence.delay(watched = true, busy = false, farPeers = false))
        assertEquals(Cadence.Need(true, true, true), Cadence.need(false, true, false, false))
        assertEquals(Cadence.Need(false, false, true), Cadence.need(true, false, false, false))
    }

    @Test
    fun alwaysReadyKeepsEverything() {
        assertEquals(Cadence.Need(true, true, true), Cadence.need(false, false, false, true))
    }
    // endregion cases
}
