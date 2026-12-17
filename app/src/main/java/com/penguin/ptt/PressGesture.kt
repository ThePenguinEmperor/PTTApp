package com.penguin.ptt

/**
 * Volume gesture for phones that tell only about presses, not releases: down, then up, starts talking.
 * Holding up repeats the press, and talking ends when the repeats end. A short press talks until the next press.
 */
class PressGesture {

    enum class Action { NONE, START, STOP }

    companion object {
        const val WINDOW_MS = 800L
        const val FIRST_REPEAT_MS = 750L
        const val RELEASED_MS = 300L
    }

    private var downAt = -1L
    private var startedAt = -1L
    private var repeatAt = -1L

    // region events
    /** Feeds one press; direction is +1 for up and -1 for down. */
    fun onPress(direction: Int, now: Long): Action {
        if (startedAt >= 0) {
            if (repeatAt >= 0 || direction > 0 && now - startedAt < FIRST_REPEAT_MS) {
                repeatAt = now
                return Action.NONE
            }
            reset()
            return Action.STOP
        }
        if (direction > 0 && downAt >= 0 && now - downAt <= WINDOW_MS) {
            downAt = -1L
            startedAt = now
            return Action.START
        }
        downAt = if (direction < 0) now else -1L
        return Action.NONE
    }

    /** Counts the hold from here, since opening the microphone takes a moment. */
    fun began(now: Long) {
        startedAt = now
    }

    /** True once a held key has stopped repeating. */
    fun isReleased(now: Long): Boolean {
        return repeatAt >= 0 && now - repeatAt > RELEASED_MS
    }

    /** Forgets the presses, after talking has ended in any way. */
    fun reset() {
        downAt = -1L
        startedAt = -1L
        repeatAt = -1L
    }
    // endregion events
}
