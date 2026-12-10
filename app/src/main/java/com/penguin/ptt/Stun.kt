package com.penguin.ptt

import java.nio.ByteBuffer
import kotlin.random.Random

/** Minimal STUN binding request and response parser, to learn the public UDP address. */
object Stun {

    const val HOST = "stun.l.google.com"
    const val PORT = 19302
    private const val COOKIE = 0x2112A442
    private const val XOR_MAPPED = 0x0020
    private const val MAPPED = 0x0001

    // region codec
    /** Builds a 20 byte binding request. */
    fun request(): ByteArray {
        val buffer = ByteBuffer.allocate(20)
        buffer.putShort(1).putShort(0).putInt(COOKIE).put(Random.nextBytes(12))
        return buffer.array()
    }

    /** True when the datagram is a STUN binding success response. */
    fun isResponse(data: ByteArray, length: Int): Boolean {
        return length >= 20 && data[0].toInt() == 1 && data[1].toInt() == 1
    }

    /** Returns the public IPv4 address as "ip port", or null when the response has none. */
    fun parse(data: ByteArray, length: Int): String? {
        val buffer = ByteBuffer.wrap(data, 0, length)
        buffer.position(20)
        while (buffer.remaining() >= 4) {
            val type = buffer.getShort().toInt() and 0xFFFF
            val size = buffer.getShort().toInt() and 0xFFFF
            if (size > buffer.remaining()) {
                return null
            }
            val start = buffer.position()
            if ((type == XOR_MAPPED || type == MAPPED) && size >= 8 && data[start + 1].toInt() == 1) {
                val xor = type == XOR_MAPPED
                val port = (buffer.getShort(start + 2).toInt() xor (if (xor) COOKIE ushr 16 else 0)) and 0xFFFF
                val ip = buffer.getInt(start + 4) xor (if (xor) COOKIE else 0)
                return "${ip ushr 24 and 255}.${ip ushr 16 and 255}.${ip ushr 8 and 255}.${ip and 255} $port"
            }
            buffer.position(start + ((size + 3) and 3.inv()))
        }
        return null
    }
    // endregion codec
}
