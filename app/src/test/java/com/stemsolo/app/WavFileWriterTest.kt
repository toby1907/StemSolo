package com.stemsolo.app

import com.stemsolo.app.audio.WavFileWriter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class WavFileWriterTest {

    @Test
    fun writeAndReadStereo16BitWavRoundTripsCleanly() {
        val sampleRate = 44100
        val inputPcm = floatArrayOf(
            0.0f, 0.0f,
            0.5f, -0.5f,
            0.95f, -0.95f,
            1.2f, -1.5f // out-of-range values should clamp safely
        )

        val out = ByteArrayOutputStream()
        WavFileWriter.writeStereo16Bit(out, inputPcm, sampleRate)
        val bytes = out.toByteArray()

        // 44-byte WAV header + 8 samples * 2 bytes
        assertEquals(44 + inputPcm.size * 2, bytes.size)

        val decoded = WavFileWriter.read16Bit(ByteArrayInputStream(bytes))
        assertEquals(sampleRate, decoded.sampleRate)
        assertEquals(2, decoded.channels)
        assertEquals(inputPcm.size, decoded.pcm.size)

        assertEquals(0.0f, decoded.pcm[0], 1e-4f)
        assertEquals(0.5f, decoded.pcm[2], 1e-3f)
        assertEquals(-0.5f, decoded.pcm[3], 1e-3f)
        assertEquals(1.0f, decoded.pcm[6], 1e-3f)
        assertEquals(-1.0f, decoded.pcm[7], 1e-3f)
    }
}
