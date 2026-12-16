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
 * Frames are 40 ms of 16 kHz PCM; they travel as mu-law, about 130 kbit/s while talking and nothing otherwise.
 * The phone stays in communication mode only while someone talks, so echo cancelling works.
 * Playback runs on its own thread, which feeds a short track from each member's Inbox every FEED_MS.
 * Talk keeps recording a short tail after release, so the last word is sent.
 * @param onEnd called from the microphone thread after the last frame.
 * @param onFail called from the microphone thread when nothing can be recorded.
 * @param onMissing called from the playback thread with a member and the frame numbers to ask for again.
 */
class Voice(private val context: Context, private val onFrame: (ByteArray) -> Unit, private val onEnd: () -> Unit,
            private val onFail: () -> Unit, private val onMissing: (Int, List<Int>) -> Unit) {

    companion object {
        const val RATE = 16000
        const val FRAME_BYTES = 1280
        private const val FRAME_SAMPLES = FRAME_BYTES / 2
        private const val TRACK_FRAMES = 4
        private const val FEED_MS = 20L
        private const val CLEAR_LEAST = 25
        private const val CLEAR_MOST = 75
        private const val FAST_LEAST = 3
        private const val FAST_MOST = 15
        private const val WHOLE = 100000
        private const val IDLE_MS = 3000L
        private const val TAIL_MS = 300L
        private const val SILENCE_CHECK = 5
        private const val TAG = "PttVoice"
    }

    private class Stream(val track: AudioTrack, val inbox: Inbox, var lastUse: Long) {
        var written = 0
        var count = 0
        var needsPad = false
    }

    private val route = AudioRoute(context)
    private val streams = HashMap<Int, Stream>()
    private var feeding = false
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
                    onFrame(frame)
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
            onEnd()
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

    /**
     * Takes one numbered frame, or the end of a message, without blocking the caller.
     * @param whole plays the message only once it is complete.
     */
    fun receive(sender: Int, frame: VoiceFrame.Voice, whole: Boolean = false) {
        onPlayer {
            val fast = Option.FAST.isOn(context)
            val least = if (whole) WHOLE else if (fast) FAST_LEAST else CLEAR_LEAST
            val most = if (whole) WHOLE else if (fast) FAST_MOST else CLEAR_MOST
            stream(sender, least, most)?.inbox?.put(frame.first, frame.number, frame.sound, System.currentTimeMillis())
            feed()
        }
    }

    /** Plays a frame without a number, from an older app. */
    fun play(sender: Int, pcm: ByteArray) {
        onPlayer {
            val found = stream(sender, FAST_LEAST, FAST_LEAST)
            if (found != null) {
                found.inbox.put(found.count, found.count, Ulaw.encode(pcm), System.currentTimeMillis())
                found.count = (found.count + 1) and 0xFFFF
                feed()
            }
        }
    }

    /** Drops a member's sound that has not played yet. */
    fun drop(sender: Int) {
        onPlayer { forget(sender) }
    }

    @Synchronized
    private fun forget(sender: Int) {
        streams.remove(sender)?.track?.release()
    }

    private fun onPlayer(task: () -> Unit) {
        try {
            player.execute(task)
        } catch (e: RejectedExecutionException) {
            Log.e(TAG, "player closed")
        }
    }

    @Synchronized
    private fun stream(sender: Int, least: Int, most: Int): Stream? {
        if (blocked || streams.isEmpty() && !recording && isBusy()) {
            return null
        }
        val now = System.currentTimeMillis()
        val found = streams.getOrPut(sender) { Stream(newTrack(), Inbox(least, most), now) }
        found.lastUse = now
        return found
    }

    /** Tops up every track, then runs again while any member's track is open. */
    @Synchronized
    private fun feed() {
        if (feeding) {
            return
        }
        streams.forEach { (sender, stream) -> fill(sender, stream) }
        feeding = streams.isNotEmpty() && !player.isShutdown
        if (feeding) {
            player.schedule({
                feeding = false
                feed()
            }, FEED_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun fill(sender: Int, stream: Stream) {
        val now = System.currentTimeMillis()
        val size = stream.track.bufferSizeInFrames
        var left = stream.written - stream.track.playbackHeadPosition
        while (size - left >= FRAME_SAMPLES) {
            val next = stream.inbox.take(now, left <= FRAME_SAMPLES * 2) ?: break
            val pcm = Ulaw.decode(next)
            enterCall()
            write(stream, if (Option.LOUD.isOn(context)) Sound.boost(pcm) else pcm)
            stream.needsPad = true
            stream.lastUse = now
            left += FRAME_SAMPLES
        }
        if (stream.needsPad && !stream.inbox.playing) {
            stream.needsPad = false
            write(stream, ByteArray(maxOf(0, size - left) * 2))
        }
        val missing = stream.inbox.missing(now)
        if (missing.isNotEmpty()) {
            onMissing(sender, missing)
        }
    }

    /** A track starts sounding only when it is full, so a short message needs silence after it. */
    private fun write(stream: Stream, pcm: ByteArray) {
        val size = stream.track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
        stream.written += maxOf(0, size) / 2
    }

    /** Frees tracks of silent members and leaves call mode when all is quiet. */
    @Synchronized
    fun cleanup() {
        val now = System.currentTimeMillis()
        val idle = streams.filterValues { blocked || now - it.lastUse > IDLE_MS }.keys.toList()
        idle.mapNotNull { streams.remove(it) }.forEach {
            Log.i(TAG, "voice ended: " + it.inbox.lost + " frames lost, cushion " + it.inbox.cushion)
            it.track.release()
        }
        if (streams.isEmpty() && !recording) {
            route.leave()
        }
    }

    /** Stops everything. */
    @Synchronized
    fun close() {
        recording = false
        player.shutdownNow()
        streams.values.forEach { it.track.release() }
        streams.clear()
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
            .setBufferSizeInBytes(maxOf(size, FRAME_BYTES * TRACK_FRAMES))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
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
