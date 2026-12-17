package com.penguin.ptt

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager

/** Holds the wake, WiFi and multicast locks, each only while asked for. Safe to call from any thread. */
class Power(context: Context) {

    companion object {
        const val ANSWER_MS = 500L
        const val SWEEP_MS = 8000L
    }

    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val manager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val multicast = wifi.createMulticastLock("ptt")
    @Suppress("DEPRECATION")
    private val fastWifi = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ptt")
    private val cpu = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ptt:voice")
    private val short = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ptt:packet")

    init {
        multicast.setReferenceCounted(false)
        fastWifi.setReferenceCounted(false)
        cpu.setReferenceCounted(false)
        short.setReferenceCounted(false)
    }

    // region locks
    /** Takes the locks that are needed and frees the others. */
    @Synchronized
    fun apply(need: Cadence.Need) {
        if (need.cpu != cpu.isHeld) {
            if (need.cpu) cpu.acquire() else cpu.release()
        }
        if (need.fastWifi != fastWifi.isHeld) {
            if (need.fastWifi) fastWifi.acquire() else fastWifi.release()
        }
        if (need.broadcasts != multicast.isHeld) {
            if (need.broadcasts) multicast.acquire() else multicast.release()
        }
    }

    /** Keeps the CPU up for a short piece of work: ANSWER_MS for one packet, SWEEP_MS for a search. */
    @Synchronized
    fun blink(lengthMs: Long) {
        if (!cpu.isHeld || lengthMs > ANSWER_MS) {
            short.acquire(lengthMs)
        }
    }

    /** Frees everything. */
    @Synchronized
    fun close() {
        apply(Cadence.Need(cpu = false, fastWifi = false, broadcasts = false))
        if (short.isHeld) {
            short.release()
        }
    }
    // endregion locks
}
