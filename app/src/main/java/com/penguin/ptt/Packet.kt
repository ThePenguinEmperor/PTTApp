package com.penguin.ptt

import java.nio.ByteBuffer

/**
 * One UDP datagram: a 7 byte header (magic, type, channel, sender id) and a body.
 * The body is the sender name for HELLO, mu-law for AUDIO, empty for BYE,
 * "key|channel name|sender name" for INVITE (local network only), and the sender name for PROBE,
 * which asks the receiver to answer with a HELLO, and for CALL, which rings everyone on the channel.
 * VoiceFrame describes the bodies of VERSION, VOICE and RESEND. AUDIO is the older 8 kHz voice without numbers.
 */
class Packet(val type: Int, val channel: Int, val sender: Int, val body: ByteArray = ByteArray(0)) {

    companion object {
        const val HELLO = 1
        const val AUDIO = 2
        const val BYE = 3
        const val INVITE = 4
        const val PROBE = 5
        const val CALL = 6
        const val VERSION = 7
        const val VOICE = 8
        const val RESEND = 9
        const val HEADER = 7
        private const val MAGIC: Byte = 0x50

        /** Reads a datagram; returns null when it is not one of ours. */
        fun decode(data: ByteArray, length: Int): Packet? {
            if (length < HEADER || data[0] != MAGIC) {
                return null
            }
            val buffer = ByteBuffer.wrap(data, 1, length - 1)
            val type = buffer.get().toInt()
            val channel = buffer.get().toInt()
            val sender = buffer.getInt()
            if (type !in HELLO..RESEND) {
                return null
            }
            return Packet(type, channel, sender, data.copyOfRange(HEADER, length))
        }
    }

    /** Writes the datagram bytes. */
    fun encode(): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER + body.size)
        buffer.put(MAGIC).put(type.toByte()).put(channel.toByte()).putInt(sender).put(body)
        return buffer.array()
    }
}
