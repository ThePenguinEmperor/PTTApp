package com.penguin.ptt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers release version comparison for over the air updates.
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
    // endregion cases
}
