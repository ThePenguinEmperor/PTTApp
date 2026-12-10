package com.penguin.ptt

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility service that sees volume keys while other apps are in front.
 * Android delivers these only while the screen is on.
 */
class KeyService : AccessibilityService() {

    private val gesture = VolumeGesture()
    private val main = Handler(Looper.getMainLooper())

    // region keys
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val service = PttService.instance
        val code = event.keyCode
        if (service == null || (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN)) {
            return false
        }
        val action = gesture.onKey(code == KeyEvent.KEYCODE_VOLUME_UP, event.action == KeyEvent.ACTION_DOWN, System.currentTimeMillis())
        when (action) {
            VolumeGesture.Action.START -> service.startTalk()
            VolumeGesture.Action.STOP -> service.stopTalk()
            VolumeGesture.Action.CONSUME -> main.postDelayed({ checkExpired() }, VolumeGesture.WINDOW_MS + 50)
            VolumeGesture.Action.PASS -> return false
        }
        return true
    }

    private fun checkExpired() {
        if (gesture.expired(System.currentTimeMillis())) {
            val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.adjustSuggestedStreamVolume(AudioManager.ADJUST_LOWER, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI)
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
