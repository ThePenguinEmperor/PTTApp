package com.penguin.ptt

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log

/**
 * Microphone capture and per-member playback, both at once (full duplex).
 * Frames are 40 ms of 8 kHz mu-law, about 64 kbit/s while talking and nothing otherwise.
 * The phone stays in communication mode only while someone talks, so echo cancelling works.
 * Playback runs on its own thread so the network is never held up; each track starts after two frames
 * to ride out jitter. Talk keeps recording a short tail after release, so the last word is sent.
 */
class Voice(context: Context, private val onFrame: (ByteArray) -> Unit) {

    companion object {
        const val RATE = 8000
        const val FRAME_BYTES = 640
        private const val IDLE_MS = 3000L
        private const val TAIL_MS = 300L
        private const val PREBUFFER = 2
        private const val TAG = "PttVoice"
    }

    private class Track(val track: AudioTrack, var lastWrite: Long, var frames: Int = 0)

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val tracks = HashMap<Int, Track>()
    private val player = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var recording = false
    @Volatile private var stopAt = Long.MAX_VALUE
    private var callMode = false

    // region talking
    /** Starts sending microphone frames; needs RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun startTalk() {
        stopAt = Long.MAX_VALUE
        if (recording) {
            return
        }
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), FRAME_BYTES * 4)
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "mic: " + e.message)
            return
        }
        if (AcousticEchoCanceler.isAvailable()) {
            AcousticEchoCanceler.create(record.audioSessionId)?.enabled = true
        }
        recording = true
        Thread({ captureLoop(record) }, "ptt-mic").start()
    }

    /** Stops the microphone after a short tail. */
    fun stopTalk() {
        stopAt = System.currentTimeMillis() + TAIL_MS
    }

    private fun captureLoop(record: AudioRecord) {
        try {
            record.startRecording()
            player.execute { enterCall() }
            while (recording && System.currentTimeMillis() < stopAt) {
                val frame = ByteArray(FRAME_BYTES)
                if (record.read(frame, 0, FRAME_BYTES) == FRAME_BYTES) {
                    onFrame(Ulaw.encode(frame))
                }
            }
        } catch (e: IllegalStateException) {
            Log.e(TAG, "capture: " + e.message)
        } finally {
            record.release()
            recording = false
        }
    }
    // endregion talking

    // region listening
    /** Plays one mu-law frame from a member without blocking the caller. */
    fun play(sender: Int, ulaw: ByteArray) {
        try {
            player.execute { write(sender, Ulaw.decode(ulaw)) }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            Log.e(TAG, "player closed")
        }
    }

    @Synchronized
    private fun write(sender: Int, pcm: ByteArray) {
        enterCall()
        val now = System.currentTimeMillis()
        val entry = tracks.getOrPut(sender) { Track(newTrack(), now) }
        entry.lastWrite = now
        entry.track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
        entry.frames++
        if (entry.frames == PREBUFFER) {
            entry.track.play()
        }
    }

    /** Frees tracks of silent members and leaves call mode when all is quiet. */
    @Synchronized
    fun cleanup() {
        val now = System.currentTimeMillis()
        val idle = tracks.filterValues { now - it.lastWrite > IDLE_MS }.keys
        idle.forEach { tracks.remove(it)?.track?.release() }
        if (tracks.isEmpty() && !recording && callMode) {
            callMode = false
            audio.isSpeakerphoneOn = false
            audio.mode = AudioManager.MODE_NORMAL
        }
    }

    /** Stops everything. */
    @Synchronized
    fun close() {
        recording = false
        player.shutdown()
        tracks.values.forEach { it.track.release() }
        tracks.clear()
        cleanup()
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
            .setBufferSizeInBytes(maxOf(size, FRAME_BYTES * 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        return track
    }

    @Synchronized
    private fun enterCall() {
        if (!callMode) {
            callMode = true
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            audio.isSpeakerphoneOn = true
        }
    }
    // endregion listening
}
