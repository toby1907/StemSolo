package com.stemsolo.app.ml

import com.stemsolo.app.audio.DecodedAudio
import com.stemsolo.app.audio.PcmFileIo
import com.stemsolo.app.audio.SeparatedStems
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Built-in on-device Frequency-Domain Mid/Side Spectral Vocal Suppressor.
 *
 * Uses precomputed Float32 [FftPlan] with packed stereo real FFT/IFFT (2 FFTs per frame instead
 * of 5) and derives vocals as exact time-domain residual (`orig - inst`), streaming directly
 * between disk-backed PCM files with < 2 MB heap usage.
 */
class SpectralVocalCancellerEngine(
    private val fftSize: Int = 2048,
    private val hopSize: Int = 512,
    private val suppressionStrength: Double = 0.96
) : StemSeparatorEngine {

    override val name: String = "Spectral DSP (Built-in)"
    override val isNeuralModel: Boolean = false

    override suspend fun separate(
        audio: DecodedAudio,
        onProgress: (Float) -> Unit
    ): SeparatedStems {
        val startMs = System.currentTimeMillis()
        val totalFrames = audio.frameCount
        val workDir = audio.pcmFile.parentFile ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        val stamp = System.currentTimeMillis()
        val instFile = File(workDir, "inst_dsp_$stamp.pcm")
        val voxFile = File(workDir, "vox_dsp_$stamp.pcm")
        workDir.listFiles { f ->
            (f.name.startsWith("inst_") || f.name.startsWith("vox_")) && f != instFile && f != voxFile
        }?.forEach { it.delete() }

        if (totalFrames <= 0) {
            instFile.createNewFile()
            voxFile.createNewFile()
            return SeparatedStems(
                title = audio.title,
                sampleRate = audio.sampleRate,
                frameCount = 0,
                durationMs = 0L,
                instrumentalFile = instFile,
                vocalsFile = voxFile,
                waveformPeaks = emptyList(),
                engineName = name,
                isNeuralModel = false,
                processingTimeMs = 0L
            )
        }

        val fftPlan = FftPlan(fftSize)
        val halfFft = fftPlan.halfSize
        val spectrumSize = halfFft + 1
        val window = fftPlan.hannWindow

        val zReal = FloatArray(fftSize)
        val zImag = FloatArray(fftSize)
        val lReal = FloatArray(spectrumSize)
        val lImag = FloatArray(spectrumSize)
        val rReal = FloatArray(spectrumSize)
        val rImag = FloatArray(spectrumSize)

        val binFreqStep = audio.sampleRate.toDouble() / fftSize
        val bandWeights = FloatArray(spectrumSize) { bin -> vocalBandWeight(bin * binFreqStep).toFloat() }
        val strengthF = suppressionStrength.toFloat()

        // Sliding overlap-add ring buffers (fftSize = 2048 frames -> 16 KB!)
        val ringInst = FloatArray(fftSize * 2)
        val ringNorm = FloatArray(fftSize)

        val readBlockFrames = 131072
        val readBuf = FloatArray(readBlockFrames * 2)
        var readBufStart = -1
        var readBufValid = 0

        fun ensureInputCached(sampleStart: Int) {
            val clampedStart = sampleStart.coerceAtLeast(0)
            val neededEnd = min(totalFrames, sampleStart + fftSize)
            if (readBufStart < 0 || clampedStart < readBufStart || neededEnd > readBufStart + readBufValid) {
                val loadStart = clampedStart
                val loadCount = min(readBlockFrames, totalFrames - loadStart).coerceAtLeast(0)
                if (loadCount > 0) {
                    PcmFileIo.readRangeAsFloat(audio.pcmFile, loadStart, loadCount, readBuf)
                }
                readBufStart = loadStart
                readBufValid = loadCount
            }
        }

        val totalSteps = ((totalFrames + halfFft) / hopSize) + 1
        var lastReported = 0f
        var emittedFrames = 0

        val origReadBuf = ByteArray(hopSize * 4)
        val instScratch = ByteArray(hopSize * 4)
        val voxScratch = ByteArray(hopSize * 4)

        try {
            BufferedInputStream(FileInputStream(audio.pcmFile), 64 * 1024).use { origIn ->
                BufferedOutputStream(FileOutputStream(instFile), 64 * 1024).use { instOut ->
                    BufferedOutputStream(FileOutputStream(voxFile), 64 * 1024).use { voxOut ->

                        fun readExactBytes(dst: ByteArray, length: Int): Int {
                            var total = 0
                            while (total < length) {
                                val r = origIn.read(dst, total, length - total)
                                if (r <= 0) break
                                total += r
                            }
                            return total
                        }

                        fun emitRingRange(originSample: Int, count: Int) {
                            val startGlobal = originSample.coerceAtLeast(0)
                            val endGlobal = min(totalFrames, originSample + count)
                            val validCount = endGlobal - startGlobal
                            if (validCount <= 0) return

                            val startOffsetInRing = startGlobal - originSample
                            var emittedHere = 0
                            while (emittedHere < validCount) {
                                val chunk = min(hopSize, validCount - emittedHere)
                                val gotBytes = readExactBytes(origReadBuf, chunk * 4)
                                val actualFrames = min(chunk, gotBytes / 4)
                                if (actualFrames <= 0) break

                                var bp = 0
                                for (j in 0 until actualFrames) {
                                    val ringIdx = startOffsetInRing + emittedHere + j
                                    val invNorm = if (ringNorm[ringIdx] > 1e-6f) 1f / ringNorm[ringIdx] else 1f
                                    val rPos = ringIdx * 2
                                    val iL = ((ringInst[rPos] * invNorm).coerceIn(-1f, 1f) * 32767f)
                                        .roundToInt().coerceIn(-32768, 32767)
                                    val iR = ((ringInst[rPos + 1] * invNorm).coerceIn(-1f, 1f) * 32767f)
                                        .roundToInt().coerceIn(-32768, 32767)

                                    val origL = (origReadBuf[bp + 1].toInt() shl 8) or (origReadBuf[bp].toInt() and 0xFF)
                                    val origR = (origReadBuf[bp + 3].toInt() shl 8) or (origReadBuf[bp + 2].toInt() and 0xFF)
                                    val vL = (origL - iL).coerceIn(-32768, 32767)
                                    val vR = (origR - iR).coerceIn(-32768, 32767)

                                    instScratch[bp] = (iL and 0xFF).toByte()
                                    instScratch[bp + 1] = ((iL shr 8) and 0xFF).toByte()
                                    instScratch[bp + 2] = (iR and 0xFF).toByte()
                                    instScratch[bp + 3] = ((iR shr 8) and 0xFF).toByte()

                                    voxScratch[bp] = (vL and 0xFF).toByte()
                                    voxScratch[bp + 1] = ((vL shr 8) and 0xFF).toByte()
                                    voxScratch[bp + 2] = (vR and 0xFF).toByte()
                                    voxScratch[bp + 3] = ((vR shr 8) and 0xFF).toByte()
                                    bp += 4
                                }
                                instOut.write(instScratch, 0, bp)
                                voxOut.write(voxScratch, 0, bp)
                                emittedHere += actualFrames
                                emittedFrames += actualFrames
                            }
                        }

                        for (step in 0 until totalSteps) {
                            if (step and 0x3F == 0) {
                                currentCoroutineContext().ensureActive()
                                val progress = (step.toFloat() / totalSteps.coerceAtLeast(1)).coerceIn(0f, 0.98f)
                                if (progress - lastReported >= 0.02f) {
                                    lastReported = progress
                                    onProgress(progress)
                                }
                            }

                            val frameStart = step * hopSize - halfFft
                            if (frameStart < totalFrames) {
                                ensureInputCached(frameStart)
                            }

                            for (i in 0 until fftSize) {
                                val srcFrame = frameStart + i
                                if (srcFrame in 0 until totalFrames) {
                                    val w = window[i]
                                    val localIdx = (srcFrame - readBufStart) * 2
                                    zReal[i] = readBuf[localIdx] * w
                                    zImag[i] = readBuf[localIdx + 1] * w
                                } else {
                                    zReal[i] = 0f
                                    zImag[i] = 0f
                                }
                            }

                            fftPlan.stereoRealForward(zReal, zImag, lReal, lImag, rReal, rImag, 0)

                            for (k in 0..halfFft) {
                                val weight = bandWeights[k]
                                if (weight <= 0f) continue

                                val lr = lReal[k]; val li = lImag[k]
                                val rr = rReal[k]; val ri = rImag[k]

                                val midR = 0.5f * (lr + rr)
                                val midI = 0.5f * (li + ri)
                                val sideR = 0.5f * (lr - rr)
                                val sideI = 0.5f * (li - ri)

                                val midPow = midR * midR + midI * midI
                                val sidePow = sideR * sideR + sideI * sideI
                                val centerRatio = midPow / (midPow + sidePow + 1e-12f)
                                val centered = ((centerRatio - 0.52f) / 0.48f).coerceIn(0f, 1f)
                                val vocalMask = (weight * centered.toDouble().pow(1.3).toFloat() * strengthF)
                                    .coerceIn(0f, 0.98f)

                                val keepMid = 1f - vocalMask
                                val instMidR = midR * keepMid
                                val instMidI = midI * keepMid

                                lReal[k] = instMidR + sideR
                                lImag[k] = instMidI + sideI
                                rReal[k] = instMidR - sideR
                                rImag[k] = instMidI - sideI
                            }

                            fftPlan.stereoRealInverse(lReal, lImag, rReal, rImag, 0, zReal, zImag)

                            for (i in 0 until fftSize) {
                                val w = window[i]
                                val idx = i * 2
                                ringInst[idx] += zReal[i] * w
                                ringInst[idx + 1] += zImag[i] * w
                                ringNorm[i] += w * w
                            }

                            emitRingRange(frameStart, hopSize)
                            val remaining = fftSize - hopSize
                            System.arraycopy(ringInst, hopSize * 2, ringInst, 0, remaining * 2)
                            System.arraycopy(ringNorm, hopSize, ringNorm, 0, remaining)
                            ringInst.fill(0f, remaining * 2, fftSize * 2)
                            ringNorm.fill(0f, remaining, fftSize)
                        }

                        val finalOrigin = totalSteps * hopSize - halfFft
                        emitRingRange(finalOrigin, fftSize - hopSize)
                        instOut.flush()
                        voxOut.flush()
                    }
                }
            }
        } catch (e: Throwable) {
            instFile.delete()
            voxFile.delete()
            throw e
        }

        onProgress(1f)
        val peaks = PcmFileIo.computeWaveformPeaks(instFile)
        val elapsedMs = System.currentTimeMillis() - startMs

        return SeparatedStems(
            title = audio.title,
            sampleRate = audio.sampleRate,
            frameCount = emittedFrames,
            durationMs = audio.durationMs,
            instrumentalFile = instFile,
            vocalsFile = voxFile,
            waveformPeaks = peaks,
            engineName = name,
            isNeuralModel = false,
            processingTimeMs = elapsedMs
        )
    }

    private fun vocalBandWeight(freqHz: Double): Double {
        return when {
            freqHz <= 130.0 -> 0.0
            freqHz < 210.0 -> {
                val t = (freqHz - 130.0) / 80.0
                0.5 * (1.0 - cos(PI * t))
            }
            freqHz <= 6200.0 -> 1.0
            freqHz < 8200.0 -> {
                val t = (freqHz - 6200.0) / 2000.0
                0.5 * (1.0 + cos(PI * t))
            }
            else -> 0.0
        }
    }
}
