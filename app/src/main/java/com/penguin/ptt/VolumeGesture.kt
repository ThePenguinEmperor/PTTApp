package com.penguin.ptt

/**
 * Volume key gesture: press vol-down, then press vol-up within WINDOW_MS.
 * Transmit lasts while vol-up stays down. A vol-down with no vol-up after it
 * expires, and the caller then lowers the volume as the key normally would.
 */
class VolumeGesture {

    enum class Action { PASS, CONSUME, START, STOP }

    companion object {
        const val WINDOW_MS = 800L
    }

    private var armedAt = -1L
    private var talking = false

    /**
     * Feeds one key event.
     * @param volumeUp true for vol-up, false for vol-down.
     * @param pressed true on key down, false on key up.
     */
    fun onKey(volumeUp: Boolean, pressed: Boolean, now: Long): Action {
        if (!volumeUp) {
            if (pressed && !talking) {
                armedAt = now
            }
            return Action.CONSUME
        }
        if (talking) {
            if (pressed) {
                return Action.CONSUME
            }
            talking = false
            return Action.STOP
        }
        if (pressed && armedAt >= 0 && now - armedAt <= WINDOW_MS) {
            armedAt = -1L
            talking = true
            return Action.START
        }
        return Action.PASS
    }

    /** Returns true once when an armed vol-down timed out with no vol-up. */
    fun expired(now: Long): Boolean {
        if (armedAt < 0 || now - armedAt <= WINDOW_MS) {
            return false
        }
        armedAt = -1L
        return true
    }
}
