package com.penguin.ptt

/** G.711 mu-law codec: halves 16 bit PCM to 8 bits per sample. */
object Ulaw {

    private const val BIAS = 0x84
    private const val CLIP = 32635

    // region codec
    /** Encodes little endian 16 bit PCM bytes to mu-law, one byte per sample. */
    fun encode(pcm: ByteArray): ByteArray {
        val out = ByteArray(pcm.size / 2)
        for (i in out.indices) {
            val sample = (pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)
            out[i] = encodeSample(sample).toByte()
        }
        return out
    }

    /** Decodes mu-law bytes to little endian 16 bit PCM. */
    fun decode(ulaw: ByteArray): ByteArray {
        val out = ByteArray(ulaw.size * 2)
        for (i in ulaw.indices) {
            val sample = decodeSample(ulaw[i].toInt() and 0xFF)
            out[2 * i] = sample.toByte()
            out[2 * i + 1] = (sample shr 8).toByte()
        }
        return out
    }

    /** Encodes one signed 16 bit sample. */
    fun encodeSample(value: Int): Int {
        val sign = if (value < 0) 0x80 else 0
        val magnitude = minOf(if (value < 0) -value else value, CLIP) + BIAS
        var exponent = 7
        while (exponent > 0 && magnitude and (0x4000 shr (7 - exponent)) == 0) {
            exponent--
        }
        val mantissa = (magnitude shr (exponent + 3)) and 0x0F
        return (sign or (exponent shl 4) or mantissa).inv() and 0xFF
    }

    /** Decodes one mu-law byte to a signed 16 bit sample. */
    fun decodeSample(code: Int): Int {
        val value = code.inv() and 0xFF
        val exponent = (value shr 4) and 7
        val magnitude = (((value and 0x0F) shl 3) + BIAS shl exponent) - BIAS
        return if (value and 0x80 != 0) -magnitude else magnitude
    }
    // endregion codec
}
