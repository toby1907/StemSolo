package com.stemsolo.app.audio

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Exports or shares the active multi-stem mix as either compact **M4A (192 kbps AAC-LC)**
 * or lossless **WAV (16-bit PCM)** using streaming buffers (< 256 KB RAM).
 */
object AudioExporter {

    private const val EXPORT_M4A_BITRATE = 192_000

    /**
     * Streams and mixes active 16-bit stereo PCM stems (plus an optional latency-aligned vocal
     * overdub take) into a single 16-bit stereo PCM file.
     * Pure JVM-safe so it can be unit tested directly.
     */
    fun mixToPcm16File(
        stemsWithGains: List<Pair<File, Float>>,
        frameCount: Int,
        outputPcmFile: File,
        vocalOverdub: VocalOverdubInput? = null,
        sampleRate: Int = 44100,
        masterEq: MasterEqSettings = MasterEqSettings()
    ): Int {
        val active = stemsWithGains.filter { it.second > 0.001f && it.first.isFile }
        val activeOverdub = vocalOverdub?.takeIf { it.gain > 0.001f && it.pcmFile.isFile }
        val safeFrames = when {
            active.isEmpty() && activeOverdub == null -> 0
            active.isEmpty() -> frameCount.coerceAtLeast(0)
            else -> min(
                frameCount.coerceAtLeast(0),
                active.minOf { (it.first.length() / PcmFileIo.BYTES_PER_FRAME).toInt() }
            )
        }

        BufferedOutputStream(FileOutputStream(outputPcmFile), 64 * 1024).use { out ->
            if (safeFrames <= 0) {
                out.flush()
                return 0
            }

            if (masterEq.isFlat && activeOverdub == null && active.size == 1 && active[0].second in 0.999f..1.001f) {
                val totalBytes = safeFrames * PcmFileIo.BYTES_PER_FRAME
                val buf = ByteArray(64 * 1024)
                var remaining = totalBytes
                BufferedInputStream(FileInputStream(active[0].first), 64 * 1024).use { input ->
                    while (remaining > 0) {
                        val r = input.read(buf, 0, min(buf.size, remaining))
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        remaining -= r
                    }
                }
                out.flush()
                return safeFrames
            }

            val chunkFrames = 4096
            val chunkBytes = chunkFrames * PcmFileIo.BYTES_PER_FRAME
            val outBuf = ByteArray(chunkBytes)
            val streams = active.map { BufferedInputStream(FileInputStream(it.first), 32 * 1024) }
            val inBufs = Array(active.size) { ByteArray(chunkBytes) }
            val gains = FloatArray(active.size) { active[it].second }
            val overdubRaf = activeOverdub?.let { RandomAccessFile(it.pcmFile, "r") }
            val overdubFramesTotal = activeOverdub?.let { (it.pcmFile.length() / PcmFileIo.BYTES_PER_FRAME).toInt() } ?: 0
            val overdubBuf = if (activeOverdub != null) ByteArray(chunkBytes) else null
            val vocalFx = if (activeOverdub != null && !activeOverdub.fxSettings.isBypassed) {
                VocalFxProcessor(sampleRate).apply { configure(activeOverdub.fxSettings) }
            } else {
                null
            }
            val eqProcessor = if (!masterEq.isFlat) {
                MasterEqProcessor(sampleRate).apply { configure(masterEq) }
            } else {
                null
            }
            val reverbTailFrames = if (vocalFx != null) {
                (sampleRate * VocalFxProcessor.REVERB_TAIL_SECONDS).toInt()
            } else {
                0
            }

            try {
                var songFrameCursor = 0
                var remainingFrames = safeFrames
                while (remainingFrames > 0) {
                    val thisChunkFrames = min(chunkFrames, remainingFrames)
                    val thisChunkBytes = thisChunkFrames * PcmFileIo.BYTES_PER_FRAME

                    for (s in streams.indices) {
                        readFully(streams[s], inBufs[s], thisChunkBytes)
                    }

                    var ovStart = -1
                    var ovEnd = -1
                    var fxWindowActive = false
                    if (activeOverdub != null && overdubRaf != null && overdubBuf != null) {
                        val takeStartInSong = activeOverdub.startFrame + activeOverdub.latencyOffsetFrames
                        val tailEndInSong = takeStartInSong + overdubFramesTotal + reverbTailFrames
                        fxWindowActive = (songFrameCursor + thisChunkFrames) > takeStartInSong && songFrameCursor < tailEndInSong

                        val overlap = RecordingAlignment.computeChunkOverlap(
                            chunkStartSongFrame = songFrameCursor,
                            chunkFrameCount = thisChunkFrames,
                            recordingStartFrame = activeOverdub.startFrame,
                            latencyOffsetFrames = activeOverdub.latencyOffsetFrames,
                            takeTotalFrames = overdubFramesTotal
                        )
                        if (overlap != null) {
                            val (localOffset, fileStartFrame, overlapFrames) = overlap
                            val seekPos = fileStartFrame.toLong() * PcmFileIo.BYTES_PER_FRAME
                            val bytesNeeded = overlapFrames * PcmFileIo.BYTES_PER_FRAME
                            if (seekPos < overdubRaf.length()) {
                                overdubRaf.seek(seekPos)
                                val readOv = readRafFully(overdubRaf, overdubBuf, bytesNeeded)
                                val gotOvFrames = readOv / PcmFileIo.BYTES_PER_FRAME
                                if (gotOvFrames > 0) {
                                    ovStart = localOffset
                                    ovEnd = localOffset + gotOvFrames
                                }
                            }
                        }
                    }

                    val useGlueSoftClip = fxWindowActive && vocalFx != null && activeOverdub?.fxSettings?.mixGlueEnabled == true

                    for (f in 0 until thisChunkFrames) {
                        val bi = f * 4
                        var sumL = 0f
                        var sumR = 0f
                        for (s in streams.indices) {
                            val b = inBufs[s]
                            val g = gains[s]
                            val l = (b[bi + 1].toInt() shl 8) or (b[bi].toInt() and 0xFF)
                            val r = (b[bi + 3].toInt() shl 8) or (b[bi + 2].toInt() and 0xFF)
                            sumL += l * g
                            sumR += r * g
                        }
                        if (activeOverdub != null && overdubBuf != null && fxWindowActive) {
                            if (vocalFx != null) {
                                val inL: Float
                                val inR: Float
                                if (f in ovStart until ovEnd) {
                                    val obi = (f - ovStart) * 4
                                    inL = ((overdubBuf[obi + 1].toInt() shl 8) or (overdubBuf[obi].toInt() and 0xFF)) / 32768f
                                    inR = ((overdubBuf[obi + 3].toInt() shl 8) or (overdubBuf[obi + 2].toInt() and 0xFF)) / 32768f
                                } else {
                                    inL = 0f
                                    inR = 0f
                                }
                                vocalFx.processSample(inL, inR)
                                val duck = vocalFx.backingDuckGain
                                sumL *= duck
                                sumR *= duck
                                sumL += vocalFx.outL * 32768f * activeOverdub.gain
                                sumR += vocalFx.outR * 32768f * activeOverdub.gain
                            } else if (f in ovStart until ovEnd) {
                                val obi = (f - ovStart) * 4
                                val ol = (overdubBuf[obi + 1].toInt() shl 8) or (overdubBuf[obi].toInt() and 0xFF)
                                val or = (overdubBuf[obi + 3].toInt() shl 8) or (overdubBuf[obi + 2].toInt() and 0xFF)
                                sumL += ol * activeOverdub.gain
                                sumR += or * activeOverdub.gain
                            }
                        }
                        if (eqProcessor != null) {
                            eqProcessor.processSample(sumL / 32768f, sumR / 32768f)
                            sumL = eqProcessor.outL * 32767f
                            sumR = eqProcessor.outR * 32767f
                        }
                        if (useGlueSoftClip) {
                            sumL = VocalFxProcessor.softClip(sumL / 32768f) * 32767f
                            sumR = VocalFxProcessor.softClip(sumR / 32768f) * 32767f
                        }
                        val outL = sumL.roundToInt().coerceIn(-32768, 32767)
                        val outR = sumR.roundToInt().coerceIn(-32768, 32767)
                        outBuf[bi] = (outL and 0xFF).toByte()
                        outBuf[bi + 1] = ((outL shr 8) and 0xFF).toByte()
                        outBuf[bi + 2] = (outR and 0xFF).toByte()
                        outBuf[bi + 3] = ((outR shr 8) and 0xFF).toByte()
                    }

                    out.write(outBuf, 0, thisChunkBytes)
                    songFrameCursor += thisChunkFrames
                    remainingFrames -= thisChunkFrames
                }
                out.flush()
            } finally {
                try { overdubRaf?.close() } catch (_: Exception) {}
                streams.forEach { try { it.close() } catch (_: Exception) {} }
            }
        }
        return safeFrames
    }

    /**
     * Exports the current mix directly to a Storage Access Framework destination [Uri].
     */
    fun exportToUri(
        context: Context,
        stemsWithGains: List<Pair<File, Float>>,
        frameCount: Int,
        sampleRate: Int,
        format: ExportFormat,
        destinationUri: Uri,
        vocalOverdub: VocalOverdubInput? = null,
        masterEq: MasterEqSettings = MasterEqSettings()
    ) {
        when (format) {
            ExportFormat.WAV -> {
                context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                    WavFileWriter.writeMixedPcm16Files(out, stemsWithGains, frameCount, sampleRate, vocalOverdub, masterEq)
                } ?: throw IllegalStateException("Could not open destination file for writing.")
            }

            ExportFormat.M4A -> {
                val tempDir = File(context.cacheDir, "export_tmp").apply { if (!exists()) mkdirs() }
                val stamp = System.currentTimeMillis()
                val tempM4a = File(tempDir, "export_$stamp.m4a")
                try {
                    encodeMixToM4a(stemsWithGains, frameCount, sampleRate, tempDir, tempM4a, vocalOverdub, masterEq)
                    context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                        BufferedInputStream(FileInputStream(tempM4a), 64 * 1024).use { input ->
                            input.copyTo(out, bufferSize = 64 * 1024)
                        }
                        out.flush()
                    } ?: throw IllegalStateException("Could not open destination file for writing.")
                } finally {
                    tempM4a.delete()
                }
            }
        }
    }

    /**
     * Renders the current mix to `cacheDir/shared_exports/<fileName>` and returns a FileProvider
     * `content://` URI ready for Android's native Share Sheet (`Intent.ACTION_SEND`).
     */
    fun prepareShareUri(
        context: Context,
        stemsWithGains: List<Pair<File, Float>>,
        frameCount: Int,
        sampleRate: Int,
        format: ExportFormat,
        fileName: String,
        vocalOverdub: VocalOverdubInput? = null,
        masterEq: MasterEqSettings = MasterEqSettings()
    ): Uri {
        val shareDir = File(context.cacheDir, "shared_exports").apply { if (!exists()) mkdirs() }
        // Clean up older shared exports so cache doesn't grow over time
        shareDir.listFiles()?.forEach { it.delete() }

        val outFile = File(shareDir, fileName)
        when (format) {
            ExportFormat.WAV -> {
                FileOutputStream(outFile).use { out ->
                    WavFileWriter.writeMixedPcm16Files(out, stemsWithGains, frameCount, sampleRate, vocalOverdub, masterEq)
                }
            }

            ExportFormat.M4A -> {
                val tempDir = File(context.cacheDir, "export_tmp").apply { if (!exists()) mkdirs() }
                encodeMixToM4a(stemsWithGains, frameCount, sampleRate, tempDir, outFile, vocalOverdub, masterEq)
            }
        }

        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile
        )
    }

    private fun encodeMixToM4a(
        stemsWithGains: List<Pair<File, Float>>,
        frameCount: Int,
        sampleRate: Int,
        tempDir: File,
        outM4aFile: File,
        vocalOverdub: VocalOverdubInput? = null,
        masterEq: MasterEqSettings = MasterEqSettings()
    ) {
        val active = stemsWithGains.filter { it.second > 0.001f && it.first.isFile }
        val activeOverdub = vocalOverdub?.takeIf { it.gain > 0.001f && it.pcmFile.isFile }
        if (active.isEmpty() && activeOverdub == null) {
            throw IllegalStateException("All stems are muted — turn up at least one stem before exporting.")
        }

        val codec = AacM4aCodec(bitRate = EXPORT_M4A_BITRATE)
        if (masterEq.isFlat && activeOverdub == null && active.size == 1 && active[0].second in 0.999f..1.001f) {
            // Fast path: encode single stem PCM directly without extra mix copy
            codec.encodePcm16(active[0].first, sampleRate, outM4aFile)
            return
        }

        val tempPcm = File(tempDir, "mix_${System.currentTimeMillis()}.pcm")
        try {
            val mixedFrames = mixToPcm16File(active, frameCount, tempPcm, activeOverdub, sampleRate, masterEq)
            if (mixedFrames <= 0) {
                throw IllegalStateException("No audio frames available to export.")
            }
            codec.encodePcm16(tempPcm, sampleRate, outM4aFile)
        } finally {
            tempPcm.delete()
        }
    }

    private fun readRafFully(raf: RandomAccessFile, dst: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val r = raf.read(dst, total, length - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    private fun readFully(input: InputStream, dst: ByteArray, length: Int) {
        var total = 0
        while (total < length) {
            val r = input.read(dst, total, length - total)
            if (r <= 0) {
                dst.fill(0, total, length)
                break
            }
            total += r
        }
    }
}
