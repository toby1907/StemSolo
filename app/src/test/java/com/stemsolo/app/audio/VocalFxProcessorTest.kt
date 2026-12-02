package com.stemsolo.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class VocalFxProcessorTest {

    @Test
    fun rawPreset_bypassesCleanly() {
        val fx = VocalFxProcessor(44100)
        fx.configure(VocalFxSettings.fromPreset(VocalFxPreset.RAW))
        fx.processSample(0.42f, -0.31f)
        assertEquals(0.42f, fx.outL, 1e-6f)
        assertEquals(-0.31f, fx.outR, 1e-6f)
        assertEquals(1.0f, fx.backingDuckGain, 1e-6f)
    }

    @Test
    fun studioPop_createsStereoReverbTailAndMixGluePocket() {
        val sr = 44100
        val fx = VocalFxProcessor(sr)
        fx.configure(VocalFxSettings.fromPreset(VocalFxPreset.STUDIO_POP, mixGlueEnabled = true))

        var minDuck = 1f
        var stereoDiffSum = 0.0

        // Feed 0.4s of 440 Hz vocal tone (mono input L == R)
        val activeFrames = (sr * 0.4).toInt()
        for (i in 0 until activeFrames) {
            val sample = (0.35 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
            fx.processSample(sample, sample)
            assertFalse(fx.outL.isNaN() || fx.outR.isNaN())
            assertTrue(abs(fx.outL) <= 1.5f && abs(fx.outR) <= 1.5f)
            if (fx.backingDuckGain < minDuck) minDuck = fx.backingDuckGain
            stereoDiffSum += abs(fx.outL - fx.outR)
        }

        // Mix Glue should carve a gentle pocket (< 0.94) while singing
        assertTrue("Expected Mix Glue ducking < 0.94, got $minDuck", minDuck < 0.94f && minDuck >= 0.78f)
        // True stereo reverb should turn mono input into wide stereo output
        assertTrue("Expected stereo spread from reverb, got diff sum $stereoDiffSum", stereoDiffSum > 10.0)

        // Feed 0.3s of silence and verify smooth reverb tail rings out instead of abrupt silence
        var tailEnergy = 0.0
        val tailFrames = (sr * 0.3).toInt()
        for (i in 0 until tailFrames) {
            fx.processSample(0f, 0f)
            assertFalse(fx.outL.isNaN() || fx.outR.isNaN())
            tailEnergy += (fx.outL * fx.outL + fx.outR * fx.outR)
        }
        assertTrue("Expected audible reverb tail energy after input stops, got $tailEnergy", tailEnergy > 0.01)

        // After 1.0s more silence, Mix Glue ducking should recover back near 1.0
        for (i in 0 until sr) {
            fx.processSample(0f, 0f)
        }
        assertTrue("Expected Mix Glue to release back near 1.0, got ${fx.backingDuckGain}", fx.backingDuckGain > 0.98f)
    }

    @Test
    fun highPassFilter_attenuatesSubRumbleWhileKeepingVocalMidrange() {
        val sr = 44100
        val fxLow = VocalFxProcessor(sr).apply {
            configure(VocalFxSettings.fromPreset(VocalFxPreset.STUDIO_POP).copy(reverbMix = 0f, compression = 0f))
        }
        val fxMid = VocalFxProcessor(sr).apply {
            configure(VocalFxSettings.fromPreset(VocalFxPreset.STUDIO_POP).copy(reverbMix = 0f, compression = 0f))
        }

        var lowSq = 0.0
        var midSq = 0.0
        val frames = sr / 2
        for (i in 0 until frames) {
            val sLow = (0.3 * sin(2.0 * PI * 35.0 * i / sr)).toFloat()
            val sMid = (0.3 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat()
            fxLow.processSample(sLow, sLow)
            fxMid.processSample(sMid, sMid)
            if (i > sr / 10) {
                lowSq += fxLow.outL * fxLow.outL
                midSq += fxMid.outL * fxMid.outL
            }
        }
        val rmsLow = sqrt(lowSq / (frames - sr / 10))
        val rmsMid = sqrt(midSq / (frames - sr / 10))
        assertTrue("Expected 35 Hz rumble ($rmsLow) to be much quieter than 1 kHz vocal ($rmsMid)", rmsLow < rmsMid * 0.25)
    }

    @Test
    fun exporter_appliesStudioVocalFxAndReverbTail() {
        val tempDir = Files.createTempDirectory("stemsolo_fx_export_test").toFile()
        try {
            val sr = 44100
            val totalFrames = sr // 1 second song
            val backingFile = File(tempDir, "backing.pcm")
            val vocalFile = File(tempDir, "vocal.pcm")
            val outPcmFile = File(tempDir, "studio_cover.pcm")

            // Silent backing so we can measure exported vocal + reverb tail directly
            PcmFileIo.writeFloatArrayToFile(backingFile, FloatArray(totalFrames * 2))

            // 0.25s mono 440 Hz vocal take starting at frame 0
            val takeFrames = sr / 4
            val vocalFloats = FloatArray(takeFrames * 2)
            for (i in 0 until takeFrames) {
                val s = (0.4 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
                vocalFloats[i * 2] = s
                vocalFloats[i * 2 + 1] = s
            }
            PcmFileIo.writeFloatArrayToFile(vocalFile, vocalFloats)

            val overdub = VocalOverdubInput(
                pcmFile = vocalFile,
                startFrame = 0,
                latencyOffsetFrames = 0,
                gain = 1.0f,
                fxSettings = VocalFxSettings.fromPreset(VocalFxPreset.STUDIO_POP)
            )

            val written = AudioExporter.mixToPcm16File(
                stemsWithGains = listOf(backingFile to 1.0f),
                frameCount = totalFrames,
                outputPcmFile = outPcmFile,
                vocalOverdub = overdub,
                sampleRate = sr
            )
            assertEquals(totalFrames, written)

            val mixed = PcmFileIo.readFileToFloatArray(outPcmFile)
            // After take ends (between 0.30s and 0.45s), reverb tail should still be present!
            var tailSumSq = 0.0
            for (f in (sr * 0.30).toInt() until (sr * 0.45).toInt()) {
                val l = mixed[f * 2]
                val r = mixed[f * 2 + 1]
                tailSumSq += (l * l + r * r)
            }
            assertTrue("Expected exported Studio Pop reverb tail energy > 0.005, got $tailSumSq", tailSumSq > 0.005)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun deEsser_tamesHarsh6800HzSibilanceWhilePreservingMidrange() {
        val sr = 44100
        val base = VocalFxSettings.fromPreset(VocalFxPreset.STUDIO_POP).copy(
            reverbMix = 0f,
            compression = 0f,
            doubler = 0f,
            clarity = 0f,
            deEsser = 0f
        )
        val fxOff = VocalFxProcessor(sr).apply { configure(base) }
        val fxOn = VocalFxProcessor(sr).apply { configure(base.copy(deEsser = 1.0f)) }

        var sibOffSq = 0.0
        var sibOnSq = 0.0
        val frames = sr / 3
        for (i in 0 until frames) {
            val s = (0.35 * sin(2.0 * PI * 6800.0 * i / sr)).toFloat()
            fxOff.processSample(s, s)
            fxOn.processSample(s, s)
            if (i > sr / 12) {
                sibOffSq += fxOff.outL * fxOff.outL
                sibOnSq += fxOn.outL * fxOn.outL
            }
        }
        assertTrue(
            "Expected De-Esser to reduce harsh 6.8 kHz sibilance ($sibOnSq < $sibOffSq)",
            sibOnSq < sibOffSq * 0.65
        )
    }

    @Test
    fun stereoDoubler_widensMonoVocalWithZeroReverb() {
        val sr = 44100
        val settings = VocalFxSettings.fromPreset(VocalFxPreset.STUDIO_POP).copy(
            reverbMix = 0f,
            compression = 0f,
            deEsser = 0f,
            doubler = 0.8f
        )
        val fx = VocalFxProcessor(sr).apply { configure(settings) }
        var diffSum = 0.0
        val frames = sr / 2
        for (i in 0 until frames) {
            val s = (0.35 * sin(2.0 * PI * 330.0 * i / sr)).toFloat()
            fx.processSample(s, s)
            if (i > sr / 10) {
                diffSum += abs(fx.outL - fx.outR)
            }
        }
        assertTrue("Expected stereo doubler to create L/R width, got diffSum=$diffSum", diffSum > 50.0)
    }
}
