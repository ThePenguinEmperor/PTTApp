package com.penguin.ptt

/**
 * Volume key gesture: double tap either volume key and keep the second press down to talk.
 * The first tap changes the volume as usual; the caller saves the volume on FIRST and restores it on START.
 */
class VolumeGesture {

    enum class Action { PASS, FIRST, START, CONSUME, STOP }

    companion object {
        const val WINDOW_MS = 500L
    }

    private var firstAt = -1L
    private var talkKey = -1

    /**
     * Feeds one volume key event.
     * @param key the key code; the release of the key that started talk stops it.
     * @param repeat the event repeat count; held keys repeat.
     */
    fun onKey(key: Int, pressed: Boolean, repeat: Int, now: Long): Action {
        if (talkKey >= 0) {
            if (!pressed && key == talkKey) {
                talkKey = -1
                return Action.STOP
            }
            return Action.CONSUME
        }
        if (!pressed) {
            return Action.PASS
        }
        if (repeat > 0) {
            firstAt = -1L
            return Action.PASS
        }
        if (firstAt >= 0 && now - firstAt <= WINDOW_MS) {
            firstAt = -1L
            talkKey = key
            return Action.START
        }
        firstAt = now
        return Action.FIRST
    }
}
