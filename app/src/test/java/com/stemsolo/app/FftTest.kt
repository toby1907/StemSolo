package com.stemsolo.app

import com.stemsolo.app.ml.Fft
import com.stemsolo.app.ml.FftPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class FftTest {

    @Test
    fun fftAndInverseRoundTripMatchesOriginalSignal() {
        val n = 1024
        val original = DoubleArray(n) { i ->
            0.6 * sin(2.0 * PI * 12 * i / n) + 0.35 * sin(2.0 * PI * 47 * i / n)
        }
        val real = original.copyOf()
        val imag = DoubleArray(n)

        Fft.transform(real, imag, inverse = false)
        Fft.transform(real, imag, inverse = true)

        for (i in 0 until n) {
            assertEquals("Mismatch at sample $i", original[i], real[i], 1e-9)
            assertEquals("Residual imaginary component at $i", 0.0, imag[i], 1e-9)
        }
    }

    @Test
    fun fftDetectsExpectedPeakFrequencyBin() {
        val n = 2048
        val targetBin = 46
        val real = DoubleArray(n) { i -> sin(2.0 * PI * targetBin * i / n) }
        val imag = DoubleArray(n)

        Fft.transform(real, imag, inverse = false)

        var peakBin = 0
        var peakMag = 0.0
        for (k in 0..(n / 2)) {
            val mag = hypot(real[k], imag[k])
            if (mag > peakMag) {
                peakMag = mag
                peakBin = k
            }
        }
        assertEquals(targetBin, peakBin)
        assertTrue("Expected strong peak magnitude", abs(peakMag - n / 2.0) < 1e-6)
    }

    @Test
    fun packedStereoForwardMatchesIndependentDoubleFft() {
        val n = 4096
        val plan = FftPlan(n)

        val leftOrig = FloatArray(n) { i ->
            (0.5 * sin(2.0 * PI * 17 * i / n) + 0.3 * cos(2.0 * PI * 123 * i / n)).toFloat()
        }
        val rightOrig = FloatArray(n) { i ->
            (0.4 * cos(2.0 * PI * 31 * i / n) - 0.25 * sin(2.0 * PI * 211 * i / n)).toFloat()
        }

        // Reference: two separate Double FFTs
        val refLR = DoubleArray(n) { leftOrig[it].toDouble() }
        val refLI = DoubleArray(n)
        val refRR = DoubleArray(n) { rightOrig[it].toDouble() }
        val refRI = DoubleArray(n)
        Fft.transform(refLR, refLI, inverse = false)
        Fft.transform(refRR, refRI, inverse = false)

        // Optimized: single packed stereo Float32 FFT
        val zReal = leftOrig.copyOf()
        val zImag = rightOrig.copyOf()
        val half = n / 2 + 1
        val outLR = FloatArray(half)
        val outLI = FloatArray(half)
        val outRR = FloatArray(half)
        val outRI = FloatArray(half)
        plan.stereoRealForward(zReal, zImag, outLR, outLI, outRR, outRI, 0)

        for (k in 0 until half) {
            assertEquals("L real bin $k", refLR[k].toFloat(), outLR[k], 1e-2f)
            assertEquals("L imag bin $k", refLI[k].toFloat(), outLI[k], 1e-2f)
            assertEquals("R real bin $k", refRR[k].toFloat(), outRR[k], 1e-2f)
            assertEquals("R imag bin $k", refRI[k].toFloat(), outRI[k], 1e-2f)
        }
    }

    @Test
    fun packedStereoRoundTripPreservesLeftAndRightChannels() {
        val n = 4096
        val plan = FftPlan(n)

        val leftOrig = FloatArray(n) { i ->
            (0.6 * sin(2.0 * PI * 19 * i / n) + 0.25 * cos(2.0 * PI * 89 * i / n)).toFloat()
        }
        val rightOrig = FloatArray(n) { i ->
            (0.45 * cos(2.0 * PI * 43 * i / n) - 0.3 * sin(2.0 * PI * 157 * i / n)).toFloat()
        }

        val zReal = leftOrig.copyOf()
        val zImag = rightOrig.copyOf()
        val half = n / 2 + 1
        val outLR = FloatArray(half)
        val outLI = FloatArray(half)
        val outRR = FloatArray(half)
        val outRI = FloatArray(half)

        plan.stereoRealForward(zReal, zImag, outLR, outLI, outRR, outRI, 0)
        plan.stereoRealInverse(outLR, outLI, outRR, outRI, 0, zReal, zImag)

        var maxErr = 0f
        for (i in 0 until n) {
            val eL = abs(leftOrig[i] - zReal[i])
            val eR = abs(rightOrig[i] - zImag[i])
            if (eL > maxErr) maxErr = eL
            if (eR > maxErr) maxErr = eR
        }
        assertTrue("Expected < 1e-5 round-trip error, got $maxErr", maxErr < 1e-5f)
    }
}
