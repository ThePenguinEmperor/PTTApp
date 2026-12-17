package com.penguin.ptt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlin.math.abs

/**
 * Volume keys for phones that keep them from VolumeKeys, as Android 12 does.
 * With the screen off Android passes the keys on only while music plays, so this plays silence and watches the volume.
 * The volume is put back after each press while talking, so that it can move again.
 * Before Android 14 the system tells about each press. Later ones merge those messages, so there this looks at the
 * volume every LOOK_MS, where a change of speaker also moves it, by more than a key does or just after talking starts.
 */
class SilentKeys(private val context: Context, private val service: PttService) {

    companion object {
        private const val RATE = 8000
        private const val LOOK_MS = 40L
        private const val SETTLE_MS = 350L
        private const val KEY_SHARE = 10
        private const val ECHO_MS = 500L
        private const val CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        private const val OLD_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
        private const val TAG = "PttKeys"
        private val STREAMS = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_VOICE_CALL)

        /** True on phones whose Android does not give volume keys to VolumeKeys. */
        fun isNeeded(context: Context): Boolean {
            if (Build.VERSION.SDK_INT <= 31) {
                return Build.VERSION.SDK_INT == 31
            }
            val id = context.resources.getIdentifier("config_volumeAdjustmentForRemoteGroupSessions", "bool", "android")
            return id != 0 && !context.resources.getBoolean(id)
        }
    }

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val gesture = PressGesture()
    private val look = Runnable { look() }
    private val before = HashMap<Int, Int>()
    private val known = HashMap<Int, Int>()
    private val echoes = HashMap<Int, Long>()
    private val isTold = Build.VERSION.SDK_INT < 34
    private val told = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onTold(intent.getIntExtra(STREAM, -1), intent.getIntExtra(VALUE, 0), intent.getIntExtra(OLD_VALUE, 0))
        }
    }
    private var startedAt = 0L
    private val silence = newSilence()

    init {
        silence.play()
        if (isTold) {
            context.registerReceiver(told, IntentFilter(CHANGED))
        } else {
            look()
        }
    }

    // region keys
    /** Stops the silence and leaves the volume keys to the phone. */
    fun close() {
        main.removeCallbacks(look)
        if (isTold) {
            context.unregisterReceiver(told)
        }
        putBack()
        silence.release()
    }

    private fun onTold(stream: Int, value: Int, old: Int) {
        val now = SystemClock.uptimeMillis()
        val isEcho = now - (echoes[stream] ?: -ECHO_MS) < ECHO_MS && value == known[stream]
        if (stream !in STREAMS || value == old) {
            return
        }
        if (isEcho) {
            echoes.remove(stream)
            return
        }
        onPress(stream, value, old, now)
        main.removeCallbacks(look)
        main.post(look)
    }

    private fun look() {
        val now = SystemClock.uptimeMillis()
        if (!isTold) {
            readVolumes(now)
        }
        if (gesture.isReleased(now)) {
            service.stopTalk()
        }
        if (before.isNotEmpty() && !service.talking) {
            gesture.reset()
            putBack()
        }
        if (!isTold || before.isNotEmpty()) {
            main.postDelayed(look, LOOK_MS)
        }
    }

    private fun readVolumes(now: Long) {
        for (stream in STREAMS) {
            val value = audio.getStreamVolume(stream)
            val old = known.put(stream, value) ?: value
            val step = audio.getStreamMaxVolume(stream) / KEY_SHARE + 1
            if (value == old || now - startedAt <= SETTLE_MS) {
                continue
            }
            if (abs(value - old) <= step) {
                onPress(stream, value, old, now)
            } else if (service.talking) {
                makeRoom(stream, value)
            }
        }
    }

    private fun onPress(stream: Int, value: Int, old: Int, now: Long) {
        when (gesture.onPress(value.compareTo(old), now)) {
            PressGesture.Action.START -> {
                STREAMS.forEach { before[it] = audio.getStreamVolume(it) }
                service.startTalk()
                STREAMS.forEach { makeRoom(it, before[it]) }
                startedAt = SystemClock.uptimeMillis()
                gesture.began(startedAt)
            }
            PressGesture.Action.STOP -> service.stopTalk()
            PressGesture.Action.NONE -> if (service.talking) set(stream, old)
        }
    }

    /** At the loudest or lowest step a press would change nothing, so the volume moves one step inside. */
    private fun makeRoom(stream: Int, volume: Int?) {
        set(stream, (volume ?: 0).coerceIn(2, audio.getStreamMaxVolume(stream) - 1))
    }

    private fun putBack() {
        before.forEach { (stream, value) -> set(stream, value) }
        before.clear()
    }

    private fun set(stream: Int, value: Int) {
        if (audio.getStreamVolume(stream) == value) {
            return
        }
        try {
            audio.setStreamVolume(stream, value, 0)
            known[stream] = audio.getStreamVolume(stream)
            echoes[stream] = SystemClock.uptimeMillis()
        } catch (e: SecurityException) {
            Log.e(TAG, "volume: " + e.message)
        }
    }

    private fun newSilence(): AudioTrack {
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(RATE * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(ByteArray(RATE * 2), 0, RATE * 2)
        track.setLoopPoints(0, RATE, -1)
        return track
    }
    // endregion keys
}
