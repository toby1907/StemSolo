package com.stemsolo.app

import com.stemsolo.app.audio.AudioExporter
import com.stemsolo.app.audio.ExportFormat
import com.stemsolo.app.audio.PcmFileIo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AudioExporterTest {

    @Test
    fun exportFormatSizeEstimateShowsM4aMuchSmallerThanWav() {
        val durationMs = 240_000L // 4 minutes
        val sampleRate = 44100
        val m4aBytes = ExportFormat.M4A.estimateBytes(durationMs, sampleRate)
        val wavBytes = ExportFormat.WAV.estimateBytes(durationMs, sampleRate)

        assertTrue("M4A (~5.7 MB) should be at least 6x smaller than WAV (~42 MB)", wavBytes > m4aBytes * 6)
    }

    @Test
    fun mixToPcm16FileCombinesMultipleStemsWithGainsAndSafeClamping() {
        val dir = File(System.getProperty("java.io.tmpdir"), "stemsolo_exp_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        try {
            val fDrums = File(dir, "drums.pcm").also {
                PcmFileIo.writeFloatArrayToFile(it, floatArrayOf(0.4f, -0.4f, 0.8f, 0.8f))
            }
            val fBass = File(dir, "bass.pcm").also {
                PcmFileIo.writeFloatArrayToFile(it, floatArrayOf(0.5f, 0.2f, 0.6f, 0.6f))
            }
            val fVocals = File(dir, "vocals.pcm").also {
                PcmFileIo.writeFloatArrayToFile(it, floatArrayOf(0.9f, 0.9f, -0.9f, -0.9f))
            }
            val outPcm = File(dir, "mixed.pcm")

            // Drums 100%, Bass 50%, Vocals muted (0%)
            val writtenFrames = AudioExporter.mixToPcm16File(
                stemsWithGains = listOf(fDrums to 1.0f, fBass to 0.5f, fVocals to 0.0f),
                frameCount = 2,
                outputPcmFile = outPcm
            )
            assertEquals(2, writtenFrames)

            val mixed = PcmFileIo.readFileToFloatArray(outPcm)
            assertEquals(4, mixed.size)
            // Frame 0: L = 0.4 + 0.25 = 0.65, R = -0.4 + 0.1 = -0.30
            assertEquals(0.65f, mixed[0], 1e-2f)
            assertEquals(-0.30f, mixed[1], 1e-2f)
            // Frame 1: L = 0.8 + 0.3 = 1.1 -> safely clamped to 1.0
            assertEquals(1.0f, mixed[2], 1e-2f)
            assertEquals(1.0f, mixed[3], 1e-2f)
        } finally {
            dir.deleteRecursively()
        }
    }
}
