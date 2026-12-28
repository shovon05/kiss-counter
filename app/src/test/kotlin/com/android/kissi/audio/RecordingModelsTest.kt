package com.android.kissi.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingModelsTest {

    @Test
    fun `formats durations cleanly`() {
        assertEquals("00:00", formatDuration(0L))
        assertEquals("00:42", formatDuration(42_500L))
        assertEquals("12:05", formatDuration((12 * 60 + 5) * 1000L))
        assertEquals("1:03:12", formatDuration((3600 + 3 * 60 + 12) * 1000L))
    }

    @Test
    fun `sanitizes unsafe export file names`() {
        assertEquals("My_Sweet_Clip", sanitizeExportBaseName("My / Sweet: Clip"))
        assertEquals("kiss_recording", sanitizeExportBaseName("...///   "))
    }
}
