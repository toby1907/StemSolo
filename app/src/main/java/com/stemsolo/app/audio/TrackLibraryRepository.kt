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
    val stemFiles: Map<StemType, File>
) {
    val isFourStem: Boolean
        get() = StemType.DRUMS in stemFiles && StemType.BASS in stemFiles && StemType.OTHER in stemFiles

    val instrumentalFile: File
        get() = stemFiles[StemType.INSTRUMENTS]
            ?: stemFiles[StemType.OTHER]
            ?: stemFiles.values.first()

    val vocalsFile: File
        get() = stemFiles[StemType.VOCALS] ?: stemFiles.values.last()

    fun toSeparatedStems(
        playableStemFiles: Map<StemType, File> = stemFiles,
        playableFrameCount: Int = frameCount
    ): SeparatedStems = SeparatedStems(
        title = title,
        sampleRate = sampleRate,
        frameCount = playableFrameCount,
        durationMs = durationMs,
        stemFiles = playableStemFiles,
        waveformPeaks = waveformPeaks,
        engineName = engineName,
        isNeuralModel = isNeuralModel,
        processingTimeMs = processingTimeMs
    )
}

/**
 * Persists separated stems (2-stem or 4-stem) inside an app-private directory.
 *
 * When a [StemAudioCodec] (such as [AacM4aCodec]) is supplied, all stems are compressed to AAC
 * `.m4a` (~9x-11x smaller than raw 16-bit PCM) and decoded on-demand into a single-song cache.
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

    fun save(
        stems: SeparatedStems,
        createdAtMs: Long = System.currentTimeMillis(),
        onProgress: (Float) -> Unit = {}
    ): SavedTrack {
        if (!libraryRoot.exists()) libraryRoot.mkdirs()

        val id = "${createdAtMs}_${UUID.randomUUID().toString().take(8)}"
        val trackDir = File(libraryRoot, id).apply { mkdirs() }

        try {
            val ordered = stems.orderedStems
            val stemCount = ordered.size.coerceAtLeast(1)
            var compressed = false
            val savedMap = LinkedHashMap<StemType, File>()

            val codec = stemCodec
            if (codec != null) {
                val encodedTemp = LinkedHashMap<StemType, File>()
                val encodedOk = try {
                    ordered.forEachIndexed { idx, stemType ->
                        val src = stems.stemFiles[stemType]
                            ?: throw IllegalStateException("Missing stem file for $stemType")
                        val dst = File(trackDir, "${stemType.key}.${codec.fileExtension}")
                        codec.encodePcm16(src, stems.sampleRate, dst) { p ->
                            onProgress((idx + p) / stemCount)
                        }
                        if (dst.length() <= 0L) throw IllegalStateException("Empty encoded stem")
                        encodedTemp[stemType] = dst
                    }
                    true
                } catch (_: Throwable) {
                    encodedTemp.values.forEach { it.delete() }
                    false
                }
                if (encodedOk) {
                    savedMap.putAll(encodedTemp)
                    compressed = true
                }
            }

            if (!compressed) {
                ordered.forEachIndexed { idx, stemType ->
                    val src = stems.stemFiles[stemType] ?: return@forEachIndexed
                    val dst = File(trackDir, "${stemType.key}.pcm")
                    copyFile(src, dst)
                    savedMap[stemType] = dst
                    onProgress((idx + 1f) / stemCount)
                }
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
                setProperty(KEY_STEM_KEYS, savedMap.keys.joinToString(",") { it.key })
                savedMap.forEach { (type, file) ->
                    setProperty(KEY_STEM_FILE_PREFIX + type.key, file.name)
                }
                // Backwards-compatible keys for 2-stem readers
                savedMap[StemType.INSTRUMENTS]?.let { setProperty(KEY_INST_NAME, it.name) }
                savedMap[StemType.VOCALS]?.let { setProperty(KEY_VOX_NAME, it.name) }
                setProperty(KEY_PEAKS, stems.waveformPeaks.joinToString(",") { "%.4f".format(Locale.US, it) })
            }

            OutputStreamWriter(FileOutputStream(File(trackDir, FILE_META)), Charsets.UTF_8).use { writer ->
                props.store(writer, "StemSolo Saved Track")
            }

            val totalBytes = savedMap.values.sumOf { it.length() }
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
                sizeBytes = totalBytes,
                isCompressed = compressed,
                waveformPeaks = stems.waveformPeaks,
                stemFiles = savedMap
            )
        } catch (e: Throwable) {
            trackDir.deleteRecursively()
            throw e
        }
    }

    fun prepareForPlayback(track: SavedTrack, playbackCacheDir: File): SeparatedStems {
        if (!track.isCompressed) {
            return track.toSeparatedStems()
        }
        val codec = stemCodec ?: throw IllegalStateException("Audio codec unavailable for compressed track.")
        if (!playbackCacheDir.exists()) playbackCacheDir.mkdirs()

        val cachedMap = LinkedHashMap<StemType, File>()
        var needsDecode = false
        for (type in track.stemFiles.keys) {
            val cached = File(playbackCacheDir, "${track.id}_${type.key}.pcm")
            cachedMap[type] = cached
            if (!cached.isFile || cached.length() <= 0L) {
                needsDecode = true
            }
        }

        if (needsDecode) {
            playbackCacheDir.listFiles()?.forEach { it.delete() }
            for ((type, encodedFile) in track.stemFiles) {
                val dstPcm = cachedMap[type]!!
                codec.decodeToPcm16(encodedFile, dstPcm)
            }
        }

        val decodedFrames = cachedMap.values
            .minOfOrNull { (it.length() / PcmFileIo.BYTES_PER_FRAME).toInt() }
            ?.coerceAtLeast(1) ?: 1

        return track.toSeparatedStems(
            playableStemFiles = cachedMap,
            playableFrameCount = decodedFrames
        )
    }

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

            val stemFiles = LinkedHashMap<StemType, File>()
            val stemKeysRaw = props.getProperty(KEY_STEM_KEYS)
            if (!stemKeysRaw.isNullOrBlank()) {
                for (key in stemKeysRaw.split(",")) {
                    val type = StemType.fromKey(key.trim()) ?: continue
                    val fileName = props.getProperty(KEY_STEM_FILE_PREFIX + type.key) ?: continue
                    val file = File(dir, fileName)
                    if (!file.isFile) return null
                    stemFiles[type] = file
                }
            } else {
                // Legacy 2-stem metadata format
                val instName = props.getProperty(KEY_INST_NAME)?.takeIf { it.isNotBlank() } ?: FILE_INSTRUMENTAL_PCM
                val voxName = props.getProperty(KEY_VOX_NAME)?.takeIf { it.isNotBlank() } ?: FILE_VOCALS_PCM
                val instFile = File(dir, instName)
                val voxFile = File(dir, voxName)
                if (!instFile.isFile || !voxFile.isFile) return null
                stemFiles[StemType.INSTRUMENTS] = instFile
                stemFiles[StemType.VOCALS] = voxFile
            }
            if (stemFiles.isEmpty()) return null

            val firstFile = stemFiles.values.first()
            val isCompressed = props.getProperty(KEY_COMPRESSED)?.toBoolean()
                ?: !firstFile.name.endsWith(".pcm", ignoreCase = true)

            val id = props.getProperty(KEY_ID)?.takeIf { it.isNotBlank() } ?: dir.name
            val title = props.getProperty(KEY_TITLE)?.takeIf { it.isNotBlank() } ?: "Saved Track"
            val sampleRate = props.getProperty(KEY_SAMPLE_RATE)?.toIntOrNull() ?: 44100
            val frameCount = props.getProperty(KEY_FRAME_COUNT)?.toIntOrNull()
                ?: if (!isCompressed) (firstFile.length() / PcmFileIo.BYTES_PER_FRAME).toInt() else 0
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
                PcmFileIo.computeWaveformPeaks(firstFile)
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
                sizeBytes = stemFiles.values.sumOf { it.length() },
                isCompressed = isCompressed,
                waveformPeaks = peaks,
                stemFiles = stemFiles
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
        private const val KEY_STEM_KEYS = "stemKeys"
        private const val KEY_STEM_FILE_PREFIX = "stemFile."
        private const val KEY_INST_NAME = "instFileName"
        private const val KEY_VOX_NAME = "voxFileName"
        private const val KEY_PEAKS = "waveformPeaks"
    }
}
