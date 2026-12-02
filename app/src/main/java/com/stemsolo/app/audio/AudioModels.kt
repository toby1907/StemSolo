package com.stemsolo.app.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class SeparationStage {
    DECODING,
    SEPARATING,
    FINALIZING
}

enum class StemType(val key: String, val label: String, val subtitle: String) {
    INSTRUMENTS("instrumental", "Instruments", "Drums, bass, guitars, synths & accompaniment"),
    DRUMS("drums", "Drums", "Kick, snare, hi-hats & percussion"),
    BASS("bass", "Bass", "Bass guitar, 808s & low end"),
    OTHER("other", "Other", "Guitars, keys, synths & melodies"),
    VOCALS("vocals", "Vocals", "Lead vocals & vocal harmonies");

    companion object {
        val FOUR_STEM_ORDER: List<StemType> = listOf(DRUMS, BASS, OTHER, VOCALS)
        val TWO_STEM_ORDER: List<StemType> = listOf(INSTRUMENTS, VOCALS)

        fun fromKey(key: String): StemType? = entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

enum class MixPreset {
    INSTRUMENTS_ONLY,
    ORIGINAL,
    VOCALS_ONLY,
    DRUMS_ONLY,
    BASS_ONLY,
    OTHER_ONLY
}

enum class EnginePreference {
    AUTO,
    TFLITE_MODEL,
    SPECTRAL_DSP
}

enum class LibraryFilter(val label: String) {
    ALL("All"),
    FOUR_STEM("4-Stem"),
    COVERS("Covers");

    fun matches(track: SavedTrack): Boolean = when (this) {
        ALL -> true
        FOUR_STEM -> track.isFourStem
        COVERS -> track.hasVocalTake
    }
}

enum class ExportFormat(
    val extension: String,
    val mimeType: String,
    val title: String,
    val subtitle: String
) {
    M4A(
        extension = "m4a",
        mimeType = "audio/mp4",
        title = "Compact M4A (AAC 192 kbps)",
        subtitle = "~8x smaller • ideal for sharing & phones"
    ),
    WAV(
        extension = "wav",
        mimeType = "audio/wav",
        title = "Lossless WAV (16-bit PCM)",
        subtitle = "Uncompressed studio audio • ideal for DAWs"
    );

    fun estimateBytes(durationMs: Long, sampleRate: Int): Long {
        val seconds = (durationMs.coerceAtLeast(1000L) / 1000.0)
        return when (this) {
            M4A -> (seconds * (192_000.0 / 8.0)).toLong()
            WAV -> (seconds * sampleRate.coerceAtLeast(8000) * PcmFileIo.BYTES_PER_FRAME).toLong() + 44L
        }
    }
}

/**
 * Disk-backed decoded stereo 16-bit little-endian PCM track.
 */
data class DecodedAudio(
    val title: String,
    val sampleRate: Int,
    val originalChannels: Int,
    val pcmFile: File,
    val frameCount: Int,
    val durationMs: Long
)

/**
 * Disk-backed separated stereo 16-bit little-endian PCM stems (supports both 2-stem and 4-stem).
 */
data class SeparatedStems(
    val title: String,
    val sampleRate: Int,
    val frameCount: Int,
    val durationMs: Long,
    val stemFiles: Map<StemType, File>,
    /** Normalized amplitude envelope [0f..1f] for waveform rendering. */
    val waveformPeaks: List<Float>,
    val engineName: String,
    val isNeuralModel: Boolean,
    val processingTimeMs: Long
) {
    /** Convenience constructor for 2-stem engines and tests. */
    constructor(
        title: String,
        sampleRate: Int,
        frameCount: Int,
        durationMs: Long,
        instrumentalFile: File,
        vocalsFile: File,
        waveformPeaks: List<Float>,
        engineName: String,
        isNeuralModel: Boolean,
        processingTimeMs: Long
    ) : this(
        title = title,
        sampleRate = sampleRate,
        frameCount = frameCount,
        durationMs = durationMs,
        stemFiles = linkedMapOf(
            StemType.INSTRUMENTS to instrumentalFile,
            StemType.VOCALS to vocalsFile
        ),
        waveformPeaks = waveformPeaks,
        engineName = engineName,
        isNeuralModel = isNeuralModel,
        processingTimeMs = processingTimeMs
    )

    val isFourStem: Boolean
        get() = StemType.DRUMS in stemFiles && StemType.BASS in stemFiles && StemType.OTHER in stemFiles

    val orderedStems: List<StemType>
        get() = if (isFourStem) {
            StemType.FOUR_STEM_ORDER.filter { it in stemFiles }
        } else {
            StemType.TWO_STEM_ORDER.filter { it in stemFiles } +
                stemFiles.keys.filter { it !in StemType.TWO_STEM_ORDER }
        }

    val instrumentalFile: File
        get() = stemFiles[StemType.INSTRUMENTS]
            ?: stemFiles[StemType.OTHER]
            ?: stemFiles.values.first()

    val vocalsFile: File
        get() = stemFiles[StemType.VOCALS] ?: stemFiles.values.last()
}

data class SeparationProgress(
    val stage: SeparationStage,
    val fraction: Float,
    val statusText: String
)

/**
 * Helpers for reading/writing stereo 16-bit little-endian PCM files (4 bytes per stereo frame).
 */
object PcmFileIo {

    const val BYTES_PER_FRAME = 4 // 2 channels * 2 bytes (16-bit LE)

    fun writeFloatSamplesAsPcm16(
        out: BufferedOutputStream,
        stereoFloats: FloatArray,
        frameCount: Int,
        byteScratch: ByteArray = ByteArray(16384)
    ) {
        var sampleOffset = 0
        val totalSamples = frameCount * 2
        while (sampleOffset < totalSamples) {
            var bp = 0
            while (sampleOffset < totalSamples && bp + 1 < byteScratch.size) {
                val clamped = stereoFloats[sampleOffset++].coerceIn(-1f, 1f)
                val s = (clamped * 32767f).roundToInt().coerceIn(-32768, 32767)
                byteScratch[bp++] = (s and 0xFF).toByte()
                byteScratch[bp++] = ((s shr 8) and 0xFF).toByte()
            }
            out.write(byteScratch, 0, bp)
        }
    }

    fun writeFloatArrayToFile(file: File, stereoFloats: FloatArray) {
        BufferedOutputStream(FileOutputStream(file), 64 * 1024).use { out ->
            writeFloatSamplesAsPcm16(out, stereoFloats, stereoFloats.size / 2)
            out.flush()
        }
    }

    fun readFileToFloatArray(file: File): FloatArray {
        val totalFrames = (file.length() / BYTES_PER_FRAME).toInt()
        val result = FloatArray(totalFrames * 2)
        readRangeAsFloat(file, 0, totalFrames, result)
        return result
    }

    fun readRangeAsFloat(
        file: File,
        startFrame: Int,
        frameCount: Int,
        dst: FloatArray
    ) {
        val fileFrames = (file.length() / BYTES_PER_FRAME).toInt()
        val available = (fileFrames - startFrame).coerceIn(0, frameCount)
        if (available <= 0) {
            dst.fill(0f, 0, min(dst.size, frameCount * 2))
            return
        }
        val byteBuf = ByteArray(min(available, 8192) * BYTES_PER_FRAME)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(startFrame.toLong() * BYTES_PER_FRAME)
            var framesRead = 0
            while (framesRead < available) {
                val toReadFrames = min(available - framesRead, byteBuf.size / BYTES_PER_FRAME)
                val toReadBytes = toReadFrames * BYTES_PER_FRAME
                val actuallyRead = raf.read(byteBuf, 0, toReadBytes)
                if (actuallyRead <= 0) break
                val gotFrames = actuallyRead / BYTES_PER_FRAME
                for (f in 0 until gotFrames) {
                    val bi = f * 4
                    val loL = byteBuf[bi].toInt() and 0xFF
                    val hiL = byteBuf[bi + 1].toInt()
                    val sL = (hiL shl 8) or loL
                    val loR = byteBuf[bi + 2].toInt() and 0xFF
                    val hiR = byteBuf[bi + 3].toInt()
                    val sR = (hiR shl 8) or loR
                    val di = (framesRead + f) * 2
                    dst[di] = sL / 32768f
                    dst[di + 1] = sR / 32768f
                }
                framesRead += gotFrames
            }
            if (framesRead < frameCount) {
                dst.fill(0f, framesRead * 2, min(dst.size, frameCount * 2))
            }
        }
    }

    fun computeWaveformPeaks(pcmFile: File, barCount: Int = 96): List<Float> {
        val totalFrames = (pcmFile.length() / BYTES_PER_FRAME).toInt()
        if (totalFrames <= 0 || barCount <= 0) return List(barCount.coerceAtLeast(1)) { 0.1f }

        val rawPeaks = FloatArray(barCount)
        var maxPeak = 1e-6f
        val chunkFrames = 4096
        val buf = ByteArray(chunkFrames * BYTES_PER_FRAME)
        val sumSq = DoubleArray(barCount)
        val counts = IntArray(barCount)

        BufferedInputStream(FileInputStream(pcmFile), 64 * 1024).use { input ->
            var frameIndex = 0
            while (frameIndex < totalFrames) {
                val readBytes = input.read(buf)
                if (readBytes <= 0) break
                val frames = readBytes / BYTES_PER_FRAME
                val stride = (totalFrames / (barCount * 64)).coerceAtLeast(1)
                var f = 0
                while (f < frames) {
                    val globalFrame = frameIndex + f
                    val bar = ((globalFrame.toLong() * barCount) / totalFrames)
                        .toInt()
                        .coerceIn(0, barCount - 1)
                    val bi = f * 4
                    val sL = ((buf[bi + 1].toInt() shl 8) or (buf[bi].toInt() and 0xFF)) / 32768f
                    val sR = ((buf[bi + 3].toInt() shl 8) or (buf[bi + 2].toInt() and 0xFF)) / 32768f
                    val mono = 0.5f * (sL + sR)
                    sumSq[bar] += mono * mono
                    counts[bar]++
                    f += stride
                }
                frameIndex += frames
            }
        }

        for (bar in 0 until barCount) {
            val rms = if (counts[bar] > 0) sqrt(sumSq[bar] / counts[bar]).toFloat() else 0f
            rawPeaks[bar] = rms
            if (rms > maxPeak) maxPeak = rms
        }

        return rawPeaks.map { peak -> (peak / maxPeak).coerceIn(0.08f, 1f) }
    }
}
