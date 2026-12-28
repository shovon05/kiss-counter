package com.android.kissi.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WaveformMathTest {

    @Test
    fun `quiet phone speech level moves waveform visibly`() {
        val quiet = ShortArray(960) { i ->
            (sin(2.0 * PI * 440.0 * i / 48_000.0) * 900.0).toInt().toShort() // ~ -34 dBFS
        }
        val level = WaveformMath.computeBarLevel(quiet)
        assertTrue("Expected responsive bar for quiet audio, got $level", level > 0.25f)
    }

    @Test
    fun `loud audio sits higher than quiet audio`() {
        val quiet = ShortArray(960) { 600 }
        val loud = ShortArray(960) { 12_000 }
        assertTrue(WaveformMath.computeBarLevel(loud) > WaveformMath.computeBarLevel(quiet))
    }
}
