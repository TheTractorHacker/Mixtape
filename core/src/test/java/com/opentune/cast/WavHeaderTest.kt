package com.opentune.cast

import org.junit.Assert.assertEquals
import org.junit.Test

class WavHeaderTest {
    private fun ByteArray.u32(at: Int) = (0..3).sumOf { ((this[at + it].toLong() and 0xFF) shl (8 * it)) }

    @Test fun describesCdAudioOfTheGivenLength() {
        val h = CastServer.wavHeader(1_764_000)
        assertEquals(44, h.size)
        assertEquals("RIFF", String(h, 0, 4))
        assertEquals("WAVE", String(h, 8, 4))
        assertEquals("data", String(h, 36, 4))
        assertEquals(44_100L, h.u32(24))
        assertEquals(176_400L, h.u32(28))
        assertEquals(1_764_000L, h.u32(40))
        assertEquals(1_764_036L, h.u32(4))
    }

    @Test fun unknownLengthIsAllOnes() {
        val h = CastServer.wavHeader(0xFFFFFFFFL)
        assertEquals(0xFFFFFFFFL, h.u32(40))
        assertEquals(0xFFFFFFFFL, h.u32(4))
    }
}
