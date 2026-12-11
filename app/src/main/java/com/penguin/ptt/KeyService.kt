package com.penguin.ptt

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.media.AudioManager
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility service that sees volume keys while other apps are in front.
 * Active only while PTT is connected to a channel.
 */
class KeyService : AccessibilityService() {

    companion object {
        private val STREAMS = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_RING)
    }

    private val gesture = VolumeGesture()
    private var savedVolumes = IntArray(STREAMS.size)

    // region keys
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val service = PttService.instance
        val code = event.keyCode
        if (service == null || (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN)) {
            return false
        }
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (gesture.onKey(code, event.action == KeyEvent.ACTION_DOWN, event.repeatCount, event.eventTime)) {
            VolumeGesture.Action.PASS -> return false
            VolumeGesture.Action.FIRST -> {
                savedVolumes = STREAMS.map { audio.getStreamVolume(it) }.toIntArray()
                return false
            }
            VolumeGesture.Action.START -> {
                restoreVolumes(audio)
                service.startTalk()
            }
            VolumeGesture.Action.STOP -> service.stopTalk()
            VolumeGesture.Action.CONSUME -> {
            }
        }
        return true
    }

    private fun restoreVolumes(audio: AudioManager) {
        STREAMS.forEachIndexed { index, stream ->
            try {
                audio.setStreamVolume(stream, savedVolumes[index], 0)
            } catch (e: SecurityException) {
                Log.e("PttKeys", "volume: " + e.message)
            }
        }
    }
    // endregion keys

    // region unused
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
    }
    // endregion unused
}
