package com.penguin.ptt

/**
 * Puts one member's voice frames back in order before they play.
 * Playback starts once a cushion has arrived, or a short message is complete, so late and lost frames can still be
 * asked for again. Each stall makes the cushion larger, up to most; calm messages shrink it back toward least.
 */
class Inbox(private val least: Int, private val most: Int) {

    companion object {
        const val GAP_MS = 400L
        const val ASK_MS = 120L
        const val MAX_ASK = 40
        const val MAX_JUMP = 200
        private const val START = 1 shl 20
        private const val SILENCE = 0xFF.toByte()
    }

    var cushion = least
        private set
    /** Frames that never came in time. */
    var lost = 0
        private set
    /** True from the start of playback until the frames run out. */
    var playing = false
        private set
    private val frames = HashMap<Int, ByteArray>()
    private val asked = HashMap<Int, Long>()
    private var expected = -1
    private var highest = -1
    private var end = -1
    private var lastAt = 0L
    private var last: ByteArray? = null

    // region arriving
    /**
     * Adds one frame, or the end of a message.
     * @param first the 16 bit number of the message's first frame.
     * @param number the 16 bit number of this frame; for the end, the number after the last frame.
     * @param frame the sound, or null for the end.
     */
    fun put(first: Int, number: Int, frame: ByteArray?, now: Long) {
        val at = place(number)
        val start = at - ((number - first) and 0xFFFF)
        if (expected < 0 || frames.isEmpty() && start > expected || at - highest > MAX_JUMP) {
            frames.clear()
            expected = if (at - start <= MAX_JUMP) start else at
            highest = expected
        }
        if (at < expected) {
            return
        }
        lastAt = now
        if (frame == null) {
            end = at
            highest = maxOf(highest, at)
            return
        }
        frames[at] = frame
        highest = maxOf(highest, at + 1)
    }

    /** Numbers to ask the sender for again now, each at most every ASK_MS. */
    fun missing(now: Long): List<Int> {
        asked.keys.removeAll { it < expected }
        val found = (expected until highest).filter { it !in frames && now - (asked[it] ?: 0L) >= ASK_MS }.take(MAX_ASK)
        found.forEach { asked[it] = now }
        return found.map { it and 0xFFFF }
    }

    private fun place(number: Int): Int {
        val base = if (expected < 0) START else expected
        return base + (number - base).toShort()
    }
    // endregion arriving

    // region playing
    /**
     * The next frame to play, or null to wait.
     * @param urgent the player is about to run dry: a missing frame is replaced instead of waited for.
     */
    fun take(now: Long, urgent: Boolean): ByteArray? {
        playing = playing || isReady(now)
        if (!playing) {
            return null
        }
        val next = frames.remove(expected)
        if (next != null) {
            expected++
            last = next
            return next
        }
        if (expected < highest) {
            return if (urgent) replace() else null
        }
        if (urgent) {
            playing = false
            cushion = if (end == highest) maxOf(cushion - 1, least) else minOf(cushion + cushion / 2 + 1, most)
        }
        return null
    }

    private fun isReady(now: Long): Boolean {
        val waiting = highest - expected
        val complete = waiting > 0 && end == highest && (expected until highest).all { it in frames }
        return waiting > 0 && (waiting >= cushion || complete || now - lastAt > GAP_MS)
    }

    /** Repeats the frame before a short hole, then falls silent. */
    private fun replace(): ByteArray {
        val before = last
        expected++
        lost++
        last = null
        return before ?: ByteArray(VoiceFrame.SAMPLES) { SILENCE }
    }
    // endregion playing
}
