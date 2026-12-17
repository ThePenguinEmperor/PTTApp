package com.penguin.ptt

import android.content.Context
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * Catches volume keys without Accessibility: a media session with remote volume receives every press
 * (direction +1 or -1, repeating while held) and a 0 on release. Normal presses are passed on to the
 * phone volume; a double tap held down talks, and the volume returns to its level before the first tap.
 * Android delivers volume events only to a session that has a callback, so an empty one is set.
 */
class VolumeKeys(context: Context, private val service: PttService) {

    companion object {
        private const val SILENCE_MS = 900L
        private val STREAMS = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_RING)
    }

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val power = context.getSystemService(PowerManager::class.java)
    private val session = MediaSession(context, "ptt-keys")
    private val gesture = VolumeGesture()
    private val main = Handler(Looper.getMainLooper())
    private val watchdog = Runnable { checkSilence() }
    private var savedVolumes = IntArray(STREAMS.size)
    private var heldKey = 0
    private var lastEvent = 0L

    init {
        session.setCallback(object : MediaSession.Callback() {}, main)
        session.setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 50, 25) {
            override fun onAdjustVolume(direction: Int) {
                onAdjust(direction)
            }
        })
        session.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 0f).build())
        session.isActive = true
    }

    // region keys
    /** Releases the media session so volume keys go back to the phone. */
    fun close() {
        main.removeCallbacks(watchdog)
        session.isActive = false
        session.release()
    }

    private fun onAdjust(direction: Int) {
        val now = SystemClock.uptimeMillis()
        lastEvent = now
        val pressed = direction != 0
        val key = if (pressed) direction else heldKey
        val repeat = if (pressed && heldKey == direction) 1 else 0
        heldKey = if (pressed) direction else 0
        when (gesture.onKey(key, pressed, repeat, now)) {
            VolumeGesture.Action.FIRST -> {
                savedVolumes = STREAMS.map { audio.getStreamVolume(it) }.toIntArray()
                passOn(direction)
            }
            VolumeGesture.Action.PASS -> if (pressed) passOn(direction)
            VolumeGesture.Action.START -> {
                restoreVolumes()
                service.startTalk()
                main.postDelayed(watchdog, SILENCE_MS)
            }
            VolumeGesture.Action.STOP -> service.stopTalk()
            VolumeGesture.Action.CONSUME -> {
            }
        }
    }

    /** Ends talking when the release got lost. With the screen off a held key does not repeat, so silence means nothing. */
    private fun checkSilence() {
        if (!service.talking || heldKey == 0) {
            return
        }
        if (power.isInteractive && SystemClock.uptimeMillis() - lastEvent > SILENCE_MS) {
            onAdjust(0)
        } else {
            main.postDelayed(watchdog, 200)
        }
    }

    private fun passOn(direction: Int) {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun restoreVolumes() {
        STREAMS.forEachIndexed { index, stream ->
            try {
                audio.setStreamVolume(stream, savedVolumes[index], 0)
            } catch (e: SecurityException) {
                Log.e("PttKeys", "volume: " + e.message)
            }
        }
    }
    // endregion keys
}
