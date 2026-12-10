package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the vol-down then vol-up gesture: start, hold, stop, timeout and pass through.
 * Run: ./gradlew testDebugUnitTest --tests "*VolumeGestureTest"
 */
class VolumeGestureTest {

    // region cases
    @Test
    fun downThenUpTalksWhileUpIsHeld() {
        val gesture = VolumeGesture()
        assertEquals(VolumeGesture.Action.CONSUME, gesture.onKey(false, true, 0))
        assertEquals(VolumeGesture.Action.CONSUME, gesture.onKey(false, false, 100))
        assertEquals(VolumeGesture.Action.START, gesture.onKey(true, true, 300))
        assertEquals(VolumeGesture.Action.CONSUME, gesture.onKey(true, true, 800))
        assertEquals(VolumeGesture.Action.STOP, gesture.onKey(true, false, 2000))
        assertFalse(gesture.expired(5000))
    }

    @Test
    fun upAloneStillChangesVolume() {
        val gesture = VolumeGesture()
        assertEquals(VolumeGesture.Action.PASS, gesture.onKey(true, true, 0))
        assertEquals(VolumeGesture.Action.PASS, gesture.onKey(true, false, 50))
    }

    @Test
    fun lateUpDoesNotTalkAndDownExpiresOnce() {
        val gesture = VolumeGesture()
        gesture.onKey(false, true, 0)
        gesture.onKey(false, false, 50)
        assertFalse(gesture.expired(VolumeGesture.WINDOW_MS))
        assertEquals(VolumeGesture.Action.PASS, gesture.onKey(true, true, VolumeGesture.WINDOW_MS + 1))
        assertTrue(gesture.expired(VolumeGesture.WINDOW_MS + 1))
        assertFalse(gesture.expired(VolumeGesture.WINDOW_MS + 2))
    }

    @Test
    fun downWhileTalkingDoesNotArm() {
        val gesture = VolumeGesture()
        gesture.onKey(false, true, 0)
        gesture.onKey(true, true, 100)
        assertEquals(VolumeGesture.Action.CONSUME, gesture.onKey(false, true, 200))
        gesture.onKey(true, false, 300)
        assertFalse(gesture.expired(5000))
    }
    // endregion cases
}
