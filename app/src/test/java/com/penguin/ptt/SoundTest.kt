package com.penguin.ptt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers loudness measuring, boosting and the two sample rates.
 * Run: ./gradlew testDebugUnitTest --tests "*SoundTest"
 */
class SoundTest {

    private fun pcm(value: Int): ByteArray {
        return byteArrayOf(value.toByte(), (value shr 8).toByte())
    }

    private fun value(pcm: ByteArray): Int {
        return (pcm[0].toInt() and 0xFF) or (pcm[1].toInt() shl 8)
    }

    // region loudness
    @Test
    fun levelRunsFromSilenceToFull() {
        assertEquals(0, Sound.level(pcm(0)))
        assertEquals(100, Sound.level(pcm(32767)))
        assertEquals(100, Sound.level(pcm(-32768)))
        assertTrue(Sound.level(pcm(3000)) in 50..70)
    }

    @Test
    fun boostDoublesQuietSound() {
        assertEquals(2000, value(Sound.boost(pcm(1000))))
        assertEquals(-2000, value(Sound.boost(pcm(-1000))))
    }

    @Test
    fun boostNeverFlipsTheSign() {
        assertTrue(value(Sound.boost(pcm(32767))) in 32000..32767)
        assertTrue(value(Sound.boost(pcm(-32768))) in -32768..-32000)
    }
    // endregion loudness

    // region rates
    @Test
    fun halvingUndoesDoubling() {
        val steady = pcm(1000) + pcm(1000) + pcm(1000)
        assertEquals(steady.size * 2, Sound.double(steady).size)
        assertArrayEquals(steady, Sound.halve(Sound.double(steady)))
    }
    // endregion rates
}
