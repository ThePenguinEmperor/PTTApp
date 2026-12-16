package com.penguin.ptt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Covers the VOICE, RESEND and VERSION bodies and the kept frames.
 * Run: ./gradlew testDebugUnitTest --tests "*VoiceFrameTest"
 */
class VoiceFrameTest {

    private val sound = ByteArray(VoiceFrame.SAMPLES) { it.toByte() }

    // region bodies
    @Test
    fun voiceReadsBack() {
        val read = VoiceFrame.readVoice(VoiceFrame.voice(65000, 65535, sound))!!
        assertEquals(65000, read.first)
        assertEquals(65535, read.number)
        assertArrayEquals(sound, read.sound)
        assertNull(VoiceFrame.readVoice(VoiceFrame.voice(1, 2, null))!!.sound)
        assertNull(VoiceFrame.readVoice(ByteArray(20)))
    }

    @Test
    fun resendIsOnlyForTheTalker() {
        val body = VoiceFrame.resend(-5, listOf(1, 65535))
        assertEquals(listOf(1, 65535), VoiceFrame.readResend(body, -5))
        assertEquals(emptyList<Int>(), VoiceFrame.readResend(body, 5))
    }

    @Test
    fun versionReadsBack() {
        assertEquals(1040, VoiceFrame.readNewest(VoiceFrame.version(1039, 1040)))
        assertEquals(0, VoiceFrame.readNewest(ByteArray(3)))
    }
    // endregion bodies

    // region outbox
    @Test
    fun outboxNumbersMessagesAndKeepsFrames() {
        val outbox = Outbox()
        outbox.add(sound)
        val second = outbox.add(sound)
        assertEquals(1, VoiceFrame.readVoice(second)!!.number)
        assertEquals(2, VoiceFrame.readVoice(outbox.finish()!!)!!.number)
        assertNull(outbox.finish())
        assertEquals(2, VoiceFrame.readVoice(outbox.add(sound))!!.first)
        assertEquals(1, outbox.again(listOf(1, 500)).size)
    }
    // endregion outbox
}
