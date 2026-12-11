package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Covers the double tap gesture: start on the second press, hold, stop on its release, and normal volume use.
 * Run: ./gradlew testDebugUnitTest --tests "*VolumeGestureTest"
 */
class VolumeGestureTest {

    private val up = 24
    private val down = 25

    // region cases
    @Test
    fun doubleTapTalksWhileSecondPressIsHeld() {
        val gesture = VolumeGesture()
        assertEquals(VolumeGesture.Action.FIRST, gesture.onKey(up, true, 0, 0))
        assertEquals(VolumeGesture.Action.PASS, gesture.onKey(up, false, 0, 80))
        assertEquals(VolumeGesture.Action.START, gesture.onKey(up, true, 0, 250))
        assertEquals(VolumeGesture.Action.CONSUME, gesture.onKey(up, true, 5, 900))
        assertEquals(VolumeGesture.Action.CONSUME, gesture.onKey(down, true, 0, 1000))
        assertEquals(VolumeGesture.Action.CONSUME, gesture.onKey(down, false, 0, 1100))
        assertEquals(VolumeGesture.Action.STOP, gesture.onKey(up, false, 0, 2000))
    }

    @Test
    fun eitherKeyCanBeTheSecondTap() {
        val gesture = VolumeGesture()
        gesture.onKey(down, true, 0, 0)
        gesture.onKey(down, false, 0, 50)
        assertEquals(VolumeGesture.Action.START, gesture.onKey(up, true, 0, 300))
        assertEquals(VolumeGesture.Action.STOP, gesture.onKey(up, false, 0, 600))
    }

    @Test
    fun slowTapsOnlyChangeVolume() {
        val gesture = VolumeGesture()
        gesture.onKey(up, true, 0, 0)
        gesture.onKey(up, false, 0, 50)
        assertEquals(VolumeGesture.Action.FIRST, gesture.onKey(up, true, 0, VolumeGesture.WINDOW_MS + 1))
    }

    @Test
    fun holdingOneKeyDoesNotCountAsTap() {
        val gesture = VolumeGesture()
        gesture.onKey(up, true, 0, 0)
        assertEquals(VolumeGesture.Action.PASS, gesture.onKey(up, true, 1, 100))
        gesture.onKey(up, false, 0, 200)
        assertEquals(VolumeGesture.Action.FIRST, gesture.onKey(up, true, 0, 300))
    }
    // endregion cases
}
