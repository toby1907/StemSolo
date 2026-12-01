package com.stemsolo.app.audio

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Locale
import java.util.Properties
import java.util.UUID

data class SavedTrack(
    val id: String,
    val title: String,
    val sampleRate: Int,
    val frameCount: Int,
    val durationMs: Long,
    val engineName: String,
    val isNeuralModel: Boolean,
    val processingTimeMs: Long,
    val createdAtMs: Long,
    val sizeBytes: Long,
    val isCompressed: Boolean,
    val waveformPeaks: List<Float>,
    val instrumentalFile: File,
    val vocalsFile: File
) {
    fun toSeparatedStems(
        playableInstrumentalFile: File = instrumentalFile,
        playableVocalsFile: File = vocalsFile,
        playableFrameCount: Int = frameCount
    ): SeparatedStems = SeparatedStems(
        title = title,
        sampleRate = sampleRate,
        frameCount = playableFrameCount,
        durationMs = durationMs,
        instrumentalFile = playableInstrumentalFile,
        vocalsFile = playableVocalsFile,
        waveformPeaks = waveformPeaks,
        engineName = engineName,
        isNeuralModel = isNeuralModel,
        processingTimeMs = processingTimeMs
    )
}

/**
 * Persists separated instrumental & vocal stems inside an app-private directory.
 *
 * When a [StemAudioCodec] (such as [AacM4aCodec]) is supplied, stems are compressed to AAC `.m4a`
 * (~9x-11x smaller than raw 16-bit PCM) and decoded on-demand into a single-song playback cache.
 */
class TrackLibraryRepository(
    private val libraryRoot: File,
    private val stemCodec: StemAudioCodec? = null
) {

    init {
        if (!libraryRoot.exists()) {
            libraryRoot.mkdirs()
        }
    }

    /**
     * Saves [stems] into a permanent library folder.
     *
     * When [stemCodec] is configured, encodes [stems.instrumentalFile] and [stems.vocalsFile]
     * to compressed files (leaving the original PCM files untouched so the caller can keep playing
     * them immediately without decoding again). If encoding fails or no codec is set, falls back
     * to saving raw PCM files.
     */
    fun save(
        stems: SeparatedStems,
        createdAtMs: Long = System.currentTimeMillis(),
        onProgress: (Float) -> Unit = {}
    ): SavedTrack {
        if (!libraryRoot.exists()) libraryRoot.mkdirs()

        val id = "${createdAtMs}_${UUID.randomUUID().toString().take(8)}"
        val trackDir = File(libraryRoot, id).apply { mkdirs() }

        try {
            var compressed = false
            var dstInst = File(trackDir, FILE_INSTRUMENTAL_PCM)
            var dstVox = File(trackDir, FILE_VOCALS_PCM)

            val codec = stemCodec
            if (codec != null) {
                val encInst = File(trackDir, "instrumental.${codec.fileExtension}")
                val encVox = File(trackDir, "vocals.${codec.fileExtension}")
                val encodedOk = try {
                    codec.encodePcm16(stems.instrumentalFile, stems.sampleRate, encInst) { p ->
                        onProgress(p * 0.5f)
                    }
                    codec.encodePcm16(stems.vocalsFile, stems.sampleRate, encVox) { p ->
                        onProgress(0.5f + p * 0.5f)
                    }
                    encInst.length() > 0L && encVox.length() > 0L
                } catch (_: Throwable) {
                    encInst.delete()
                    encVox.delete()
                    false
                }
                if (encodedOk) {
                    dstInst = encInst
                    dstVox = encVox
                    compressed = true
                }
            }

            if (!compressed) {
                copyFile(stems.instrumentalFile, dstInst)
                copyFile(stems.vocalsFile, dstVox)
            }

            val props = Properties().apply {
                setProperty(KEY_ID, id)
                setProperty(KEY_TITLE, stems.title)
                setProperty(KEY_SAMPLE_RATE, stems.sampleRate.toString())
                setProperty(KEY_FRAME_COUNT, stems.frameCount.toString())
                setProperty(KEY_DURATION_MS, stems.durationMs.toString())
                setProperty(KEY_ENGINE_NAME, stems.engineName)
                setProperty(KEY_IS_NEURAL, stems.isNeuralModel.toString())
                setProperty(KEY_PROC_MS, stems.processingTimeMs.toString())
                setProperty(KEY_CREATED_AT, createdAtMs.toString())
                setProperty(KEY_COMPRESSED, compressed.toString())
                setProperty(KEY_INST_NAME, dstInst.name)
                setProperty(KEY_VOX_NAME, dstVox.name)
                setProperty(KEY_PEAKS, stems.waveformPeaks.joinToString(",") { "%.4f".format(Locale.US, it) })
            }

            OutputStreamWriter(FileOutputStream(File(trackDir, FILE_META)), Charsets.UTF_8).use { writer ->
                props.store(writer, "StemSolo Saved Track")
            }

            return SavedTrack(
                id = id,
                title = stems.title,
                sampleRate = stems.sampleRate,
                frameCount = stems.frameCount,
                durationMs = stems.durationMs,
                engineName = stems.engineName,
                isNeuralModel = stems.isNeuralModel,
                processingTimeMs = stems.processingTimeMs,
                createdAtMs = createdAtMs,
                sizeBytes = dstInst.length() + dstVox.length(),
                isCompressed = compressed,
                waveformPeaks = stems.waveformPeaks,
                instrumentalFile = dstInst,
                vocalsFile = dstVox
            )
        } catch (e: Throwable) {
            trackDir.deleteRecursively()
            throw e
        }
    }

    /**
     * Prepares a [SavedTrack] for sample-accurate [StemAudioPlayer] playback.
     * - Raw PCM tracks return immediately.
     * - Compressed tracks (.m4a) are decoded into [playbackCacheDir] (keeping only the active song
     *   decoded in cache so storage stays minimal).
     */
    fun prepareForPlayback(track: SavedTrack, playbackCacheDir: File): SeparatedStems {
        if (!track.isCompressed) {
            return track.toSeparatedStems()
        }
        val codec = stemCodec ?: throw IllegalStateException("Audio codec unavailable for compressed track.")
        if (!playbackCacheDir.exists()) playbackCacheDir.mkdirs()

        val cachedInst = File(playbackCacheDir, "${track.id}_inst.pcm")
        val cachedVox = File(playbackCacheDir, "${track.id}_vox.pcm")

        if (!cachedInst.isFile || !cachedVox.isFile || cachedInst.length() <= 0L || cachedVox.length() <= 0L) {
            // Keep only the currently playing song decoded in cache
            playbackCacheDir.listFiles()?.forEach { it.delete() }
            codec.decodeToPcm16(track.instrumentalFile, cachedInst)
            codec.decodeToPcm16(track.vocalsFile, cachedVox)
        }

        val decodedFrames = minOf(
            (cachedInst.length() / PcmFileIo.BYTES_PER_FRAME).toInt(),
            (cachedVox.length() / PcmFileIo.BYTES_PER_FRAME).toInt()
        ).coerceAtLeast(1)

        return track.toSeparatedStems(
            playableInstrumentalFile = cachedInst,
            playableVocalsFile = cachedVox,
            playableFrameCount = decodedFrames
        )
    }

    /**
     * Lists all valid saved tracks sorted newest first.
     */
    fun listAll(): List<SavedTrack> {
        val dirs = libraryRoot.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { readTrackDir(it) }
            .sortedByDescending { it.createdAtMs }
    }

    fun delete(trackId: String): Boolean {
        val dir = File(libraryRoot, trackId)
        return if (dir.exists() && dir.isDirectory) dir.deleteRecursively() else false
    }

    fun clearAll() {
        libraryRoot.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun readTrackDir(dir: File): SavedTrack? {
        val metaFile = File(dir, FILE_META)
        if (!metaFile.isFile) return null

        return try {
            val props = Properties()
            InputStreamReader(FileInputStream(metaFile), Charsets.UTF_8).use { reader ->
                props.load(reader)
            }
            val instName = props.getProperty(KEY_INST_NAME)?.takeIf { it.isNotBlank() } ?: FILE_INSTRUMENTAL_PCM
            val voxName = props.getProperty(KEY_VOX_NAME)?.takeIf { it.isNotBlank() } ?: FILE_VOCALS_PCM
            val instFile = File(dir, instName)
            val voxFile = File(dir, voxName)
            if (!instFile.isFile || !voxFile.isFile) return null

            val isCompressed = props.getProperty(KEY_COMPRESSED)?.toBoolean()
                ?: !instName.endsWith(".pcm", ignoreCase = true)

            val id = props.getProperty(KEY_ID)?.takeIf { it.isNotBlank() } ?: dir.name
            val title = props.getProperty(KEY_TITLE)?.takeIf { it.isNotBlank() } ?: "Saved Track"
            val sampleRate = props.getProperty(KEY_SAMPLE_RATE)?.toIntOrNull() ?: 44100
            val frameCount = props.getProperty(KEY_FRAME_COUNT)?.toIntOrNull()
                ?: if (!isCompressed) (instFile.length() / PcmFileIo.BYTES_PER_FRAME).toInt() else 0
            val durationMs = props.getProperty(KEY_DURATION_MS)?.toLongOrNull()
                ?: ((frameCount.toLong() * 1000L) / sampleRate.coerceAtLeast(1))
            val engineName = props.getProperty(KEY_ENGINE_NAME) ?: "Saved Engine"
            val isNeural = props.getProperty(KEY_IS_NEURAL)?.toBoolean() ?: false
            val procMs = props.getProperty(KEY_PROC_MS)?.toLongOrNull() ?: 0L
            val createdAtMs = props.getProperty(KEY_CREATED_AT)?.toLongOrNull() ?: dir.lastModified()
            val peaksRaw = props.getProperty(KEY_PEAKS).orEmpty()
            val peaks = if (peaksRaw.isNotBlank()) {
                peaksRaw.split(",").mapNotNull { it.trim().toFloatOrNull() }
            } else if (!isCompressed) {
                PcmFileIo.computeWaveformPeaks(instFile)
            } else {
                List(64) { 0.35f }
            }

            SavedTrack(
                id = id,
                title = title,
                sampleRate = sampleRate,
                frameCount = frameCount,
                durationMs = durationMs,
                engineName = engineName,
                isNeuralModel = isNeural,
                processingTimeMs = procMs,
                createdAtMs = createdAtMs,
                sizeBytes = instFile.length() + voxFile.length(),
                isCompressed = isCompressed,
                waveformPeaks = peaks,
                instrumentalFile = instFile,
                vocalsFile = voxFile
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun copyFile(src: File, dst: File) {
        if (src.absolutePath == dst.absolutePath) return
        src.inputStream().use { input ->
            dst.outputStream().use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
    }

    companion object {
        private const val FILE_META = "meta.properties"
        private const val FILE_INSTRUMENTAL_PCM = "instrumental.pcm"
        private const val FILE_VOCALS_PCM = "vocals.pcm"

        private const val KEY_ID = "id"
        private const val KEY_TITLE = "title"
        private const val KEY_SAMPLE_RATE = "sampleRate"
        private const val KEY_FRAME_COUNT = "frameCount"
        private const val KEY_DURATION_MS = "durationMs"
        private const val KEY_ENGINE_NAME = "engineName"
        private const val KEY_IS_NEURAL = "isNeuralModel"
        private const val KEY_PROC_MS = "processingTimeMs"
        private const val KEY_CREATED_AT = "createdAtMs"
        private const val KEY_COMPRESSED = "isCompressed"
        private const val KEY_INST_NAME = "instFileName"
        private const val KEY_VOX_NAME = "voxFileName"
        private const val KEY_PEAKS = "waveformPeaks"
    }
}
