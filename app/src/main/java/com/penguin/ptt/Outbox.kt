package com.penguin.ptt

/** Numbers this phone's voice frames and keeps the last few seconds, to send lost ones again. */
class Outbox {

    companion object {
        const val KEEP = 150
    }

    private val sent = LinkedHashMap<Int, ByteArray>()
    private var next = 0
    private var first = -1

    // region numbering
    /** The VOICE body for the next frame; the first one after finish() starts a message. */
    @Synchronized
    fun add(sound: ByteArray): ByteArray {
        if (first < 0) {
            first = next
        }
        val body = VoiceFrame.voice(first, next, sound)
        sent[next] = body
        sent.remove((next - KEEP) and 0xFFFF)
        next = (next + 1) and 0xFFFF
        return body
    }

    /** The body that ends the message, or null when none is open. */
    @Synchronized
    fun finish(): ByteArray? {
        if (first < 0) {
            return null
        }
        val body = VoiceFrame.voice(first, next, null)
        first = -1
        return body
    }

    /** The bodies of these frames that are still kept. */
    @Synchronized
    fun again(numbers: List<Int>): List<ByteArray> {
        return numbers.mapNotNull { sent[it] }
    }
    // endregion numbering
}
