package com.penguin.ptt

/**
 * Start and restart rules for one member's playback.
 * Playback waits for a small cushion; a new message or a stall builds the cushion again,
 * and each stall makes it one frame larger, so a poor network costs delay instead of crackle.
 */
class Jitter {

    enum class Step { WAIT, START, PLAY, REFILL, RESTART }

    companion object {
        const val MIN_FRAMES = 2
        const val MAX_FRAMES = 6
        const val GAP_MS = 400L
    }

    var cushion = MIN_FRAMES
        private set
    private var waiting = 0
    private var playing = false
    private var lastAt = 0L
    private var stalls = 0

    // region rules
    /**
     * Feeds one arriving frame.
     * @param underruns total underruns the player has counted so far.
     * @return RESTART drops old sound and waits, REFILL pauses and waits, START begins playing with this frame.
     */
    fun onFrame(now: Long, underruns: Int): Step {
        val gap = now - lastAt
        val stalled = underruns > stalls
        lastAt = now
        stalls = underruns
        if (playing && (gap > GAP_MS || stalled)) {
            if (gap <= GAP_MS) cushion = minOf(cushion + 1, MAX_FRAMES)
            playing = false
            waiting = 1
            return if (gap > GAP_MS) Step.RESTART else Step.REFILL
        }
        if (playing) {
            return Step.PLAY
        }
        waiting++
        playing = waiting >= cushion
        return if (playing) Step.START else Step.WAIT
    }

    /** Ends the wait when no more frames come; true when playback must start now. */
    fun onSilence(): Boolean {
        val start = !playing && waiting > 0
        playing = playing || start
        return start
    }
    // endregion rules
}
