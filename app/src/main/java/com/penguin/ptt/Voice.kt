package com.penguin.ptt

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Microphone capture and per-member playback, both at once (full duplex).
 * Frames are 40 ms of 8 kHz mu-law, about 64 kbit/s while talking and nothing otherwise.
 * The phone stays in communication mode only while someone talks, so echo cancelling works.
 * Playback runs on its own thread so the network is never held up; Jitter decides when each track starts.
 * Talk keeps recording a short tail after release, so the last word is sent.
 * @param onFail called from the microphone thread when nothing can be recorded.
 */
class Voice(private val context: Context, private val onFrame: (ByteArray) -> Unit, private val onFail: () -> Unit) {

    companion object {
        const val RATE = 8000
        const val FRAME_BYTES = 640
        private const val IDLE_MS = 3000L
        private const val TAIL_MS = 300L
        private const val KICK_MS = 250L
        private const val SILENCE_CHECK = 5
        private const val TAG = "PttVoice"
    }

    private class Track(val track: AudioTrack, var lastWrite: Long, val jitter: Jitter = Jitter())

    private val route = AudioRoute(context)
    private val tracks = HashMap<Int, Track>()
    private val player = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var recording = false
    @Volatile private var stopAt = Long.MAX_VALUE
    @Volatile private var blocked = false
    /** Microphone loudness now, 0 to 100. */
    @Volatile var level = 0
        private set

    // region talking
    /** Starts sending microphone frames; needs RECORD_AUDIO. False when the microphone cannot be opened. */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun startTalk(): Boolean {
        stopAt = Long.MAX_VALUE
        if (recording) {
            return true
        }
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), FRAME_BYTES * 4)
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "mic: " + e.message)
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "mic: not available")
            record.release()
            return false
        }
        recording = true
        Thread({ captureLoop(record) }, "ptt-mic").start()
        return true
    }

    /** Stops the microphone after a short tail. */
    fun stopTalk() {
        stopAt = System.currentTimeMillis() + TAIL_MS
    }

    private fun captureLoop(record: AudioRecord) {
        val effects = cleanSound(record.audioSessionId)
        try {
            record.startRecording()
            player.execute { enterCall() }
            var count = 0
            while (recording && System.currentTimeMillis() < stopAt) {
                val frame = ByteArray(FRAME_BYTES)
                val size = record.read(frame, 0, FRAME_BYTES)
                count++
                if (size < 0 || count == SILENCE_CHECK && isSilenced(record)) {
                    onFail()
                    break
                }
                if (size == FRAME_BYTES) {
                    level = Sound.level(frame)
                    onFrame(Ulaw.encode(frame))
                }
            }
        } catch (e: IllegalStateException) {
            Log.e(TAG, "capture: " + e.message)
            onFail()
        } catch (e: RejectedExecutionException) {
            Log.e(TAG, "player closed")
        } finally {
            effects.forEach { it.release() }
            record.release()
            level = 0
            recording = false
        }
    }

    private fun cleanSound(session: Int): List<android.media.audiofx.AudioEffect> {
        val effects = listOfNotNull(
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session) else null,
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session) else null,
            if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session) else null)
        effects.forEach { it.enabled = true }
        return effects
    }

    private fun isSilenced(record: AudioRecord): Boolean {
        val silenced = Build.VERSION.SDK_INT >= 29 && record.activeRecordingConfiguration?.isClientSilenced == true
        if (silenced) {
            Log.e(TAG, "mic: silenced by the system")
        }
        return silenced
    }
    // endregion talking

    // region listening
    /** True while a phone call owns the sound; checked live, so call it about once a second. */
    fun isBusy(): Boolean {
        blocked = route.isBusy()
        return blocked
    }

    /** Plays one mu-law frame from a member without blocking the caller. */
    fun play(sender: Int, ulaw: ByteArray) {
        try {
            player.execute {
                val pcm = Ulaw.decode(ulaw)
                write(sender, if (Option.LOUD.isOn(context)) Sound.boost(pcm) else pcm)
            }
        } catch (e: RejectedExecutionException) {
            Log.e(TAG, "player closed")
        }
    }

    @Synchronized
    private fun write(sender: Int, pcm: ByteArray) {
        if (blocked || tracks.isEmpty() && !recording && isBusy()) {
            return
        }
        enterCall()
        val now = System.currentTimeMillis()
        val entry = tracks.getOrPut(sender) { Track(newTrack(), now) }
        val step = entry.jitter.onFrame(now, entry.track.underrunCount)
        entry.lastWrite = now
        if (step == Jitter.Step.RESTART || step == Jitter.Step.REFILL) {
            entry.track.pause()
        }
        if (step == Jitter.Step.RESTART) {
            entry.track.flush()
        }
        entry.track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
        if (step == Jitter.Step.START) {
            entry.track.play()
        } else if (step != Jitter.Step.PLAY) {
            player.schedule({ playRest(sender, now) }, KICK_MS, TimeUnit.MILLISECONDS)
        }
    }

    @Synchronized
    private fun playRest(sender: Int, writtenAt: Long) {
        val entry = tracks[sender] ?: return
        if (entry.lastWrite == writtenAt && entry.jitter.onSilence()) {
            entry.track.play()
        }
    }

    /** Frees tracks of silent members and leaves call mode when all is quiet. */
    @Synchronized
    fun cleanup() {
        val now = System.currentTimeMillis()
        val idle = tracks.filterValues { blocked || now - it.lastWrite > IDLE_MS }.keys.toList()
        idle.forEach { tracks.remove(it)?.track?.release() }
        if (tracks.isEmpty() && !recording) {
            route.leave()
        }
    }

    /** Stops everything. */
    @Synchronized
    fun close() {
        recording = false
        player.shutdownNow()
        tracks.values.forEach { it.track.release() }
        tracks.clear()
        route.leave()
    }

    private fun newTrack(): AudioTrack {
        val size = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(size, FRAME_BYTES * (Jitter.MAX_FRAMES + 4)))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        return track
    }

    @Synchronized
    private fun enterCall() {
        if (!blocked) {
            route.enter()
        }
    }
    // endregion listening
}
