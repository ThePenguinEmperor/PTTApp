package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers starting, holding, short presses and presses that must not start talking.
 * Run: ./gradlew testDebugUnitTest --tests "*PressGestureTest"
 */
class PressGestureTest {

    private val gesture = PressGesture()

    // region cases
    @Test
    fun downThenUpStarts() {
        assertEquals(PressGesture.Action.NONE, gesture.onPress(-1, 1000))
        assertEquals(PressGesture.Action.START, gesture.onPress(1, 1300))
    }

    @Test
    fun plainVolumeChangesDoNotStart() {
        val presses = listOf(gesture.onPress(1, 1000), gesture.onPress(1, 1200), gesture.onPress(-1, 1400), gesture.onPress(1, 3000))
        assertEquals(List(4) { PressGesture.Action.NONE }, presses)
    }

    @Test
    fun holdingTalksUntilTheRepeatsEnd() {
        start()
        assertEquals(PressGesture.Action.NONE, gesture.onPress(1, 1800))
        assertEquals(PressGesture.Action.NONE, gesture.onPress(1, 1850))
        assertFalse(gesture.isReleased(1900))
        assertTrue(gesture.isReleased(1850 + PressGesture.RELEASED_MS + 1))
    }

    @Test
    fun shortPressTalksUntilTheNextPress() {
        start()
        assertFalse(gesture.isReleased(9000))
        assertEquals(PressGesture.Action.STOP, gesture.onPress(-1, 9000))
    }

    @Test
    fun slowStartStillCountsAsHold() {
        start()
        gesture.began(2600)
        assertEquals(PressGesture.Action.NONE, gesture.onPress(1, 2900))
    }

    private fun start() {
        gesture.onPress(-1, 1000)
        gesture.onPress(1, 1300)
    }
    // endregion cases
}
