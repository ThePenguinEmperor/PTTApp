package com.penguin.ptt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the mu-law codec: known code points, sign handling and round trip error.
 * Run: ./gradlew testDebugUnitTest --tests "*UlawTest"
 */
class UlawTest {

    // region cases
    @Test
    fun knownCodePoints() {
        assertEquals(0xFF, Ulaw.encodeSample(0))
        assertEquals(0x80, Ulaw.encodeSample(32767))
        assertEquals(0x00, Ulaw.encodeSample(-32768))
        assertEquals(0, Ulaw.decodeSample(0xFF))
    }

    @Test
    fun roundTripStaysClose() {
        for (sample in -32000..32000 step 97) {
            val back = Ulaw.decodeSample(Ulaw.encodeSample(sample))
            val allowed = maxOf(16, Math.abs(sample) / 16)
            assertTrue("sample $sample came back $back", Math.abs(back - sample) <= allowed)
        }
    }

    @Test
    fun byteArraysHalveAndRestoreLength() {
        val pcm = byteArrayOf(0x10, 0x20, -1, -1, 0, 0x40)
        val encoded = Ulaw.encode(pcm)
        assertEquals(3, encoded.size)
        assertEquals(6, Ulaw.decode(encoded).size)
    }
    // endregion cases
}
