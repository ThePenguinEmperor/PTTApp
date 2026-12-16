package com.penguin.ptt

import android.content.Context

/** On/off choices shown in Settings, each kept on this phone and used from the next message on. */
enum class Option(private val key: String, private val initial: Boolean, val label: String, val help: String) {

    TALK_LIMIT("talk_limit", true, "Stop after 2 minutes of talking", "Off: you can talk without a limit, but a stuck button keeps the channel busy."),
    TAP_TALK("tap_talk", false, "Tap to talk", "Tap the round button to start and tap again to stop. The volume keys are still held."),
    SCREEN_KEYS("screen_keys", false, "Volume keys on stubborn phones", "Turn on if the volume keys do not start talking with the screen off. " +
        "Press volume down, then up and hold; or press up shortly and any volume key again to stop. Plays silence, which uses more battery."),
    VIBRATE("vibrate_voice", false, "Vibrate when someone starts talking", "Also works in silent mode."),
    FAST("fast_voice", false, "Fast voice", "Voices arrive without the 1 second wait, but break up on a weak network."),
    LOUD("loud", false, "Louder voices", "For noisy places. Very loud voices may sound rough."),
    EARPIECE("earpiece", false, "Listen through the earpiece", "Hold the phone to your ear, like a call. A connected headset still comes first."),
    SILENT("silent", false, "Silent mode", "Nothing plays. You still see who talks, and calls only vibrate.");

    // region value
    /** The saved choice. */
    fun isOn(context: Context): Boolean {
        val prefs = context.getSharedPreferences("ptt", Context.MODE_PRIVATE)
        return prefs.getBoolean(key, initial)
    }

    /** Saves the choice. */
    fun set(context: Context, value: Boolean) {
        val prefs = context.getSharedPreferences("ptt", Context.MODE_PRIVATE)
        prefs.edit().putBoolean(key, value).apply()
    }
    // endregion value
}
