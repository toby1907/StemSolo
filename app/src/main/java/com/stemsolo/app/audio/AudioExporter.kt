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
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Exports or shares the active multi-stem mix as either compact **M4A (192 kbps AAC-LC)**
 * or lossless **WAV (16-bit PCM)** using streaming buffers (< 256 KB RAM).
 */
object AudioExporter {

    private const val EXPORT_M4A_BITRATE = 192_000

    /**
     * Streams and mixes active 16-bit stereo PCM stems into a single 16-bit stereo PCM file.
     * Pure JVM-safe so it can be unit tested directly.
     */
    fun mixToPcm16File(
        stemsWithGains: List<Pair<File, Float>>,
        frameCount: Int,
        outputPcmFile: File
    ): Int {
        val active = stemsWithGains.filter { it.second > 0.001f && it.first.isFile }
        val safeFrames = if (active.isEmpty()) {
            0
        } else {
            min(
                frameCount.coerceAtLeast(0),
                active.minOf { (it.first.length() / PcmFileIo.BYTES_PER_FRAME).toInt() }
            )
        }

        BufferedOutputStream(FileOutputStream(outputPcmFile), 64 * 1024).use { out ->
            if (safeFrames <= 0) {
                out.flush()
                return 0
            }

            if (active.size == 1 && active[0].second in 0.999f..1.001f) {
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

            try {
                var remainingFrames = safeFrames
                while (remainingFrames > 0) {
                    val thisChunkFrames = min(chunkFrames, remainingFrames)
                    val thisChunkBytes = thisChunkFrames * PcmFileIo.BYTES_PER_FRAME

                    for (s in streams.indices) {
                        readFully(streams[s], inBufs[s], thisChunkBytes)
                    }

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
                        val outL = sumL.roundToInt().coerceIn(-32768, 32767)
                        val outR = sumR.roundToInt().coerceIn(-32768, 32767)
                        outBuf[bi] = (outL and 0xFF).toByte()
                        outBuf[bi + 1] = ((outL shr 8) and 0xFF).toByte()
                        outBuf[bi + 2] = (outR and 0xFF).toByte()
                        outBuf[bi + 3] = ((outR shr 8) and 0xFF).toByte()
                    }

                    out.write(outBuf, 0, thisChunkBytes)
                    remainingFrames -= thisChunkFrames
                }
                out.flush()
            } finally {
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
        destinationUri: Uri
    ) {
        when (format) {
            ExportFormat.WAV -> {
                context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                    WavFileWriter.writeMixedPcm16Files(out, stemsWithGains, frameCount, sampleRate)
                } ?: throw IllegalStateException("Could not open destination file for writing.")
            }

            ExportFormat.M4A -> {
                val tempDir = File(context.cacheDir, "export_tmp").apply { if (!exists()) mkdirs() }
                val stamp = System.currentTimeMillis()
                val tempM4a = File(tempDir, "export_$stamp.m4a")
                try {
                    encodeMixToM4a(stemsWithGains, frameCount, sampleRate, tempDir, tempM4a)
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
        fileName: String
    ): Uri {
        val shareDir = File(context.cacheDir, "shared_exports").apply { if (!exists()) mkdirs() }
        // Clean up older shared exports so cache doesn't grow over time
        shareDir.listFiles()?.forEach { it.delete() }

        val outFile = File(shareDir, fileName)
        when (format) {
            ExportFormat.WAV -> {
                FileOutputStream(outFile).use { out ->
                    WavFileWriter.writeMixedPcm16Files(out, stemsWithGains, frameCount, sampleRate)
                }
            }

            ExportFormat.M4A -> {
                val tempDir = File(context.cacheDir, "export_tmp").apply { if (!exists()) mkdirs() }
                encodeMixToM4a(stemsWithGains, frameCount, sampleRate, tempDir, outFile)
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
        outM4aFile: File
    ) {
        val active = stemsWithGains.filter { it.second > 0.001f && it.first.isFile }
        if (active.isEmpty()) {
            throw IllegalStateException("All stems are muted — turn up at least one stem before exporting.")
        }

        val codec = AacM4aCodec(bitRate = EXPORT_M4A_BITRATE)
        if (active.size == 1 && active[0].second in 0.999f..1.001f) {
            // Fast path: encode single stem PCM directly without extra mix copy
            codec.encodePcm16(active[0].first, sampleRate, outM4aFile)
            return
        }

        val tempPcm = File(tempDir, "mix_${System.currentTimeMillis()}.pcm")
        try {
            val mixedFrames = mixToPcm16File(active, frameCount, tempPcm)
            if (mixedFrames <= 0) {
                throw IllegalStateException("No audio frames available to export.")
            }
            codec.encodePcm16(tempPcm, sampleRate, outM4aFile)
        } finally {
            tempPcm.delete()
        }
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
