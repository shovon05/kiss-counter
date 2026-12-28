package com.android.kissi.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream

class WavFileFormatTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `writes placeholder header and patches sizes accurately`() {
        val wav = tempFolder.newFile("sample.wav")
        val pcmBytes = ByteArray(48_000 * 2) // 1 second mono PCM-16 @ 48 kHz
        FileOutputStream(wav).use { out ->
            WavFileFormat.writePlaceholderHeader(out, 48_000, 1, 16)
            out.write(pcmBytes)
        }

        assertTrue(WavFileFormat.needsHeaderRepair(wav))
        val dataBytes = WavFileFormat.patchHeader(wav, 48_000, 1, 16)
        assertEquals(pcmBytes.size.toLong(), dataBytes)
        assertFalse(WavFileFormat.needsHeaderRepair(wav))

        val parsed = WavFileFormat.readFormat(wav)
        assertNotNull(parsed)
        assertEquals(48_000, parsed!!.sampleRateHz)
        assertEquals(1, parsed.channels)
        assertEquals(1_000L, parsed.durationMs)
    }

    @Test
    fun `recovers partial tmp wav and trims dangling odd byte`() {
        val part = tempFolder.newFile("crash.wav.tmp")
        val target = tempFolder.newFile("crash.wav")
        target.delete()

        FileOutputStream(part).use { out ->
            WavFileFormat.writePlaceholderHeader(out, 48_000, 1, 16)
            out.write(ByteArray(960 * 2 + 1)) // odd byte simulating mid-write crash
        }

        assertTrue(WavFileFormat.recoverPartialWav(part, target))
        assertFalse(part.exists())
        assertTrue(target.exists())
        assertEquals(44L + 960L * 2L, target.length())
        assertFalse(WavFileFormat.needsHeaderRepair(target))
    }
}
