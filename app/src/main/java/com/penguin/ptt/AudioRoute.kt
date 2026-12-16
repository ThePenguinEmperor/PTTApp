package com.penguin.ptt

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Call mode while someone talks: picks a connected headset before the speaker or earpiece, lowers other apps' sound,
 * and stays away while the phone is in a real call.
 */
class AudioRoute(private val context: Context) {

    companion object {
        private val HEADSETS = listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
    }

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
        .setOnAudioFocusChangeListener { }
        .build()
    private var active = false
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            reroute()
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            reroute()
        }
    }

    // region mode
    /** True while a phone call, or another app's call, owns the sound. */
    @Synchronized
    fun isBusy(): Boolean {
        val mode = audio.mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE ||
            mode == AudioManager.MODE_IN_COMMUNICATION && !active
    }

    /** Enters call mode. */
    @Synchronized
    fun enter() {
        if (active) {
            return
        }
        active = true
        audio.requestAudioFocus(focus)
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        route()
        audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
    }

    /** Returns the phone to normal sound. */
    @Suppress("DEPRECATION")
    @Synchronized
    fun leave() {
        if (!active) {
            return
        }
        active = false
        audio.unregisterAudioDeviceCallback(devices)
        if (Build.VERSION.SDK_INT >= 31) {
            audio.clearCommunicationDevice()
        } else {
            audio.stopBluetoothSco()
            audio.isSpeakerphoneOn = false
        }
        audio.mode = AudioManager.MODE_NORMAL
        audio.abandonAudioFocusRequest(focus)
    }

    @Synchronized
    private fun reroute() {
        if (active) {
            route()
        }
    }

    @Suppress("DEPRECATION")
    private fun route() {
        val ear = Option.EARPIECE.isOn(context)
        if (Build.VERSION.SDK_INT >= 31) {
            val found = audio.availableCommunicationDevices
            val best = HEADSETS.firstNotNullOfOrNull { type -> found.firstOrNull { it.type == type } }
                ?: found.firstOrNull { it.type == if (ear) AudioDeviceInfo.TYPE_BUILTIN_EARPIECE else AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (best != null && audio.communicationDevice?.id != best.id) audio.setCommunicationDevice(best)
            return
        }
        val types = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
        val wired = types.any { it in HEADSETS && it != AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        val bluetooth = !wired && AudioDeviceInfo.TYPE_BLUETOOTH_SCO in types
        if (bluetooth) audio.startBluetoothSco() else audio.stopBluetoothSco()
        audio.isSpeakerphoneOn = !wired && !bluetooth && !ear
    }
    // endregion mode
}
