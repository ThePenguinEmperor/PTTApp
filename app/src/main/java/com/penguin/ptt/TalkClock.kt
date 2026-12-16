package com.penguin.ptt

/** The talk limit and what the talk button shows while talking. */
object TalkClock {

    const val LIMIT_MS = 120000L
    const val WARN_MS = 10000L

    // region rules
    /** Time talked so far, or a countdown in the last seconds before the limit. */
    fun label(talkedMs: Long, limited: Boolean): String {
        val left = LIMIT_MS - talkedMs
        if (limited && left <= WARN_MS) {
            return "STOPS IN\n" + maxOf(0L, (left + 999) / 1000) + " s"
        }
        val seconds = talkedMs / 1000
        return "TALKING\n" + seconds / 60 + ":" + (seconds % 60).toString().padStart(2, '0')
    }
    // endregion rules
}
