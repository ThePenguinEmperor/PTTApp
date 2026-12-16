package com.penguin.ptt

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log

/**
 * Records a few seconds and plays them back as others would hear them. Nothing is sent or saved.
 * @param onText called from the test thread with each step, in words.
 */
class MicTest(private val onText: (String) -> Unit) {

    companion object {
        private const val SECONDS = 3
        private const val QUIET = 25
        private const val TAG = "PttMicTest"
    }

    @Volatile private var running = false

    // region test
    /** Runs the test once; ignored while one runs. Needs RECORD_AUDIO. */
    fun start() {
        if (running) {
            return
        }
        running = true
        Thread({
            try {
                run()
            } catch (e: IllegalStateException) {
                Log.e(TAG, "test: " + e.message)
                onText("The microphone is not available")
            } finally {
                running = false
            }
        }, "ptt-mic-test").start()
    }

    /** Ends the test early. */
    fun stop() {
        running = false
    }

    private fun run() {
        onText("Speak now...")
        val pcm = record()
        if (!running) {
            return
        }
        val isQuiet = Sound.level(pcm) < QUIET
        onText(if (isQuiet) "Almost no sound was heard. Check the microphone." else "The microphone works. Playing it back...")
        if (!isQuiet) {
            play(Ulaw.decode(Ulaw.encode(pcm)))
            onText("The microphone works")
        }
    }

    @SuppressLint("MissingPermission")
    private fun record(): ByteArray {
        val least = AudioRecord.getMinBufferSize(Voice.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val source = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, Voice.RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(least, Voice.FRAME_BYTES * 4))
        val pcm = ByteArray(Voice.RATE * 2 * SECONDS)
        try {
            source.startRecording()
            var done = 0
            while (running && done < pcm.size) {
                val size = source.read(pcm, done, minOf(Voice.FRAME_BYTES, pcm.size - done))
                check(size > 0) { "read $size" }
                done += size
            }
        } finally {
            source.release()
        }
        return pcm
    }

    private fun play(pcm: ByteArray) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(Voice.RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(Voice.FRAME_BYTES * 8)
            .build()
        try {
            track.play()
            for (start in pcm.indices step Voice.FRAME_BYTES) {
                if (!running) return
                track.write(pcm, start, minOf(Voice.FRAME_BYTES, pcm.size - start))
            }
            track.stop()
            Thread.sleep(400)
        } finally {
            track.release()
        }
    }
    // endregion test
}
