package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers version comparison, offers from the PC and the order of PC addresses.
 * Run: ./gradlew testDebugUnitTest --tests "*UpdaterTest"
 */
class UpdaterTest {

    // region cases
    @Test
    fun higherPartsAreNewer() {
        assertTrue(Updater.isNewer("v0.1.1", "0.1.0"))
        assertTrue(Updater.isNewer("1.2.10", "1.2.9"))
        assertTrue(Updater.isNewer("1.0.0.1", "1.0"))
    }

    @Test
    fun sameOrLowerIsNotNewer() {
        assertFalse(Updater.isNewer("v0.1.0", "0.1.0"))
        assertFalse(Updater.isNewer("1.0", "1.0.0"))
        assertFalse(Updater.isNewer("0.9.9", "1.0.0"))
    }

    @Test
    fun offerMustBeNewerAndUsable() {
        val sha = "A".repeat(64)
        assertEquals(Updater.Offer(5, 10, "a".repeat(64)), Updater.offer(5, 10, sha, 4))
        assertNull(Updater.offer(5, 10, sha, 5))
        assertNull(Updater.offer(5, 0, sha, 4))
        assertNull(Updater.offer(5, 10, "abc", 4))
    }

    @Test
    fun typedAddressComesFirstAndUsbLast() {
        assertEquals(listOf("pc", "100.64.0.2", "192.168.1.5", "127.0.0.1"), Updater.hosts(" pc ", "100.64.0.2,192.168.1.5", "192.168.1.5"))
        assertEquals(listOf("127.0.0.1"), Updater.hosts("", "", "bad host/x"))
    }
    // endregion cases
}
