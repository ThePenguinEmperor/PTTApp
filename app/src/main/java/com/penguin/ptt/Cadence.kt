package com.penguin.ptt

/**
 * Decides how often the service wakes and what it keeps awake.
 * Idle means no timer and no lock: an incoming unicast packet wakes the phone by itself.
 */
object Cadence {

    const val BUSY_MS = 1000L
    const val KEEPALIVE_MS = 25000L
    const val NONE = 0L

    /** What must stay awake: the CPU, WiFi without power save, and WiFi broadcast reception. */
    data class Need(val cpu: Boolean, val fastWifi: Boolean, val broadcasts: Boolean)

    // region rules
    /**
     * Delay to the next timer run; NONE stops the timer.
     * @param watched the app screen is open.
     * @param busy someone is talking or an invite is being sent.
     * @param farPeers a member is reached through NAT, which closes without regular packets.
     */
    fun delay(watched: Boolean, busy: Boolean, farPeers: Boolean): Long {
        return when {
            watched || busy -> BUSY_MS
            farPeers -> KEEPALIVE_MS
            else -> NONE
        }
    }

    /** Locks for the same state; alwaysReady is the user's choice to trade battery for certainty. */
    fun need(watched: Boolean, busy: Boolean, farPeers: Boolean, alwaysReady: Boolean): Need {
        val awake = busy || alwaysReady
        return Need(awake || farPeers, awake, awake || watched)
    }
    // endregion rules
}
