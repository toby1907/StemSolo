package com.stemsolo.app

import com.stemsolo.app.audio.DecodedAudio
import com.stemsolo.app.audio.PcmFileIo
import com.stemsolo.app.ml.SpectralVocalCancellerEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class SpectralVocalCancellerTest {

    @Test
    fun suppressesCenterVocalsWhilePreservingBassAndStereoInstruments() = runBlocking {
        val sampleRate = 44100
        val frames = sampleRate // 1 second
        val stereo = FloatArray(frames * 2)

        // Mix:
        // - Center-panned vocal at 1000 Hz (equal L & R)
        // - Side-panned guitar/synth: 440 Hz hard left, 660 Hz hard right
        // - Center-panned sub-bass at 80 Hz (should be preserved in instrumental!)
        for (f in 0 until frames) {
            val t = f.toDouble() / sampleRate
            val vocal = 0.40 * sin(2.0 * PI * 1000.0 * t)
            val bass = 0.30 * sin(2.0 * PI * 80.0 * t)
            val leftGuitar = 0.25 * sin(2.0 * PI * 440.0 * t)
            val rightSynth = 0.25 * sin(2.0 * PI * 660.0 * t)

            stereo[f * 2] = (vocal + bass + leftGuitar).toFloat()
            stereo[f * 2 + 1] = (vocal + bass + rightSynth).toFloat()
        }

        val tempDir = File(System.getProperty("java.io.tmpdir"), "stemsolo_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val inputFile = File(tempDir, "mix.pcm")
        try {
            PcmFileIo.writeFloatArrayToFile(inputFile, stereo)

            val audio = DecodedAudio(
                title = "Synthetic Mix",
                sampleRate = sampleRate,
                originalChannels = 2,
                pcmFile = inputFile,
                frameCount = frames,
                durationMs = 1000L
            )

            val engine = SpectralVocalCancellerEngine()
            val stems = engine.separate(audio)

            assertEquals(frames, stems.frameCount)
            val instrumentalPcm = PcmFileIo.readFileToFloatArray(stems.instrumentalFile)
            val vocalsPcm = PcmFileIo.readFileToFloatArray(stems.vocalsFile)
            assertEquals(stereo.size, instrumentalPcm.size)
            assertEquals(stereo.size, vocalsPcm.size)

            // Verify complementarity in the steady interior region: inst + vocals ≈ original
            val startCheck = 4096
            val endCheck = frames - 4096
            var maxReconError = 0f
            for (f in startCheck until endCheck) {
                val idx = f * 2
                val errL = abs((instrumentalPcm[idx] + vocalsPcm[idx]) - stereo[idx])
                val errR = abs((instrumentalPcm[idx + 1] + vocalsPcm[idx + 1]) - stereo[idx + 1])
                if (errL > maxReconError) maxReconError = errL
                if (errR > maxReconError) maxReconError = errR
            }
            assertTrue("Instrumental + Vocals should reconstruct original (err=$maxReconError)", maxReconError < 0.01f)

            // Measure 1000 Hz vocal amplitude in instrumental vs vocals
            val instVocalAmp = measureFreqAmp(instrumentalPcm, sampleRate, 1000.0, startCheck, endCheck, channel = 0)
            val voxVocalAmp = measureFreqAmp(vocalsPcm, sampleRate, 1000.0, startCheck, endCheck, channel = 0)
            assertTrue(
                "1 kHz center vocal should be strongly attenuated in instrumental (inst=$instVocalAmp, vox=$voxVocalAmp)",
                instVocalAmp < voxVocalAmp * 0.15
            )

            // Measure 80 Hz center bass amplitude — must remain in instrumental!
            val instBassAmp = measureFreqAmp(instrumentalPcm, sampleRate, 80.0, startCheck, endCheck, channel = 0)
            val voxBassAmp = measureFreqAmp(vocalsPcm, sampleRate, 80.0, startCheck, endCheck, channel = 0)
            assertTrue(
                "80 Hz bass must stay in instrumental (inst=$instBassAmp, vox=$voxBassAmp)",
                instBassAmp > 0.25 && voxBassAmp < 0.02
            )

            // Measure 440 Hz left-panned instrument — must stay in instrumental!
            val instLeftGuitarAmp = measureFreqAmp(instrumentalPcm, sampleRate, 440.0, startCheck, endCheck, channel = 0)
            assertTrue(
                "Left-panned 440 Hz instrument must be preserved (amp=$instLeftGuitarAmp)",
                instLeftGuitarAmp > 0.18
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun measureFreqAmp(
        stereoPcm: FloatArray,
        sampleRate: Int,
        freqHz: Double,
        startFrame: Int,
        endFrame: Int,
        channel: Int
    ): Double {
        var cosSum = 0.0
        var sinSum = 0.0
        val count = endFrame - startFrame
        for (f in startFrame until endFrame) {
            val sample = stereoPcm[f * 2 + channel].toDouble()
            val angle = 2.0 * PI * freqHz * f / sampleRate
            cosSum += sample * kotlin.math.cos(angle)
            sinSum += sample * sin(angle)
        }
        return (2.0 / count) * sqrt(cosSum * cosSum + sinSum * sinSum)
    }
}
