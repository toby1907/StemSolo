package com.stemsolo.app.ml

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * High-performance precomputed radix-2 Cooley-Tukey FFT plan.
 *
 * Precomputes the bit-reversal permutation, flat L1-cache-friendly twiddle tables, and periodic
 * Hann window once per FFT size. Supports packed stereo real FFT/IFFT (computing both Left and
 * Right channels in a single complex FFT — 2x faster than running two separate FFTs).
 *
 * Thread-safe for concurrent use across coroutines as long as each worker uses its own scratch buffers.
 */
class FftPlan(val size: Int) {

    init {
        require(size > 1 && (size and (size - 1)) == 0) { "FFT size must be a power of two (got $size)." }
    }

    val halfSize: Int = size ushr 1

    /** Precomputed periodic Hann window matching tf.signal.hann_window(size, periodic=True). */
    val hannWindow: FloatArray = FloatArray(size) { n ->
        (0.5 * (1.0 - cos(2.0 * PI * n / size))).toFloat()
    }

    /** Bit-reversal swap pairs (only indices i < rev[i]) to eliminate inner-loop branching. */
    private val swapA: IntArray
    private val swapB: IntArray

    /** Flat per-stage forward twiddle tables: cos(-2*pi*k/len), sin(-2*pi*k/len). */
    private val cosTable: FloatArray = FloatArray(size)
    private val sinTable: FloatArray = FloatArray(size)

    init {
        val logN = Integer.numberOfTrailingZeros(size)
        val tmpA = IntArray(size)
        val tmpB = IntArray(size)
        var swapCount = 0
        for (i in 0 until size) {
            val rev = Integer.reverse(i) ushr (32 - logN)
            if (i < rev) {
                tmpA[swapCount] = i
                tmpB[swapCount] = rev
                swapCount++
            }
        }
        swapA = tmpA.copyOf(swapCount)
        swapB = tmpB.copyOf(swapCount)

        var halfLen = 1
        while (halfLen < size) {
            val len = halfLen shl 1
            val step = -2.0 * PI / len
            for (k in 0 until halfLen) {
                val angle = step * k
                cosTable[halfLen + k] = cos(angle).toFloat()
                sinTable[halfLen + k] = sin(angle).toFloat()
            }
            halfLen = len
        }
    }

    /**
     * In-place radix-2 Float32 FFT using precomputed bit-reversal and twiddle tables.
     */
    fun transform(real: FloatArray, imag: FloatArray, inverse: Boolean = false) {
        val n = size
        val sA = swapA
        val sB = swapB
        for (s in sA.indices) {
            val i = sA[s]
            val j = sB[s]
            val tr = real[i]; real[i] = real[j]; real[j] = tr
            val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
        }

        val cTab = cosTable
        val sTab = sinTable
        var halfLen = 1
        if (!inverse) {
            while (halfLen < n) {
                val len = halfLen shl 1
                var start = 0
                while (start < n) {
                    var k = 0
                    while (k < halfLen) {
                        val wr = cTab[halfLen + k]
                        val wi = sTab[halfLen + k]
                        val u = start + k
                        val v = u + halfLen
                        val vr = real[v] * wr - imag[v] * wi
                        val vi = real[v] * wi + imag[v] * wr
                        real[v] = real[u] - vr
                        imag[v] = imag[u] - vi
                        real[u] += vr
                        imag[u] += vi
                        k++
                    }
                    start += len
                }
                halfLen = len
            }
        } else {
            while (halfLen < n) {
                val len = halfLen shl 1
                var start = 0
                while (start < n) {
                    var k = 0
                    while (k < halfLen) {
                        val wr = cTab[halfLen + k]
                        val wi = -sTab[halfLen + k]
                        val u = start + k
                        val v = u + halfLen
                        val vr = real[v] * wr - imag[v] * wi
                        val vi = real[v] * wi + imag[v] * wr
                        real[v] = real[u] - vr
                        imag[v] = imag[u] - vi
                        real[u] += vr
                        imag[u] += vi
                        k++
                    }
                    start += len
                }
                halfLen = len
            }
            val invN = 1f / n
            for (i in 0 until n) {
                real[i] *= invN
                imag[i] *= invN
            }
        }
    }

    /**
     * Computes forward FFT of two real signals packed into [zReal] (Left) and [zImag] (Right)
     * in a single complex FFT pass, unpacking half-spectra [0..halfSize] into [outLReal/Imag] and
     * [outRReal/Imag] starting at [outOffset].
     */
    fun stereoRealForward(
        zReal: FloatArray,
        zImag: FloatArray,
        outLReal: FloatArray,
        outLImag: FloatArray,
        outRReal: FloatArray,
        outRImag: FloatArray,
        outOffset: Int = 0
    ) {
        transform(zReal, zImag, inverse = false)

        val n = size
        val half = halfSize
        // DC (k = 0) and Nyquist (k = N/2)
        outLReal[outOffset] = zReal[0]
        outLImag[outOffset] = 0f
        outRReal[outOffset] = zImag[0]
        outRImag[outOffset] = 0f

        outLReal[outOffset + half] = zReal[half]
        outLImag[outOffset + half] = 0f
        outRReal[outOffset + half] = zImag[half]
        outRImag[outOffset + half] = 0f

        for (k in 1 until half) {
            val m = n - k
            val zrk = zReal[k]
            val zik = zImag[k]
            val zrm = zReal[m]
            val zim = zImag[m]

            val dst = outOffset + k
            outLReal[dst] = 0.5f * (zrk + zrm)
            outLImag[dst] = 0.5f * (zik - zim)
            outRReal[dst] = 0.5f * (zik + zim)
            outRImag[dst] = 0.5f * (zrm - zrk)
        }
    }

    /**
     * Computes inverse FFT of two real half-spectra [inLReal/Imag] and [inRReal/Imag]
     * (at [inOffset]..[inOffset + halfSize]) in a single complex IFFT pass.
     * Upon return, [zReal] contains the Left time-domain frame and [zImag] contains Right.
     */
    fun stereoRealInverse(
        inLReal: FloatArray,
        inLImag: FloatArray,
        inRReal: FloatArray,
        inRImag: FloatArray,
        inOffset: Int,
        zReal: FloatArray,
        zImag: FloatArray
    ) {
        val n = size
        val half = halfSize

        zReal[0] = inLReal[inOffset]
        zImag[0] = inRReal[inOffset]
        zReal[half] = inLReal[inOffset + half]
        zImag[half] = inRReal[inOffset + half]

        for (k in 1 until half) {
            val src = inOffset + k
            val lr = inLReal[src]
            val li = inLImag[src]
            val rr = inRReal[src]
            val ri = inRImag[src]

            zReal[k] = lr - ri
            zImag[k] = li + rr
            val m = n - k
            zReal[m] = lr + ri
            zImag[m] = rr - li
        }

        transform(zReal, zImag, inverse = true)
    }
}

/**
 * Double-precision reference FFT utilities kept for high-precision unit tests and helpers.
 */
object Fft {

    fun hannWindow(size: Int): DoubleArray {
        require(size > 1) { "Window size must be > 1" }
        return DoubleArray(size) { n ->
            0.5 * (1.0 - cos(2.0 * PI * n / size))
        }
    }

    fun transform(real: DoubleArray, imag: DoubleArray, inverse: Boolean = false) {
        val n = real.size
        require(n == imag.size) { "Real and imaginary arrays must have the same length." }
        require(n > 0 && (n and (n - 1)) == 0) { "FFT size must be a power of two (got $n)." }

        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        val angleSign = if (inverse) 2.0 * PI else -2.0 * PI
        var len = 2
        while (len <= n) {
            val halfLen = len shr 1
            val theta = angleSign / len
            val wStepR = cos(theta)
            val wStepI = sin(theta)

            var start = 0
            while (start < n) {
                var wr = 1.0
                var wi = 0.0
                for (k in 0 until halfLen) {
                    val uIdx = start + k
                    val vIdx = uIdx + halfLen
                    val vr = real[vIdx] * wr - imag[vIdx] * wi
                    val vi = real[vIdx] * wi + imag[vIdx] * wr

                    real[vIdx] = real[uIdx] - vr
                    imag[vIdx] = imag[uIdx] - vi
                    real[uIdx] += vr
                    imag[uIdx] += vi

                    val nextWr = wr * wStepR - wi * wStepI
                    wi = wr * wStepI + wi * wStepR
                    wr = nextWr
                }
                start += len
            }
            len = len shl 1
        }

        if (inverse) {
            val invN = 1.0 / n
            for (i in 0 until n) {
                real[i] *= invN
                imag[i] *= invN
            }
        }
    }
}
