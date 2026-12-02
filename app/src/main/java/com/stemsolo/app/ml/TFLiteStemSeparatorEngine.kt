package com.stemsolo.app.ml

import android.content.Context
import com.stemsolo.app.audio.DecodedAudio
import com.stemsolo.app.audio.PcmFileIo
import com.stemsolo.app.audio.SeparatedStems
import com.stemsolo.app.audio.StemType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.tensorflow.lite.Interpreter
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

sealed class TFLiteModelSource {
    abstract val displayName: String

    data class Asset(val assetPath: String) : TFLiteModelSource() {
        override val displayName: String = assetPath.substringAfterLast('/')
    }

    data class LocalFile(val file: File) : TFLiteModelSource() {
        override val displayName: String = file.name
    }
}

/**
 * High-speed, low-memory on-device TensorFlow Lite stem separation engine.
 *
 * Optimizations (preserving full FP32 audio fidelity):
 * - **XNNPACK FP32 SIMD**: Multi-threaded ARM64 NEON acceleration without FP16 GPU activation loss
 *   (Spleeter's unnormalized 4096-pt STFT magnitudes span >120 dB and need full FP32 activations).
 * - **Precomputed Float32 packed stereo FFT** ([FftPlan]): Computes Left + Right in 1 FFT pass
 *   and derives vocals as exact time-domain residual (`orig - inst`), cutting FFT count by 3x.
 * - **Parallel STFT / iSTFT**: Distributes each 512-frame spectrogram patch across CPU cores.
 * - **Bulk off-heap Direct ByteBuffer I/O + 64 KB sliding overlap-add ring**: Keeps peak JVM heap
 *   constant (~28 MB) regardless of song length.
 */
class TFLiteStemSeparatorEngine(
    private val context: Context,
    private val modelSource: TFLiteModelSource
) : StemSeparatorEngine {

    override val name: String = "AI Model (${modelSource.displayName})"
    override val isNeuralModel: Boolean = true

    private enum class TensorLayout {
        BATCH_SAMPLES_CHANNELS, // [1, N, 2]
        SAMPLES_CHANNELS,       // [N, 2]
        BATCH_CHANNELS_SAMPLES, // [1, 2, N]
        SPECTROGRAM_4D          // [1, T, F, 2]
    }

    override suspend fun separate(
        audio: DecodedAudio,
        onProgress: (Float) -> Unit
    ): SeparatedStems {
        val startMs = System.currentTimeMillis()
        val modelBuffer = loadModelBuffer(modelSource)
        val interpreter = createXnnpackInterpreter(modelBuffer)

        try {
            val rawShape = interpreter.getInputTensor(0).shape()
            val (layout, declaredChunkFrames) = resolveInputLayout(rawShape)
            val engineLabel = "${modelSource.displayName} • XNNPACK"
            return if (layout == TensorLayout.SPECTROGRAM_4D) {
                if (interpreter.outputTensorCount >= 4) {
                    separateSpectrogram4D_FourStems(interpreter, rawShape, audio, engineLabel, startMs, onProgress)
                } else {
                    separateSpectrogram4D(interpreter, rawShape, audio, engineLabel, startMs, onProgress)
                }
            } else {
                separateWaveform(interpreter, layout, declaredChunkFrames, audio, engineLabel, startMs, onProgress)
            }
        } finally {
            interpreter.close()
        }
    }

    private fun createXnnpackInterpreter(modelBuffer: MappedByteBuffer): Interpreter {
        val threadCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val cpuOptions = Interpreter.Options().apply {
            numThreads = threadCount
            useXNNPACK = true
        }
        return try {
            Interpreter(modelBuffer, cpuOptions)
        } catch (e: Throwable) {
            val msg = e.message.orEmpty()
            if (msg.contains("Select TensorFlow op", ignoreCase = true) ||
                msg.contains("Flex", ignoreCase = true)
            ) {
                throw IllegalStateException(
                    "This TFLite model requires TF Select Ops. Either export a pure-TFLite " +
                        "spectrogram model using ml/StemSolo_Spleeter_2Stems_TFLite.ipynb, or " +
                        "uncomment 'tensorflow-lite-select-tf-ops' in app/build.gradle.kts.",
                    e
                )
            }
            throw IllegalStateException("Failed to initialize TFLite model: ${e.message}", e)
        }
    }

    /**
     * Parallel, low-memory 4D Spleeter spectrogram U-Net inference (`[1, 512, 1024, 2]`).
     */
    private suspend fun separateSpectrogram4D(
        interpreter: Interpreter,
        rawShape: IntArray,
        audio: DecodedAudio,
        engineLabel: String,
        startMs: Long,
        onProgress: (Float) -> Unit
    ): SeparatedStems {
        val patchFrames = if (rawShape[1] > 0) rawShape[1] else 512
        val freqBins = if (rawShape[2] > 0) rawShape[2] else 1024
        if (rawShape[0] != 1 || rawShape[1] <= 0 || rawShape[2] <= 0) {
            interpreter.resizeInput(0, intArrayOf(1, patchFrames, freqBins, 2))
            interpreter.allocateTensors()
        }

        val fftSize = 4096
        val hopSize = 1024
        val halfFft = fftSize / 2
        val spectrumSize = halfFft + 1
        val activeBins = min(freqBins, spectrumSize)
        val fftPlan = FftPlan(fftSize)
        val window = fftPlan.hannWindow

        val totalSamples = audio.frameCount
        val totalStftFrames = ((totalSamples + halfFft) / hopSize) + 1
        val numPatches = ((totalStftFrames + patchFrames - 1) / patchFrames).coerceAtLeast(1)
        val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        val workDir = audio.pcmFile.parentFile ?: context.cacheDir
        val stamp = System.currentTimeMillis()
        val instFile = File(workDir, "inst_ai_$stamp.pcm")
        val voxFile = File(workDir, "vox_ai_$stamp.pcm")
        workDir.listFiles { f ->
            (f.name.startsWith("inst_") || f.name.startsWith("vox_")) && f != instFile && f != voxFile
        }?.forEach { it.delete() }

        val outputCount = interpreter.outputTensorCount
        val (vocalOutIdx, accompOutIdx) = resolveOutputIndices(interpreter, outputCount)

        // Flat single-patch complex STFT storage (~16 MB total, reused across patches)
        val patchCells = patchFrames * spectrumSize
        val patchLReal = FloatArray(patchCells)
        val patchLImag = FloatArray(patchCells)
        val patchRReal = FloatArray(patchCells)
        val patchRImag = FloatArray(patchCells)

        // Bulk FloatArray staging + off-heap Direct ByteBuffers (fast bulk JNI copy)
        val tensorFloats = patchFrames * freqBins * 2
        val tensorByteSize = tensorFloats * 4
        val inputMagArray = FloatArray(tensorFloats)
        val accompMagArray = FloatArray(tensorFloats)
        val vocalMagArray = if (vocalOutIdx != null && vocalOutIdx != accompOutIdx) FloatArray(tensorFloats) else null

        val inputByteBuf = ByteBuffer.allocateDirect(tensorByteSize).order(ByteOrder.nativeOrder())
        val inputFloats = inputByteBuf.asFloatBuffer()
        val outputByteBufs = Array(outputCount) {
            ByteBuffer.allocateDirect(tensorByteSize).order(ByteOrder.nativeOrder())
        }
        val outputFloatBufs = Array(outputCount) { i -> outputByteBufs[i].asFloatBuffer() }

        // Mini-batch buffer for parallel inverse STFT (32 frames * 4096 * 2 floats = ~1 MB)
        val ifftBatchSize = 32
        val batchInstL = Array(ifftBatchSize) { FloatArray(fftSize) }
        val batchInstR = Array(ifftBatchSize) { FloatArray(fftSize) }

        // Sliding overlap-add ring buffers for instrumental only (64 KB — vocals derived as orig - inst!)
        val ringInst = FloatArray(fftSize * 2)
        val ringNorm = FloatArray(fftSize)

        // Single-patch audio read buffer (~4.2 MB)
        val patchAudioCapacity = patchFrames * hopSize + fftSize
        val patchAudioBuf = FloatArray(patchAudioCapacity * 2)

        val origReadBuf = ByteArray(hopSize * 4)
        val instScratch = ByteArray(hopSize * 4)
        val voxScratch = ByteArray(hopSize * 4)
        var emittedFrames = 0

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
                            val endGlobal = min(totalSamples, originSample + count)
                            val validCount = endGlobal - startGlobal
                            if (validCount <= 0) return

                            val startOffsetInRing = startGlobal - originSample
                            var emittedHere = 0
                            while (emittedHere < validCount) {
                                val chunk = min(hopSize, validCount - emittedHere)
                                val bytesNeeded = chunk * 4
                                val gotBytes = readExactBytes(origReadBuf, bytesNeeded)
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

                        for (patch in 0 until numPatches) {
                            currentCoroutineContext().ensureActive()
                            val patchStartStft = patch * patchFrames
                            val validStftFrames = min(patchFrames, totalStftFrames - patchStartStft)

                            val firstSampleNeeded = (patchStartStft * hopSize - halfFft).coerceAtLeast(0)
                            val lastSampleNeeded = min(
                                totalSamples,
                                (patchStartStft + validStftFrames - 1) * hopSize + halfFft
                            )
                            val sliceFrames = (lastSampleNeeded - firstSampleNeeded).coerceIn(0, patchAudioCapacity)
                            if (sliceFrames > 0) {
                                PcmFileIo.readRangeAsFloat(audio.pcmFile, firstSampleNeeded, sliceFrames, patchAudioBuf)
                            }

                            // 1. Parallel Forward Packed Stereo STFT across CPU cores
                            coroutineScope {
                                val framesPerWorker = (validStftFrames + workerCount - 1) / workerCount
                                (0 until workerCount).map { worker ->
                                    async(Dispatchers.Default) {
                                        val tStart = worker * framesPerWorker
                                        val tEnd = min(validStftFrames, tStart + framesPerWorker)
                                        if (tStart >= tEnd) return@async
                                        val zReal = FloatArray(fftSize)
                                        val zImag = FloatArray(fftSize)

                                        for (t in tStart until tEnd) {
                                            val frameIdx = patchStartStft + t
                                            val sampleStart = frameIdx * hopSize - halfFft
                                            val sliceEnd = firstSampleNeeded + sliceFrames
                                            for (i in 0 until fftSize) {
                                                val s = sampleStart + i
                                                if (s in firstSampleNeeded until sliceEnd) {
                                                    val w = window[i]
                                                    val localIdx = (s - firstSampleNeeded) * 2
                                                    zReal[i] = patchAudioBuf[localIdx] * w
                                                    zImag[i] = patchAudioBuf[localIdx + 1] * w
                                                } else {
                                                    zReal[i] = 0f
                                                    zImag[i] = 0f
                                                }
                                            }
                                            val rowBase = t * spectrumSize
                                            fftPlan.stereoRealForward(
                                                zReal, zImag,
                                                patchLReal, patchLImag,
                                                patchRReal, patchRImag,
                                                rowBase
                                            )
                                            var magPos = t * freqBins * 2
                                            for (k in 0 until activeBins) {
                                                val cell = rowBase + k
                                                val lr = patchLReal[cell]; val li = patchLImag[cell]
                                                val rr = patchRReal[cell]; val ri = patchRImag[cell]
                                                inputMagArray[magPos++] = sqrt(lr * lr + li * li)
                                                inputMagArray[magPos++] = sqrt(rr * rr + ri * ri)
                                            }
                                            for (k in activeBins until freqBins) {
                                                inputMagArray[magPos++] = 0f
                                                inputMagArray[magPos++] = 0f
                                            }
                                        }
                                    }
                                }.awaitAll()
                            }

                            // Zero-pad any trailing frames in the final partial patch
                            if (validStftFrames < patchFrames) {
                                inputMagArray.fill(0f, validStftFrames * freqBins * 2, tensorFloats)
                            }

                            // 2. Single bulk copy + TFLite inference (GPU or XNNPACK)
                            inputFloats.rewind()
                            inputFloats.put(inputMagArray)
                            inputByteBuf.rewind()

                            val outputMap = mutableMapOf<Int, Any>()
                            for (i in 0 until outputCount) {
                                outputByteBufs[i].rewind()
                                outputMap[i] = outputByteBufs[i]
                            }
                            interpreter.runForMultipleInputsOutputs(arrayOf<Any>(inputByteBuf), outputMap)

                            // Bulk copy outputs out of Direct ByteBuffers
                            outputFloatBufs[accompOutIdx].rewind()
                            outputFloatBufs[accompOutIdx].get(accompMagArray)
                            if (vocalMagArray != null && vocalOutIdx != null) {
                                outputFloatBufs[vocalOutIdx].rewind()
                                outputFloatBufs[vocalOutIdx].get(vocalMagArray)
                            }

                            // 3. Parallel Masked Packed Stereo iSTFT in 32-frame mini-batches + ring overlap-add
                            val eps = 1e-10f
                            var batchStart = 0
                            while (batchStart < validStftFrames) {
                                currentCoroutineContext().ensureActive()
                                val batchCount = min(ifftBatchSize, validStftFrames - batchStart)

                                coroutineScope {
                                    val perWorker = (batchCount + workerCount - 1) / workerCount
                                    (0 until workerCount).map { worker ->
                                        async(Dispatchers.Default) {
                                            val bStart = worker * perWorker
                                            val bEnd = min(batchCount, bStart + perWorker)
                                            if (bStart >= bEnd) return@async

                                            for (b in bStart until bEnd) {
                                                val t = batchStart + b
                                                val rowBase = t * spectrumSize
                                                val outRowBase = t * freqBins * 2

                                                // Apply Wiener accompaniment mask in-place onto patchL/R
                                                for (k in 0 until activeBins) {
                                                    val outPos = outRowBase + k * 2
                                                    val aL = accompMagArray[outPos].coerceAtLeast(0f)
                                                    val aR = accompMagArray[outPos + 1].coerceAtLeast(0f)
                                                    val mAccL: Float
                                                    val mAccR: Float
                                                    if (vocalMagArray != null) {
                                                        val vL = vocalMagArray[outPos].coerceAtLeast(0f)
                                                        val vR = vocalMagArray[outPos + 1].coerceAtLeast(0f)
                                                        val aL2 = aL * aL; val vL2 = vL * vL
                                                        val aR2 = aR * aR; val vR2 = vR * vR
                                                        mAccL = (aL2 + eps * 0.5f) / (aL2 + vL2 + eps)
                                                        mAccR = (aR2 + eps * 0.5f) / (aR2 + vR2 + eps)
                                                    } else {
                                                        mAccL = aL.coerceIn(0f, 1f)
                                                        mAccR = aR.coerceIn(0f, 1f)
                                                    }
                                                    val cell = rowBase + k
                                                    patchLReal[cell] *= mAccL
                                                    patchLImag[cell] *= mAccL
                                                    patchRReal[cell] *= mAccR
                                                    patchRImag[cell] *= mAccR
                                                }
                                                // Bins >= activeBins keep mask = 1.0 (cymbals/air preserved in instruments)

                                                val zReal = batchInstL[b]
                                                val zImag = batchInstR[b]
                                                fftPlan.stereoRealInverse(
                                                    patchLReal, patchLImag,
                                                    patchRReal, patchRImag,
                                                    rowBase, zReal, zImag
                                                )
                                            }
                                        }
                                    }.awaitAll()
                                }

                                // Overlap-add the completed mini-batch into the 64 KB ring & stream to disk
                                for (b in 0 until batchCount) {
                                    val t = batchStart + b
                                    val frameIdx = patchStartStft + t
                                    val sampleStart = frameIdx * hopSize - halfFft
                                    val frameL = batchInstL[b]
                                    val frameR = batchInstR[b]

                                    for (i in 0 until fftSize) {
                                        val w = window[i]
                                        val idx = i * 2
                                        ringInst[idx] += frameL[i] * w
                                        ringInst[idx + 1] += frameR[i] * w
                                        ringNorm[i] += w * w
                                    }

                                    emitRingRange(sampleStart, hopSize)
                                    val remaining = fftSize - hopSize
                                    System.arraycopy(ringInst, hopSize * 2, ringInst, 0, remaining * 2)
                                    System.arraycopy(ringNorm, hopSize, ringNorm, 0, remaining)
                                    ringInst.fill(0f, remaining * 2, fftSize * 2)
                                    ringNorm.fill(0f, remaining, fftSize)
                                }

                                batchStart += batchCount
                            }

                            onProgress(((patch + 1).toFloat() / numPatches).coerceIn(0f, 0.98f))
                        }

                        // Flush remaining tail samples
                        val finalOrigin = totalStftFrames * hopSize - halfFft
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
        return SeparatedStems(
            title = audio.title,
            sampleRate = audio.sampleRate,
            frameCount = emittedFrames,
            durationMs = audio.durationMs,
            instrumentalFile = instFile,
            vocalsFile = voxFile,
            waveformPeaks = PcmFileIo.computeWaveformPeaks(instFile),
            engineName = engineLabel,
            isNeuralModel = true,
            processingTimeMs = System.currentTimeMillis() - startMs
        )
    }

    /**
     * Parallel, low-memory 4-stem Spleeter spectrogram U-Net inference (`[1, 512, 1024, 2]`).
     * Produces **Drums, Bass, Other, and Vocals** (deriving vocals as exact time-domain residual
     * `orig - drums - bass - other` so all 4 stems sum cleanly back to the original mix).
     */
    private suspend fun separateSpectrogram4D_FourStems(
        interpreter: Interpreter,
        rawShape: IntArray,
        audio: DecodedAudio,
        engineLabel: String,
        startMs: Long,
        onProgress: (Float) -> Unit
    ): SeparatedStems {
        val patchFrames = if (rawShape[1] > 0) rawShape[1] else 512
        val freqBins = if (rawShape[2] > 0) rawShape[2] else 1024
        if (rawShape[0] != 1 || rawShape[1] <= 0 || rawShape[2] <= 0) {
            interpreter.resizeInput(0, intArrayOf(1, patchFrames, freqBins, 2))
            interpreter.allocateTensors()
        }

        val fftSize = 4096
        val hopSize = 1024
        val halfFft = fftSize / 2
        val spectrumSize = halfFft + 1
        val activeBins = min(freqBins, spectrumSize)
        val fftPlan = FftPlan(fftSize)
        val window = fftPlan.hannWindow

        val totalSamples = audio.frameCount
        val totalStftFrames = ((totalSamples + halfFft) / hopSize) + 1
        val numPatches = ((totalStftFrames + patchFrames - 1) / patchFrames).coerceAtLeast(1)
        val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        val workDir = audio.pcmFile.parentFile ?: context.cacheDir
        val stamp = System.currentTimeMillis()
        val drumsFile = File(workDir, "drums_ai_$stamp.pcm")
        val bassFile = File(workDir, "bass_ai_$stamp.pcm")
        val otherFile = File(workDir, "other_ai_$stamp.pcm")
        val voxFile = File(workDir, "vox_ai_$stamp.pcm")
        workDir.listFiles { f ->
            (f.name.startsWith("inst_") || f.name.startsWith("vox_") ||
                f.name.startsWith("drums_") || f.name.startsWith("bass_") ||
                f.name.startsWith("other_")) &&
                f != drumsFile && f != bassFile && f != otherFile && f != voxFile
        }?.forEach { it.delete() }

        val outputCount = interpreter.outputTensorCount
        val stemIndices = resolveFourStemOutputIndices(interpreter, outputCount)
        val voxOutIdx = stemIndices[StemType.VOCALS]!!
        val drumsOutIdx = stemIndices[StemType.DRUMS]!!
        val bassOutIdx = stemIndices[StemType.BASS]!!
        val otherOutIdx = stemIndices[StemType.OTHER]!!

        val patchCells = patchFrames * spectrumSize
        val patchLReal = FloatArray(patchCells)
        val patchLImag = FloatArray(patchCells)
        val patchRReal = FloatArray(patchCells)
        val patchRImag = FloatArray(patchCells)

        val tensorFloats = patchFrames * freqBins * 2
        val tensorByteSize = tensorFloats * 4
        val inputMagArray = FloatArray(tensorFloats)
        val voxMagArray = FloatArray(tensorFloats)
        val drumsMagArray = FloatArray(tensorFloats)
        val bassMagArray = FloatArray(tensorFloats)
        val otherMagArray = FloatArray(tensorFloats)

        val inputByteBuf = ByteBuffer.allocateDirect(tensorByteSize).order(ByteOrder.nativeOrder())
        val inputFloats = inputByteBuf.asFloatBuffer()
        val outputByteBufs = Array(outputCount) {
            ByteBuffer.allocateDirect(tensorByteSize).order(ByteOrder.nativeOrder())
        }
        val outputFloatBufs = Array(outputCount) { i -> outputByteBufs[i].asFloatBuffer() }

        // Mini-batch buffers for 3 stems (16 frames * 4096 * 2 * 3 * 4 bytes ≈ 1.5 MB)
        val ifftBatchSize = 16
        val batchDrumsL = Array(ifftBatchSize) { FloatArray(fftSize) }
        val batchDrumsR = Array(ifftBatchSize) { FloatArray(fftSize) }
        val batchBassL = Array(ifftBatchSize) { FloatArray(fftSize) }
        val batchBassR = Array(ifftBatchSize) { FloatArray(fftSize) }
        val batchOtherL = Array(ifftBatchSize) { FloatArray(fftSize) }
        val batchOtherR = Array(ifftBatchSize) { FloatArray(fftSize) }

        val ringDrums = FloatArray(fftSize * 2)
        val ringBass = FloatArray(fftSize * 2)
        val ringOther = FloatArray(fftSize * 2)
        val ringNorm = FloatArray(fftSize)

        val patchAudioCapacity = patchFrames * hopSize + fftSize
        val patchAudioBuf = FloatArray(patchAudioCapacity * 2)

        val origReadBuf = ByteArray(hopSize * 4)
        val drumsScratch = ByteArray(hopSize * 4)
        val bassScratch = ByteArray(hopSize * 4)
        val otherScratch = ByteArray(hopSize * 4)
        val voxScratch = ByteArray(hopSize * 4)
        var emittedFrames = 0

        try {
            BufferedInputStream(FileInputStream(audio.pcmFile), 64 * 1024).use { origIn ->
                BufferedOutputStream(FileOutputStream(drumsFile), 64 * 1024).use { drumsOut ->
                    BufferedOutputStream(FileOutputStream(bassFile), 64 * 1024).use { bassOut ->
                        BufferedOutputStream(FileOutputStream(otherFile), 64 * 1024).use { otherOut ->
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

                                fun putSample(buf: ByteArray, bp: Int, l: Int, r: Int) {
                                    buf[bp] = (l and 0xFF).toByte()
                                    buf[bp + 1] = ((l shr 8) and 0xFF).toByte()
                                    buf[bp + 2] = (r and 0xFF).toByte()
                                    buf[bp + 3] = ((r shr 8) and 0xFF).toByte()
                                }

                                fun emitRingRange(originSample: Int, count: Int) {
                                    val startGlobal = originSample.coerceAtLeast(0)
                                    val endGlobal = min(totalSamples, originSample + count)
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

                                            val dL = ((ringDrums[rPos] * invNorm).coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                                            val dR = ((ringDrums[rPos + 1] * invNorm).coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                                            val bL = ((ringBass[rPos] * invNorm).coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                                            val bR = ((ringBass[rPos + 1] * invNorm).coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                                            val oL = ((ringOther[rPos] * invNorm).coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                                            val oR = ((ringOther[rPos + 1] * invNorm).coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)

                                            val origL = (origReadBuf[bp + 1].toInt() shl 8) or (origReadBuf[bp].toInt() and 0xFF)
                                            val origR = (origReadBuf[bp + 3].toInt() shl 8) or (origReadBuf[bp + 2].toInt() and 0xFF)
                                            val vL = (origL - dL - bL - oL).coerceIn(-32768, 32767)
                                            val vR = (origR - dR - bR - oR).coerceIn(-32768, 32767)

                                            putSample(drumsScratch, bp, dL, dR)
                                            putSample(bassScratch, bp, bL, bR)
                                            putSample(otherScratch, bp, oL, oR)
                                            putSample(voxScratch, bp, vL, vR)
                                            bp += 4
                                        }
                                        drumsOut.write(drumsScratch, 0, bp)
                                        bassOut.write(bassScratch, 0, bp)
                                        otherOut.write(otherScratch, 0, bp)
                                        voxOut.write(voxScratch, 0, bp)
                                        emittedHere += actualFrames
                                        emittedFrames += actualFrames
                                    }
                                }

                                for (patch in 0 until numPatches) {
                                    currentCoroutineContext().ensureActive()
                                    val patchStartStft = patch * patchFrames
                                    val validStftFrames = min(patchFrames, totalStftFrames - patchStartStft)

                                    val firstSampleNeeded = (patchStartStft * hopSize - halfFft).coerceAtLeast(0)
                                    val lastSampleNeeded = min(
                                        totalSamples,
                                        (patchStartStft + validStftFrames - 1) * hopSize + halfFft
                                    )
                                    val sliceFrames = (lastSampleNeeded - firstSampleNeeded).coerceIn(0, patchAudioCapacity)
                                    if (sliceFrames > 0) {
                                        PcmFileIo.readRangeAsFloat(audio.pcmFile, firstSampleNeeded, sliceFrames, patchAudioBuf)
                                    }

                                    // 1. Parallel Forward Packed Stereo STFT
                                    coroutineScope {
                                        val framesPerWorker = (validStftFrames + workerCount - 1) / workerCount
                                        (0 until workerCount).map { worker ->
                                            async(Dispatchers.Default) {
                                                val tStart = worker * framesPerWorker
                                                val tEnd = min(validStftFrames, tStart + framesPerWorker)
                                                if (tStart >= tEnd) return@async
                                                val zReal = FloatArray(fftSize)
                                                val zImag = FloatArray(fftSize)

                                                for (t in tStart until tEnd) {
                                                    val frameIdx = patchStartStft + t
                                                    val sampleStart = frameIdx * hopSize - halfFft
                                                    val sliceEnd = firstSampleNeeded + sliceFrames
                                                    for (i in 0 until fftSize) {
                                                        val s = sampleStart + i
                                                        if (s in firstSampleNeeded until sliceEnd) {
                                                            val w = window[i]
                                                            val localIdx = (s - firstSampleNeeded) * 2
                                                            zReal[i] = patchAudioBuf[localIdx] * w
                                                            zImag[i] = patchAudioBuf[localIdx + 1] * w
                                                        } else {
                                                            zReal[i] = 0f
                                                            zImag[i] = 0f
                                                        }
                                                    }
                                                    val rowBase = t * spectrumSize
                                                    fftPlan.stereoRealForward(
                                                        zReal, zImag,
                                                        patchLReal, patchLImag,
                                                        patchRReal, patchRImag,
                                                        rowBase
                                                    )
                                                    var magPos = t * freqBins * 2
                                                    for (k in 0 until activeBins) {
                                                        val cell = rowBase + k
                                                        val lr = patchLReal[cell]; val li = patchLImag[cell]
                                                        val rr = patchRReal[cell]; val ri = patchRImag[cell]
                                                        inputMagArray[magPos++] = sqrt(lr * lr + li * li)
                                                        inputMagArray[magPos++] = sqrt(rr * rr + ri * ri)
                                                    }
                                                    for (k in activeBins until freqBins) {
                                                        inputMagArray[magPos++] = 0f
                                                        inputMagArray[magPos++] = 0f
                                                    }
                                                }
                                            }
                                        }.awaitAll()
                                    }

                                    if (validStftFrames < patchFrames) {
                                        inputMagArray.fill(0f, validStftFrames * freqBins * 2, tensorFloats)
                                    }

                                    // 2. Bulk copy + 4-stem XNNPACK FP32 inference
                                    inputFloats.rewind()
                                    inputFloats.put(inputMagArray)
                                    inputByteBuf.rewind()

                                    val outputMap = mutableMapOf<Int, Any>()
                                    for (i in 0 until outputCount) {
                                        outputByteBufs[i].rewind()
                                        outputMap[i] = outputByteBufs[i]
                                    }
                                    interpreter.runForMultipleInputsOutputs(arrayOf<Any>(inputByteBuf), outputMap)

                                    outputFloatBufs[voxOutIdx].rewind(); outputFloatBufs[voxOutIdx].get(voxMagArray)
                                    outputFloatBufs[drumsOutIdx].rewind(); outputFloatBufs[drumsOutIdx].get(drumsMagArray)
                                    outputFloatBufs[bassOutIdx].rewind(); outputFloatBufs[bassOutIdx].get(bassMagArray)
                                    outputFloatBufs[otherOutIdx].rewind(); outputFloatBufs[otherOutIdx].get(otherMagArray)

                                    // 3. Parallel 4-stem Wiener mask + 3-stem packed stereo iSTFT
                                    val eps = 1e-10f
                                    val epsQuarter = eps * 0.25f
                                    var batchStart = 0
                                    while (batchStart < validStftFrames) {
                                        currentCoroutineContext().ensureActive()
                                        val batchCount = min(ifftBatchSize, validStftFrames - batchStart)

                                        coroutineScope {
                                            val perWorker = (batchCount + workerCount - 1) / workerCount
                                            (0 until workerCount).map { worker ->
                                                async(Dispatchers.Default) {
                                                    val bStart = worker * perWorker
                                                    val bEnd = min(batchCount, bStart + perWorker)
                                                    if (bStart >= bEnd) return@async

                                                    // Per-worker masked half-spectrum scratch (32 KB)
                                                    val dLR = FloatArray(spectrumSize); val dLI = FloatArray(spectrumSize)
                                                    val dRR = FloatArray(spectrumSize); val dRI = FloatArray(spectrumSize)
                                                    val bLR = FloatArray(spectrumSize); val bLI = FloatArray(spectrumSize)
                                                    val bRR = FloatArray(spectrumSize); val bRI = FloatArray(spectrumSize)
                                                    val oLR = FloatArray(spectrumSize); val oLI = FloatArray(spectrumSize)
                                                    val oRR = FloatArray(spectrumSize); val oRI = FloatArray(spectrumSize)

                                                    for (b in bStart until bEnd) {
                                                        val t = batchStart + b
                                                        val rowBase = t * spectrumSize
                                                        val outRowBase = t * freqBins * 2

                                                        for (k in 0 until activeBins) {
                                                            val p = outRowBase + k * 2
                                                            val vL = voxMagArray[p].coerceAtLeast(0f)
                                                            val vR = voxMagArray[p + 1].coerceAtLeast(0f)
                                                            val dL = drumsMagArray[p].coerceAtLeast(0f)
                                                            val dR = drumsMagArray[p + 1].coerceAtLeast(0f)
                                                            val bL = bassMagArray[p].coerceAtLeast(0f)
                                                            val bR = bassMagArray[p + 1].coerceAtLeast(0f)
                                                            val oL = otherMagArray[p].coerceAtLeast(0f)
                                                            val oR = otherMagArray[p + 1].coerceAtLeast(0f)

                                                            val denomL = vL * vL + dL * dL + bL * bL + oL * oL + eps
                                                            val denomR = vR * vR + dR * dR + bR * bR + oR * oR + eps

                                                            val mDL = (dL * dL + epsQuarter) / denomL
                                                            val mDR = (dR * dR + epsQuarter) / denomR
                                                            val mBL = (bL * bL + epsQuarter) / denomL
                                                            val mBR = (bR * bR + epsQuarter) / denomR
                                                            val mOL = (oL * oL + epsQuarter) / denomL
                                                            val mOR = (oR * oR + epsQuarter) / denomR

                                                            val cell = rowBase + k
                                                            val lr = patchLReal[cell]; val li = patchLImag[cell]
                                                            val rr = patchRReal[cell]; val ri = patchRImag[cell]

                                                            dLR[k] = lr * mDL; dLI[k] = li * mDL; dRR[k] = rr * mDR; dRI[k] = ri * mDR
                                                            bLR[k] = lr * mBL; bLI[k] = li * mBL; bRR[k] = rr * mBR; bRI[k] = ri * mBR
                                                            oLR[k] = lr * mOL; oLI[k] = li * mOL; oRR[k] = rr * mOR; oRI[k] = ri * mOR
                                                        }

                                                        // High frequencies (> 11 kHz): split cymbal/air cleanly between drums & other
                                                        for (k in activeBins until spectrumSize) {
                                                            val cell = rowBase + k
                                                            val lr = patchLReal[cell]; val li = patchLImag[cell]
                                                            val rr = patchRReal[cell]; val ri = patchRImag[cell]
                                                            dLR[k] = lr * 0.5f; dLI[k] = li * 0.5f; dRR[k] = rr * 0.5f; dRI[k] = ri * 0.5f
                                                            bLR[k] = 0f; bLI[k] = 0f; bRR[k] = 0f; bRI[k] = 0f
                                                            oLR[k] = lr * 0.5f; oLI[k] = li * 0.5f; oRR[k] = rr * 0.5f; oRI[k] = ri * 0.5f
                                                        }

                                                        fftPlan.stereoRealInverse(dLR, dLI, dRR, dRI, 0, batchDrumsL[b], batchDrumsR[b])
                                                        fftPlan.stereoRealInverse(bLR, bLI, bRR, bRI, 0, batchBassL[b], batchBassR[b])
                                                        fftPlan.stereoRealInverse(oLR, oLI, oRR, oRI, 0, batchOtherL[b], batchOtherR[b])
                                                    }
                                                }
                                            }.awaitAll()
                                        }

                                        for (b in 0 until batchCount) {
                                            val t = batchStart + b
                                            val frameIdx = patchStartStft + t
                                            val sampleStart = frameIdx * hopSize - halfFft
                                            val fDL = batchDrumsL[b]; val fDR = batchDrumsR[b]
                                            val fBL = batchBassL[b]; val fBR = batchBassR[b]
                                            val fOL = batchOtherL[b]; val fOR = batchOtherR[b]

                                            for (i in 0 until fftSize) {
                                                val w = window[i]
                                                val idx = i * 2
                                                ringDrums[idx] += fDL[i] * w
                                                ringDrums[idx + 1] += fDR[i] * w
                                                ringBass[idx] += fBL[i] * w
                                                ringBass[idx + 1] += fBR[i] * w
                                                ringOther[idx] += fOL[i] * w
                                                ringOther[idx + 1] += fOR[i] * w
                                                ringNorm[i] += w * w
                                            }

                                            emitRingRange(sampleStart, hopSize)
                                            val remaining = fftSize - hopSize
                                            System.arraycopy(ringDrums, hopSize * 2, ringDrums, 0, remaining * 2)
                                            System.arraycopy(ringBass, hopSize * 2, ringBass, 0, remaining * 2)
                                            System.arraycopy(ringOther, hopSize * 2, ringOther, 0, remaining * 2)
                                            System.arraycopy(ringNorm, hopSize, ringNorm, 0, remaining)
                                            ringDrums.fill(0f, remaining * 2, fftSize * 2)
                                            ringBass.fill(0f, remaining * 2, fftSize * 2)
                                            ringOther.fill(0f, remaining * 2, fftSize * 2)
                                            ringNorm.fill(0f, remaining, fftSize)
                                        }

                                        batchStart += batchCount
                                    }

                                    onProgress(((patch + 1).toFloat() / numPatches).coerceIn(0f, 0.98f))
                                }

                                val finalOrigin = totalStftFrames * hopSize - halfFft
                                emitRingRange(finalOrigin, fftSize - hopSize)
                                drumsOut.flush()
                                bassOut.flush()
                                otherOut.flush()
                                voxOut.flush()
                            }
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            drumsFile.delete()
            bassFile.delete()
            otherFile.delete()
            voxFile.delete()
            throw e
        }

        onProgress(1f)
        val stemFiles = linkedMapOf(
            StemType.DRUMS to drumsFile,
            StemType.BASS to bassFile,
            StemType.OTHER to otherFile,
            StemType.VOCALS to voxFile
        )
        return SeparatedStems(
            title = audio.title,
            sampleRate = audio.sampleRate,
            frameCount = emittedFrames,
            durationMs = audio.durationMs,
            stemFiles = stemFiles,
            waveformPeaks = PcmFileIo.computeWaveformPeaks(audio.pcmFile),
            engineName = "$engineLabel (4-Stem)",
            isNeuralModel = true,
            processingTimeMs = System.currentTimeMillis() - startMs
        )
    }

    /**
     * Streaming waveform TFLite inference (`[1, N, 2]`, `[N, 2]`, `[1, 2, N]`) using direct buffers.
     */
    private suspend fun separateWaveform(
        interpreter: Interpreter,
        layout: TensorLayout,
        declaredChunkFrames: Int,
        audio: DecodedAudio,
        engineLabel: String,
        startMs: Long,
        onProgress: (Float) -> Unit
    ): SeparatedStems {
        val chunkFrames = if (declaredChunkFrames > 0) {
            declaredChunkFrames
        } else {
            (audio.sampleRate * 6).coerceIn(16384, 44100 * 8)
        }
        if (declaredChunkFrames <= 0) {
            val resizedShape = when (layout) {
                TensorLayout.BATCH_SAMPLES_CHANNELS -> intArrayOf(1, chunkFrames, 2)
                TensorLayout.SAMPLES_CHANNELS -> intArrayOf(chunkFrames, 2)
                TensorLayout.BATCH_CHANNELS_SAMPLES -> intArrayOf(1, 2, chunkFrames)
                TensorLayout.SPECTROGRAM_4D -> error("Handled separately")
            }
            interpreter.resizeInput(0, resizedShape)
            interpreter.allocateTensors()
        }

        val totalFrames = audio.frameCount
        val overlapFrames = (chunkFrames / 4).coerceAtMost(audio.sampleRate * 2)
        val hopFrames = (chunkFrames - overlapFrames).coerceAtLeast(1)
        val crossfade = buildCrossfadeWindow(chunkFrames, overlapFrames)

        val workDir = audio.pcmFile.parentFile ?: context.cacheDir
        val stamp = System.currentTimeMillis()
        val instFile = File(workDir, "inst_ai_$stamp.pcm")
        val voxFile = File(workDir, "vox_ai_$stamp.pcm")

        val outputCount = interpreter.outputTensorCount
        val (vocalOutIdx, accompOutIdx) = resolveOutputIndices(interpreter, outputCount)

        val tensorFloats = chunkFrames * 2
        val tensorBytes = tensorFloats * 4
        val inputBuf = ByteBuffer.allocateDirect(tensorBytes).order(ByteOrder.nativeOrder())
        val inputFloats = inputBuf.asFloatBuffer()
        val outputBufs = Array(outputCount) {
            ByteBuffer.allocateDirect(tensorBytes).order(ByteOrder.nativeOrder())
        }
        val outputFloats = Array(outputCount) { i -> outputBufs[i].asFloatBuffer() }

        val readChunk = FloatArray(tensorFloats)
        val accChunk = FloatArray(tensorFloats)
        val voxChunk = if (vocalOutIdx != null && vocalOutIdx != accompOutIdx) FloatArray(tensorFloats) else null
        val ringInst = FloatArray(tensorFloats)
        val ringVox = FloatArray(tensorFloats)
        val ringWeight = FloatArray(chunkFrames)
        val outBatch = FloatArray(tensorFloats)
        val byteScratch = ByteArray(16384)

        val totalChunks = if (totalFrames <= chunkFrames) 1 else ((totalFrames - 1) / hopFrames) + 1
        var emittedFrames = 0

        try {
            BufferedOutputStream(FileOutputStream(instFile), 64 * 1024).use { instOut ->
                BufferedOutputStream(FileOutputStream(voxFile), 64 * 1024).use { voxOut ->

                    fun flushFrames(count: Int) {
                        val toEmit = min(count, totalFrames - emittedFrames)
                        if (toEmit <= 0) return
                        for (f in 0 until toEmit) {
                            val invW = if (ringWeight[f] > 1e-6f) 1f / ringWeight[f] else 1f
                            outBatch[f * 2] = (ringInst[f * 2] * invW).coerceIn(-1f, 1f)
                            outBatch[f * 2 + 1] = (ringInst[f * 2 + 1] * invW).coerceIn(-1f, 1f)
                        }
                        PcmFileIo.writeFloatSamplesAsPcm16(instOut, outBatch, toEmit, byteScratch)
                        for (f in 0 until toEmit) {
                            val invW = if (ringWeight[f] > 1e-6f) 1f / ringWeight[f] else 1f
                            outBatch[f * 2] = (ringVox[f * 2] * invW).coerceIn(-1f, 1f)
                            outBatch[f * 2 + 1] = (ringVox[f * 2 + 1] * invW).coerceIn(-1f, 1f)
                        }
                        PcmFileIo.writeFloatSamplesAsPcm16(voxOut, outBatch, toEmit, byteScratch)
                        emittedFrames += toEmit
                    }

                    for (chunkIndex in 0 until totalChunks) {
                        currentCoroutineContext().ensureActive()
                        val startFrame = chunkIndex * hopFrames
                        if (startFrame >= totalFrames) break
                        val validFrames = min(chunkFrames, totalFrames - startFrame)
                        PcmFileIo.readRangeAsFloat(audio.pcmFile, startFrame, chunkFrames, readChunk)

                        inputFloats.rewind()
                        if (layout == TensorLayout.BATCH_CHANNELS_SAMPLES) {
                            for (f in 0 until chunkFrames) inputFloats.put(readChunk[f * 2])
                            for (f in 0 until chunkFrames) inputFloats.put(readChunk[f * 2 + 1])
                        } else {
                            inputFloats.put(readChunk)
                        }

                        inputBuf.rewind()
                        val outputMap = mutableMapOf<Int, Any>()
                        for (i in 0 until outputCount) {
                            outputBufs[i].rewind()
                            outputMap[i] = outputBufs[i]
                        }
                        interpreter.runForMultipleInputsOutputs(arrayOf<Any>(inputBuf), outputMap)

                        outputFloats[accompOutIdx].rewind()
                        outputFloats[accompOutIdx].get(accChunk)
                        if (voxChunk != null && vocalOutIdx != null) {
                            outputFloats[vocalOutIdx].rewind()
                            outputFloats[vocalOutIdx].get(voxChunk)
                        }

                        for (f in 0 until validFrames) {
                            val w = if (totalChunks == 1) 1f else crossfade[f]
                            val aL: Float
                            val aR: Float
                            val vL: Float
                            val vR: Float
                            if (layout == TensorLayout.BATCH_CHANNELS_SAMPLES) {
                                aL = accChunk[f]
                                aR = accChunk[chunkFrames + f]
                                vL = voxChunk?.get(f) ?: (readChunk[f * 2] - aL)
                                vR = voxChunk?.get(chunkFrames + f) ?: (readChunk[f * 2 + 1] - aR)
                            } else {
                                aL = accChunk[f * 2]
                                aR = accChunk[f * 2 + 1]
                                vL = voxChunk?.get(f * 2) ?: (readChunk[f * 2] - aL)
                                vR = voxChunk?.get(f * 2 + 1) ?: (readChunk[f * 2 + 1] - aR)
                            }
                            ringInst[f * 2] += aL * w
                            ringInst[f * 2 + 1] += aR * w
                            ringVox[f * 2] += vL * w
                            ringVox[f * 2 + 1] += vR * w
                            ringWeight[f] += w
                        }

                        flushFrames(hopFrames)
                        val rem = chunkFrames - hopFrames
                        System.arraycopy(ringInst, hopFrames * 2, ringInst, 0, rem * 2)
                        System.arraycopy(ringVox, hopFrames * 2, ringVox, 0, rem * 2)
                        System.arraycopy(ringWeight, hopFrames, ringWeight, 0, rem)
                        ringInst.fill(0f, rem * 2, chunkFrames * 2)
                        ringVox.fill(0f, rem * 2, chunkFrames * 2)
                        ringWeight.fill(0f, rem, chunkFrames)

                        onProgress(((chunkIndex + 1).toFloat() / totalChunks).coerceIn(0f, 0.98f))
                    }

                    flushFrames(chunkFrames - hopFrames)
                    instOut.flush()
                    voxOut.flush()
                }
            }
        } catch (e: Throwable) {
            instFile.delete()
            voxFile.delete()
            throw e
        }

        onProgress(1f)
        return SeparatedStems(
            title = audio.title,
            sampleRate = audio.sampleRate,
            frameCount = emittedFrames,
            durationMs = audio.durationMs,
            instrumentalFile = instFile,
            vocalsFile = voxFile,
            waveformPeaks = PcmFileIo.computeWaveformPeaks(instFile),
            engineName = engineLabel,
            isNeuralModel = true,
            processingTimeMs = System.currentTimeMillis() - startMs
        )
    }

    private fun loadModelBuffer(source: TFLiteModelSource): MappedByteBuffer {
        return when (source) {
            is TFLiteModelSource.Asset -> {
                context.assets.openFd(source.assetPath).use { afd ->
                    FileInputStream(afd.fileDescriptor).use { fis ->
                        fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
                    }
                }
            }
            is TFLiteModelSource.LocalFile -> {
                FileInputStream(source.file).use { fis ->
                    fis.channel.map(FileChannel.MapMode.READ_ONLY, 0L, source.file.length())
                }
            }
        }
    }

    private fun resolveInputLayout(shape: IntArray): Pair<TensorLayout, Int> {
        return when {
            shape.size == 4 && shape[3] == 2 -> TensorLayout.SPECTROGRAM_4D to shape[1]
            shape.size == 3 && shape[2] == 2 -> TensorLayout.BATCH_SAMPLES_CHANNELS to shape[1]
            shape.size == 3 && shape[1] == 2 -> TensorLayout.BATCH_CHANNELS_SAMPLES to shape[2]
            shape.size == 2 && shape[1] == 2 -> TensorLayout.SAMPLES_CHANNELS to shape[0]
            else -> throw IllegalArgumentException(
                "Unsupported TFLite input tensor shape ${shape.contentToString()}. " +
                    "Expected spectrogram [1, 512, 1024, 2] or stereo waveform [1, N, 2], [N, 2], or [1, 2, N]."
            )
        }
    }

    private fun resolveOutputIndices(interpreter: Interpreter, outputCount: Int): Pair<Int?, Int> {
        if (outputCount <= 1) return null to 0
        var vocalIdx: Int? = null
        var accompIdx: Int? = null
        var slot0Idx: Int? = null
        var slot1Idx: Int? = null
        for (i in 0 until outputCount) {
            val tensorName = interpreter.getOutputTensor(i).name().lowercase()
            when {
                tensorName.contains("accomp") || tensorName.contains("inst") || tensorName.contains("music") -> {
                    accompIdx = i
                }
                tensorName.contains("vocal") || tensorName.contains("voice") -> {
                    vocalIdx = i
                }
            }
            if (tensorName.endsWith(":0")) slot0Idx = i
            if (tensorName.endsWith(":1")) slot1Idx = i
        }
        val finalVocal = vocalIdx ?: slot0Idx ?: if (accompIdx == 0) 1 else 0
        val finalAccomp = accompIdx ?: slot1Idx ?: if (finalVocal == 1) 0 else 1
        return finalVocal to finalAccomp
    }

    /**
     * Resolves 4-stem output tensor indices (`vocals`, `drums`, `bass`, `other`).
     * Supports both explicit tensor names and SavedModel slot suffixes (`:0`..`:3`) matching
     * Spleeter 4-stems export order `[:0=vocals, :1=drums, :2=bass, :3=other]`.
     */
    private fun resolveFourStemOutputIndices(interpreter: Interpreter, outputCount: Int): Map<StemType, Int> {
        val byName = mutableMapOf<StemType, Int>()
        val bySlot = mutableMapOf<Int, Int>()
        for (i in 0 until outputCount) {
            val name = interpreter.getOutputTensor(i).name().lowercase()
            when {
                name.contains("vocal") || name.contains("voice") -> byName[StemType.VOCALS] = i
                name.contains("drum") -> byName[StemType.DRUMS] = i
                name.contains("bass") -> byName[StemType.BASS] = i
                name.contains("other") || name.contains("accomp") -> byName[StemType.OTHER] = i
            }
            val colonIdx = name.lastIndexOf(':')
            if (colonIdx >= 0) {
                name.substring(colonIdx + 1).toIntOrNull()?.let { slot -> bySlot[slot] = i }
            }
        }
        return mapOf(
            StemType.VOCALS to (byName[StemType.VOCALS] ?: bySlot[0] ?: 0),
            StemType.DRUMS to (byName[StemType.DRUMS] ?: bySlot[1] ?: 1),
            StemType.BASS to (byName[StemType.BASS] ?: bySlot[2] ?: 2),
            StemType.OTHER to (byName[StemType.OTHER] ?: bySlot[3] ?: 3)
        )
    }

    private fun buildCrossfadeWindow(chunkFrames: Int, overlapFrames: Int): FloatArray {
        val window = FloatArray(chunkFrames) { 1f }
        if (overlapFrames <= 0) return window
        val fadeLen = overlapFrames.coerceAtMost(chunkFrames / 2)
        for (i in 0 until fadeLen) {
            val fadeIn = (0.5 * (1.0 - cos(PI * (i + 1) / (fadeLen + 1)))).toFloat()
            window[i] = fadeIn
            window[chunkFrames - 1 - i] = fadeIn
        }
        return window
    }
}
