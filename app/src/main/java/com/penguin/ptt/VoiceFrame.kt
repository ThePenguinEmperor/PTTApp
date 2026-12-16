package com.penguin.ptt

import java.nio.ByteBuffer

/**
 * Bodies of the numbered voice packets.
 * VOICE: 16 bit number of the message's first frame, 16 bit number of this one, then 40 ms of 16 kHz mu-law; no sound marks the end.
 * RESEND: the id of the member who talked, then the 16 bit numbers to send again.
 * VERSION: the sender's build, then the newest build it knows of.
 */
object VoiceFrame {

    const val SAMPLES = 640
    const val HEADER = 4

    /** A decoded VOICE body; sound is null at the end of a message. */
    class Voice(val first: Int, val number: Int, val sound: ByteArray?)

    // region bodies
    /** Writes a VOICE body. */
    fun voice(first: Int, number: Int, sound: ByteArray?): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER + (sound?.size ?: 0))
        buffer.putShort(first.toShort()).putShort(number.toShort())
        if (sound != null) {
            buffer.put(sound)
        }
        return buffer.array()
    }

    /** Reads a VOICE body; null when its size is wrong. */
    fun readVoice(body: ByteArray): Voice? {
        if (body.size != HEADER && body.size != HEADER + SAMPLES) {
            return null
        }
        val buffer = ByteBuffer.wrap(body)
        val first = buffer.short.toInt() and 0xFFFF
        val number = buffer.short.toInt() and 0xFFFF
        return Voice(first, number, if (body.size == HEADER) null else body.copyOfRange(HEADER, body.size))
    }

    /** Writes a RESEND body. */
    fun resend(talker: Int, numbers: List<Int>): ByteArray {
        val buffer = ByteBuffer.allocate(4 + numbers.size * 2)
        buffer.putInt(talker)
        numbers.forEach { buffer.putShort(it.toShort()) }
        return buffer.array()
    }

    /** Reads the numbers of a RESEND body meant for me; empty when it is for another member. */
    fun readResend(body: ByteArray, me: Int): List<Int> {
        if (body.size < 4 || ByteBuffer.wrap(body).int != me) {
            return emptyList()
        }
        val numbers = ByteBuffer.wrap(body, 4, body.size - 4).asShortBuffer()
        return (0 until numbers.remaining()).map { numbers.get(it).toInt() and 0xFFFF }
    }

    /** Writes a VERSION body. */
    fun version(own: Int, newest: Int): ByteArray {
        val buffer = ByteBuffer.allocate(8)
        return buffer.putInt(own).putInt(newest).array()
    }

    /** The newest build named in a VERSION body, or 0. */
    fun readNewest(body: ByteArray): Int {
        return if (body.size < 8) 0 else ByteBuffer.wrap(body).getInt(4)
    }
    // endregion bodies
}
