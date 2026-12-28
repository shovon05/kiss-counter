package com.android.kissi.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrophoneProbeTest {

    @Test
    fun `detects duplicated mono-in-stereo channels as not distinct`() {
        val duplicated = ShortArray(200) { i -> ((i / 2) * 100).toShort() }
        assertFalse(MicrophoneProbe.areChannelsDistinct(duplicated))
    }

    @Test
    fun `detects genuinely different stereo channels`() {
        val stereo = ShortArray(200) { i ->
            if (i % 2 == 0) 2000 else -1000
        }
        assertTrue(MicrophoneProbe.areChannelsDistinct(stereo))
    }
}
