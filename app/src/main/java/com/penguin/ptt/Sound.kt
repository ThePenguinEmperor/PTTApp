package com.penguin.ptt

import kotlin.math.abs
import kotlin.math.log10

/** Measures and changes the loudness of little endian 16 bit PCM. */
object Sound {

    private const val KNEE = 12000
    private const val TOP = 32767
    private const val FLOOR_DB = -50.0

    // region loudness
    /** Loudest moment from 0 (silence, -50 dB and below) to 100 (full scale). */
    fun level(pcm: ByteArray): Int {
        val peak = (0 until pcm.size / 2).maxOfOrNull { abs(sample(pcm, it)) } ?: 0
        val db = 20 * log10(maxOf(peak, 1) / TOP.toDouble())
        return ((db - FLOOR_DB) * 100 / -FLOOR_DB).toInt().coerceIn(0, 100)
    }

    /** Twice as loud; loud parts are squeezed below full scale instead of cut. */
    fun boost(pcm: ByteArray): ByteArray {
        val out = ByteArray(pcm.size)
        for (i in 0 until pcm.size / 2) {
            val value = sample(pcm, i)
            val size = abs(value)
            val louder = if (size <= KNEE) size * 2 else KNEE * 2 + (size - KNEE) * (TOP - KNEE * 2) / (TOP + 1 - KNEE)
            val result = if (value < 0) -louder else louder
            out[2 * i] = result.toByte()
            out[2 * i + 1] = (result shr 8).toByte()
        }
        return out
    }

    /** Half the sample rate, for apps that know only 8 kHz. */
    fun halve(pcm: ByteArray): ByteArray {
        val out = ByteArray(pcm.size / 2)
        for (i in 0 until pcm.size / 4) {
            val mean = (sample(pcm, 2 * i) + sample(pcm, 2 * i + 1)) / 2
            out[2 * i] = mean.toByte()
            out[2 * i + 1] = (mean shr 8).toByte()
        }
        return out
    }

    /** Twice the sample rate, for sound from such apps. */
    fun double(pcm: ByteArray): ByteArray {
        val out = ByteArray(pcm.size * 2)
        val count = pcm.size / 2
        for (i in 0 until count) {
            val value = sample(pcm, i)
            val between = (value + sample(pcm, minOf(i + 1, count - 1))) / 2
            out[4 * i] = value.toByte()
            out[4 * i + 1] = (value shr 8).toByte()
            out[4 * i + 2] = between.toByte()
            out[4 * i + 3] = (between shr 8).toByte()
        }
        return out
    }

    private fun sample(pcm: ByteArray, index: Int): Int {
        return (pcm[2 * index].toInt() and 0xFF) or (pcm[2 * index + 1].toInt() shl 8)
    }
    // endregion loudness
}
