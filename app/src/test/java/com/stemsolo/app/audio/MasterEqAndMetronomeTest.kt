package com.stemsolo.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class MasterEqAndMetronomeTest {

    @Test
    fun masterEq_flatPassesThroughAndBassBoostAmplifiesLowFrequencies() {
        val sr = 44100
        val eqFlat = MasterEqProcessor(sr)
        eqFlat.processSample(0.31f, -0.27f)
        assertEquals(0.31f, eqFlat.outL, 1e-6f)
        assertEquals(-0.27f, eqFlat.outR, 1e-6f)

        val eqBass = MasterEqProcessor(sr).apply {
            configure(MasterEqSettings(bassDb = 6.0f, midDb = 0f, trebleDb = 0f, preset = null))
        }
        val eqBassMidCheck = MasterEqProcessor(sr).apply {
            configure(MasterEqSettings(bassDb = 6.0f, midDb = 0f, trebleDb = 0f, preset = null))
        }

        var lowOutSq = 0.0
        var lowInSq = 0.0
        var midOutSq = 0.0
        var midInSq = 0.0
        val frames = sr / 2
        for (i in 0 until frames) {
            val sLow = (0.25 * sin(2.0 * PI * 70.0 * i / sr)).toFloat()
            val sMid = (0.25 * sin(2.0 * PI * 2000.0 * i / sr)).toFloat()
            eqBass.processSample(sLow, sLow)
            eqBassMidCheck.processSample(sMid, sMid)
            if (i > sr / 8) {
                lowInSq += sLow * sLow
                lowOutSq += eqBass.outL * eqBass.outL
                midInSq += sMid * sMid
                midOutSq += eqBassMidCheck.outL * eqBassMidCheck.outL
            }
        }
        val lowGain = sqrt(lowOutSq / lowInSq)
        val midGain = sqrt(midOutSq / midInSq)
        assertTrue("Expected +6 dB low shelf to boost 70 Hz (~1.8x), got $lowGain", lowGain > 1.5)
        assertTrue("Expected 2 kHz midrange to stay near unity (~1.0x), got $midGain", midGain in 0.9..1.15)
    }

    @Test
    fun exporter_appliesMasterEqToExportedMix() {
        val tempDir = Files.createTempDirectory("stemsolo_eq_export_test").toFile()
        try {
            val sr = 44100
            val frames = sr / 2
            val stemFile = File(tempDir, "stem.pcm")
            val flatOut = File(tempDir, "flat.pcm")
            val boostedOut = File(tempDir, "boosted.pcm")

            val src = FloatArray(frames * 2)
            for (i in 0 until frames) {
                val s = (0.25 * sin(2.0 * PI * 80.0 * i / sr)).toFloat()
                src[i * 2] = s
                src[i * 2 + 1] = s
            }
            PcmFileIo.writeFloatArrayToFile(stemFile, src)

            AudioExporter.mixToPcm16File(
                stemsWithGains = listOf(stemFile to 1.0f),
                frameCount = frames,
                outputPcmFile = flatOut,
                sampleRate = sr,
                masterEq = MasterEqSettings.fromPreset(MasterEqPreset.FLAT)
            )
            AudioExporter.mixToPcm16File(
                stemsWithGains = listOf(stemFile to 1.0f),
                frameCount = frames,
                outputPcmFile = boostedOut,
                sampleRate = sr,
                masterEq = MasterEqSettings.fromPreset(MasterEqPreset.BASS_BOOST)
            )

            val flatPcm = PcmFileIo.readFileToFloatArray(flatOut)
            val boostPcm = PcmFileIo.readFileToFloatArray(boostedOut)
            var flatEnergy = 0.0
            var boostEnergy = 0.0
            for (i in (frames / 4) * 2 until frames * 2) {
                flatEnergy += flatPcm[i] * flatPcm[i]
                boostEnergy += boostPcm[i] * boostPcm[i]
            }
            assertTrue(
                "Expected Bass Boost export energy ($boostEnergy) > Flat ($flatEnergy)",
                boostEnergy > flatEnergy * 1.8
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun metronomeMath_tapTempoAndClickSynthBehaveAccurately() {
        assertEquals(22050, MetronomeMath.framesPerBeat(bpm = 120, sampleRate = 44100))
        assertEquals(500L, MetronomeMath.beatIntervalMs(120))

        // Tap tempo at 120 BPM (500 ms apart)
        val (h1, bpm1) = MetronomeMath.recordTap(emptyList(), 1000L)
        assertNull(bpm1)
        val (h2, bpm2) = MetronomeMath.recordTap(h1, 1500L)
        assertEquals(120, bpm2)
        val (h3, bpm3) = MetronomeMath.recordTap(h2, 2000L)
        assertEquals(120, bpm3)
        // Pause > 2.5s resets tap history
        val (h4, bpm4) = MetronomeMath.recordTap(h3, 6000L)
        assertNull(bpm4)
        assertEquals(1, h4.size)

        val accent = MetronomeMath.generateClickPcm16(44100, accent = true)
        val normal = MetronomeMath.generateClickPcm16(44100, accent = false)
        val maxAccent = accent.maxOf { abs(it.toInt()) }
        val maxNormal = normal.maxOf { abs(it.toInt()) }
        assertTrue("Accent click ($maxAccent) should be louder than normal click ($maxNormal)", maxAccent > maxNormal)

        // Early frames on Beat 1 produce a clear audible click; mid-beat frames are silent
        val peakNearBeat = (0 until 200).maxOf { f ->
            abs(MetronomeMath.clickSampleAtFrame(f, 120, 44100, accent, normal))
        }
        val offBeatSample = MetronomeMath.clickSampleAtFrame(11000, 120, 44100, accent, normal)
        assertTrue("Expected audible click near beat 1, got $peakNearBeat", peakNearBeat > 0.25f)
        assertEquals(0f, offBeatSample, 1e-6f)
    }
}
