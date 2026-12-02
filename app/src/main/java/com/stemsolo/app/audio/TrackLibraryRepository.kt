package com.stemsolo.app.audio

import com.stemsolo.app.lyrics.LrcParser
import com.stemsolo.app.lyrics.LyricsTrack
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Locale
import java.util.Properties
import java.util.UUID

data class LoadedVocalTake(
    val take: VocalTakeTrack,
    val gain: Float,
    val offsetMs: Int,
    val fxSettings: VocalFxSettings
)

data class LoadedVocalTakes(
    val takes: List<VocalTakeTrack>,
    val activeTakeId: String,
    val gain: Float,
    val offsetMs: Int,
    val fxSettings: VocalFxSettings
) {
    val activeTake: VocalTakeTrack?
        get() = takes.firstOrNull { it.id == activeTakeId } ?: takes.firstOrNull()
}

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
    val stemFiles: Map<StemType, File>,
    val hasVocalTake: Boolean = false,
    val hasLyrics: Boolean = false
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

    private val playbackCacheLock = Any()

    fun prepareForPlayback(track: SavedTrack, playbackCacheDir: File): SeparatedStems {
        if (!track.isCompressed) {
            return track.toSeparatedStems()
        }
        val codec = stemCodec ?: throw IllegalStateException("Audio codec unavailable for compressed track.")
        return synchronized(playbackCacheLock) {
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
                // Decode new track atomically via .tmp files first so concurrent playback never sees missing files
                for ((type, encodedFile) in track.stemFiles) {
                    val dstPcm = cachedMap[type]!!
                    if (dstPcm.isFile && dstPcm.length() > 0L) continue
                    val tmpPcm = File(playbackCacheDir, "${track.id}_${type.key}.pcm.tmp")
                    try {
                        codec.decodeToPcm16(encodedFile, tmpPcm)
                        if (dstPcm.exists()) dstPcm.delete()
                        if (!tmpPcm.renameTo(dstPcm)) {
                            copyFile(tmpPcm, dstPcm)
                            tmpPcm.delete()
                        }
                    } catch (e: Throwable) {
                        tmpPcm.delete()
                        throw e
                    }
                }
                // Only prune stale cache files belonging to OTHER tracks after the new track is fully ready
                val keepNames = cachedMap.values.map { it.name }.toSet()
                playbackCacheDir.listFiles()?.forEach { f ->
                    if (f.name !in keepNames) {
                        f.delete()
                    }
                }
            }

            val decodedFrames = cachedMap.values
                .minOfOrNull { (it.length() / PcmFileIo.BYTES_PER_FRAME).toInt() }
                ?.coerceAtLeast(1) ?: 1

            track.toSeparatedStems(
                playableStemFiles = cachedMap,
                playableFrameCount = decodedFrames
            )
        }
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

    /**
     * Renames a saved track's display title inside `meta.properties`.
     * Returns the trimmed new title if successful, or `null` if blank/missing.
     */
    fun rename(trackId: String, newTitle: String): String? {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return null
        val metaFile = File(File(libraryRoot, trackId), FILE_META)
        if (!metaFile.isFile) return null
        return try {
            val props = Properties()
            InputStreamReader(FileInputStream(metaFile), Charsets.UTF_8).use { reader ->
                props.load(reader)
            }
            props.setProperty(KEY_TITLE, cleaned)
            OutputStreamWriter(FileOutputStream(metaFile), Charsets.UTF_8).use { writer ->
                props.store(writer, "StemSolo Saved Track")
            }
            cleaned
        } catch (_: Throwable) {
            null
        }
    }

    fun clearAll() {
        libraryRoot.listFiles()?.forEach { it.deleteRecursively() }
    }

    /**
     * Compresses (when [stemCodec] is available) and persists a recorded vocal take plus its
     * mix/FX settings inside the saved track's directory.
     */
    fun saveVocalTake(
        trackId: String,
        take: VocalTakeTrack,
        gain: Float,
        offsetMs: Int,
        fxSettings: VocalFxSettings
    ): Boolean {
        val trackDir = File(libraryRoot, trackId)
        if (!trackDir.isDirectory || !take.pcmFile.isFile) return false

        return try {
            val codec = stemCodec
            var savedFile: File? = null
            var compressed = false

            if (codec != null) {
                val m4aDst = File(trackDir, "vocal_take.${codec.fileExtension}")
                val encodedOk = try {
                    codec.encodePcm16(take.pcmFile, take.sampleRate, m4aDst)
                    m4aDst.isFile && m4aDst.length() > 0L
                } catch (_: Throwable) {
                    m4aDst.delete()
                    false
                }
                if (encodedOk) {
                    File(trackDir, FILE_VOCAL_TAKE_PCM).delete()
                    savedFile = m4aDst
                    compressed = true
                }
            }

            if (savedFile == null) {
                val pcmDst = File(trackDir, FILE_VOCAL_TAKE_PCM)
                copyFile(take.pcmFile, pcmDst)
                savedFile = pcmDst
                compressed = false
            }

            val props = Properties().apply {
                setProperty(KEY_VTAKE_FILE, savedFile.name)
                setProperty(KEY_VTAKE_COMPRESSED, compressed.toString())
                setProperty(KEY_VTAKE_START_FRAME, take.startFrame.toString())
                setProperty(KEY_VTAKE_FRAME_COUNT, take.frameCount.toString())
                setProperty(KEY_VTAKE_SAMPLE_RATE, take.sampleRate.toString())
                writeVocalTakeSettingsProps(this, gain, offsetMs, fxSettings)
            }
            OutputStreamWriter(FileOutputStream(File(trackDir, FILE_VOCAL_TAKE_META)), Charsets.UTF_8).use { writer ->
                props.store(writer, "StemSolo Saved Vocal Take")
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Updates persisted vocal take mix/FX parameters without re-encoding audio files.
     */
    fun updateVocalTakeSettings(
        trackId: String,
        gain: Float,
        offsetMs: Int,
        fxSettings: VocalFxSettings
    ): Boolean {
        val trackDir = File(libraryRoot, trackId)
        val indexFile = File(trackDir, FILE_VTAKES_INDEX)
        val legacyMeta = File(trackDir, FILE_VOCAL_TAKE_META)
        var updated = false
        for (target in listOf(indexFile, legacyMeta)) {
            if (!target.isFile) continue
            try {
                val props = Properties()
                InputStreamReader(FileInputStream(target), Charsets.UTF_8).use { reader ->
                    props.load(reader)
                }
                writeVocalTakeSettingsProps(props, gain, offsetMs, fxSettings)
                OutputStreamWriter(FileOutputStream(target), Charsets.UTF_8).use { writer ->
                    props.store(writer, "StemSolo Saved Vocal Take")
                }
                updated = true
            } catch (_: Throwable) {
                // Ignore individual file error
            }
        }
        return updated
    }

    /**
     * Saves a vocal take into the multi-take index for [trackId] (up to [MAX_VOCAL_TAKES] takes),
     * compressing via [stemCodec] when available, and marks it as the active take.
     */
    fun saveVocalTakeSlot(
        trackId: String,
        take: VocalTakeTrack,
        gain: Float,
        offsetMs: Int,
        fxSettings: VocalFxSettings
    ): Boolean {
        val trackDir = File(libraryRoot, trackId)
        if (!trackDir.isDirectory || !take.pcmFile.isFile) return false

        return try {
            val safeId = take.id.replace(Regex("[^a-zA-Z0-9_-]"), "").ifEmpty { "take_1" }
            val codec = stemCodec
            var savedFile: File? = null
            var compressed = false

            if (codec != null) {
                val encodedDst = File(trackDir, "vtake_${safeId}.${codec.fileExtension}")
                val encodedOk = try {
                    codec.encodePcm16(take.pcmFile, take.sampleRate, encodedDst)
                    encodedDst.isFile && encodedDst.length() > 0L
                } catch (_: Throwable) {
                    encodedDst.delete()
                    false
                }
                if (encodedOk) {
                    File(trackDir, "vtake_${safeId}.pcm").delete()
                    savedFile = encodedDst
                    compressed = true
                }
            }

            if (savedFile == null) {
                val pcmDst = File(trackDir, "vtake_${safeId}.pcm")
                copyFile(take.pcmFile, pcmDst)
                savedFile = pcmDst
                compressed = false
            }

            val slotProps = Properties().apply {
                setProperty(KEY_VTAKE_ID, safeId)
                setProperty(KEY_VTAKE_LABEL, take.label)
                setProperty(KEY_VTAKE_FILE, savedFile.name)
                setProperty(KEY_VTAKE_COMPRESSED, compressed.toString())
                setProperty(KEY_VTAKE_START_FRAME, take.startFrame.toString())
                setProperty(KEY_VTAKE_FRAME_COUNT, take.frameCount.toString())
                setProperty(KEY_VTAKE_SAMPLE_RATE, take.sampleRate.toString())
            }
            OutputStreamWriter(FileOutputStream(File(trackDir, "vtake_${safeId}.properties")), Charsets.UTF_8).use { writer ->
                slotProps.store(writer, "StemSolo Vocal Take Slot")
            }

            // Update or create index
            val indexFile = File(trackDir, FILE_VTAKES_INDEX)
            val indexProps = Properties()
            if (indexFile.isFile) {
                InputStreamReader(FileInputStream(indexFile), Charsets.UTF_8).use { indexProps.load(it) }
            }
            val existingIds = indexProps.getProperty(KEY_VTAKES_IDS)
                .orEmpty()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != safeId }
                .toMutableList()
            existingIds.add(safeId)
            // Trim oldest if exceeding MAX_VOCAL_TAKES
            while (existingIds.size > MAX_VOCAL_TAKES) {
                val removedId = existingIds.removeAt(0)
                deleteSlotFilesOnly(trackDir, removedId)
            }

            indexProps.setProperty(KEY_VTAKES_IDS, existingIds.joinToString(","))
            indexProps.setProperty(KEY_VTAKES_ACTIVE_ID, safeId)
            writeVocalTakeSettingsProps(indexProps, gain, offsetMs, fxSettings)
            OutputStreamWriter(FileOutputStream(indexFile), Charsets.UTF_8).use { writer ->
                indexProps.store(writer, "StemSolo Vocal Takes Index")
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun setActiveVocalTake(trackId: String, activeTakeId: String): Boolean {
        val indexFile = File(File(libraryRoot, trackId), FILE_VTAKES_INDEX)
        if (!indexFile.isFile) return false
        return try {
            val props = Properties()
            InputStreamReader(FileInputStream(indexFile), Charsets.UTF_8).use { props.load(it) }
            props.setProperty(KEY_VTAKES_ACTIVE_ID, activeTakeId)
            OutputStreamWriter(FileOutputStream(indexFile), Charsets.UTF_8).use { writer ->
                props.store(writer, "StemSolo Vocal Takes Index")
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Loads all saved vocal takes (1..5) for [trackId], decoding compressed `.m4a` files into
     * [recordingCacheDir] so live A/B take switching is instantaneous. Seamlessly falls back to
     * legacy single-take `vocal_take.properties` if present.
     */
    fun loadVocalTakesForPlayback(trackId: String, recordingCacheDir: File): LoadedVocalTakes? {
        val trackDir = File(libraryRoot, trackId)
        val indexFile = File(trackDir, FILE_VTAKES_INDEX)
        if (!indexFile.isFile) {
            val legacy = loadVocalTakeForPlayback(trackId, recordingCacheDir) ?: return null
            return LoadedVocalTakes(
                takes = listOf(legacy.take),
                activeTakeId = legacy.take.id,
                gain = legacy.gain,
                offsetMs = legacy.offsetMs,
                fxSettings = legacy.fxSettings
            )
        }

        return try {
            val indexProps = Properties()
            InputStreamReader(FileInputStream(indexFile), Charsets.UTF_8).use { indexProps.load(it) }
            val ids = indexProps.getProperty(KEY_VTAKES_IDS)
                .orEmpty()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (ids.isEmpty()) return null

            val loadedTakes = mutableListOf<VocalTakeTrack>()
            for ((idx, slotId) in ids.withIndex()) {
                val slotMeta = File(trackDir, "vtake_${slotId}.properties")
                if (!slotMeta.isFile) continue
                val props = Properties()
                InputStreamReader(FileInputStream(slotMeta), Charsets.UTF_8).use { props.load(it) }
                val fileName = props.getProperty(KEY_VTAKE_FILE)?.takeIf { it.isNotBlank() } ?: continue
                val storedFile = File(trackDir, fileName)
                if (!storedFile.isFile || storedFile.length() <= 0L) continue

                val isCompressed = props.getProperty(KEY_VTAKE_COMPRESSED)?.toBoolean()
                    ?: !storedFile.name.endsWith(".pcm", ignoreCase = true)
                val startFrame = props.getProperty(KEY_VTAKE_START_FRAME)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val sampleRate = props.getProperty(KEY_VTAKE_SAMPLE_RATE)?.toIntOrNull()?.coerceAtLeast(8000) ?: 44100
                val label = props.getProperty(KEY_VTAKE_LABEL)?.takeIf { it.isNotBlank() } ?: "Take ${idx + 1}"

                val playablePcm = if (isCompressed) {
                    val codec = stemCodec ?: continue
                    if (!recordingCacheDir.exists()) recordingCacheDir.mkdirs()
                    val dst = File(recordingCacheDir, "saved_${trackId}_${slotId}.pcm")
                    codec.decodeToPcm16(storedFile, dst)
                    dst
                } else {
                    storedFile
                }
                if (!playablePcm.isFile || playablePcm.length() <= 0L) continue

                val actualFrames = (playablePcm.length() / PcmFileIo.BYTES_PER_FRAME).toInt().coerceAtLeast(1)
                val storedFrames = props.getProperty(KEY_VTAKE_FRAME_COUNT)?.toIntOrNull()
                val frameCount = if (isCompressed) actualFrames else (storedFrames ?: actualFrames).coerceAtMost(actualFrames)

                loadedTakes.add(
                    VocalTakeTrack(
                        pcmFile = playablePcm,
                        startFrame = startFrame,
                        frameCount = frameCount,
                        sampleRate = sampleRate,
                        id = slotId,
                        label = label
                    )
                )
            }

            if (loadedTakes.isEmpty()) return null
            val storedActive = indexProps.getProperty(KEY_VTAKES_ACTIVE_ID)
            val activeId = loadedTakes.firstOrNull { it.id == storedActive }?.id ?: loadedTakes.last().id
            val (gain, offsetMs, fx) = readVocalTakeSettingsProps(indexProps)

            LoadedVocalTakes(
                takes = loadedTakes,
                activeTakeId = activeId,
                gain = gain,
                offsetMs = offsetMs,
                fxSettings = fx
            )
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Deletes a single take slot from [trackId] and returns the remaining active take ID (or `null`).
     */
    fun deleteVocalTakeSlot(trackId: String, takeId: String): String? {
        val trackDir = File(libraryRoot, trackId)
        if (!trackDir.isDirectory) return null
        val indexFile = File(trackDir, FILE_VTAKES_INDEX)
        if (!indexFile.isFile) {
            deleteVocalTake(trackId)
            return null
        }

        deleteSlotFilesOnly(trackDir, takeId)
        return try {
            val props = Properties()
            InputStreamReader(FileInputStream(indexFile), Charsets.UTF_8).use { props.load(it) }
            val remaining = props.getProperty(KEY_VTAKES_IDS)
                .orEmpty()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != takeId }
            if (remaining.isEmpty()) {
                indexFile.delete()
                deleteVocalTake(trackId)
                null
            } else {
                val newActive = remaining.last()
                props.setProperty(KEY_VTAKES_IDS, remaining.joinToString(","))
                props.setProperty(KEY_VTAKES_ACTIVE_ID, newActive)
                OutputStreamWriter(FileOutputStream(indexFile), Charsets.UTF_8).use { writer ->
                    props.store(writer, "StemSolo Vocal Takes Index")
                }
                newActive
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun deleteSlotFilesOnly(trackDir: File, slotId: String) {
        File(trackDir, "vtake_${slotId}.properties").delete()
        File(trackDir, "vtake_${slotId}.pcm").delete()
        File(trackDir, "vtake_${slotId}.m4a").delete()
        stemCodec?.let { File(trackDir, "vtake_${slotId}.${it.fileExtension}").delete() }
    }

    /**
     * Loads and (if compressed) decodes a saved track's vocal take into [recordingCacheDir],
     * returning the playable [VocalTakeTrack] and its saved FX/mix parameters.
     */
    fun loadVocalTakeForPlayback(trackId: String, recordingCacheDir: File): LoadedVocalTake? {
        val trackDir = File(libraryRoot, trackId)
        val metaFile = File(trackDir, FILE_VOCAL_TAKE_META)
        if (!metaFile.isFile) return null

        return try {
            val props = Properties()
            InputStreamReader(FileInputStream(metaFile), Charsets.UTF_8).use { reader ->
                props.load(reader)
            }
            val fileName = props.getProperty(KEY_VTAKE_FILE)?.takeIf { it.isNotBlank() } ?: return null
            val storedFile = File(trackDir, fileName)
            if (!storedFile.isFile || storedFile.length() <= 0L) return null

            val isCompressed = props.getProperty(KEY_VTAKE_COMPRESSED)?.toBoolean()
                ?: !storedFile.name.endsWith(".pcm", ignoreCase = true)
            val startFrame = props.getProperty(KEY_VTAKE_START_FRAME)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val sampleRate = props.getProperty(KEY_VTAKE_SAMPLE_RATE)?.toIntOrNull()?.coerceAtLeast(8000) ?: 44100

            val playablePcm = if (isCompressed) {
                val codec = stemCodec ?: return null
                if (!recordingCacheDir.exists()) recordingCacheDir.mkdirs()
                val dst = File(recordingCacheDir, "saved_${trackId}_vocal.pcm")
                codec.decodeToPcm16(storedFile, dst)
                dst
            } else {
                storedFile
            }
            if (!playablePcm.isFile || playablePcm.length() <= 0L) return null

            val actualFrames = (playablePcm.length() / PcmFileIo.BYTES_PER_FRAME).toInt().coerceAtLeast(1)
            val storedFrames = props.getProperty(KEY_VTAKE_FRAME_COUNT)?.toIntOrNull()
            val frameCount = if (isCompressed) actualFrames else (storedFrames ?: actualFrames).coerceAtMost(actualFrames)

            val (gain, offsetMs, fx) = readVocalTakeSettingsProps(props)

            LoadedVocalTake(
                take = VocalTakeTrack(
                    pcmFile = playablePcm,
                    startFrame = startFrame,
                    frameCount = frameCount,
                    sampleRate = sampleRate
                ),
                gain = gain,
                offsetMs = offsetMs,
                fxSettings = fx
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun deleteVocalTake(trackId: String) {
        val trackDir = File(libraryRoot, trackId)
        if (!trackDir.isDirectory) return
        File(trackDir, FILE_VOCAL_TAKE_META).delete()
        File(trackDir, FILE_VOCAL_TAKE_PCM).delete()
        stemCodec?.let { File(trackDir, "vocal_take.${it.fileExtension}").delete() }
        File(trackDir, "vocal_take.m4a").delete()
        File(trackDir, FILE_VTAKES_INDEX).delete()
        trackDir.listFiles { f -> f.name.startsWith("vtake_") }?.forEach { it.delete() }
    }

    /**
     * Persists synced or unsynced karaoke lyrics inside the saved track's directory.
     */
    fun saveLyrics(trackId: String, lyrics: LyricsTrack): Boolean {
        val trackDir = File(libraryRoot, trackId)
        if (!trackDir.isDirectory || lyrics.lines.isEmpty()) return false
        return try {
            val lrcFile = File(trackDir, FILE_LYRICS_LRC)
            lrcFile.writeText(LrcParser.serializeToLrc(lyrics), Charsets.UTF_8)

            val props = Properties().apply {
                setProperty(KEY_LYRICS_OFFSET_MS, LrcParser.clampOffsetMs(lyrics.offsetMs).toString())
                setProperty(KEY_LYRICS_SYNCED, lyrics.isSynced.toString())
                setProperty(KEY_LYRICS_SOURCE, lyrics.sourceLabel)
            }
            OutputStreamWriter(FileOutputStream(File(trackDir, FILE_LYRICS_META)), Charsets.UTF_8).use { writer ->
                props.store(writer, "StemSolo Saved Lyrics")
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun updateLyricsOffset(trackId: String, offsetMs: Int): Boolean {
        val metaFile = File(File(libraryRoot, trackId), FILE_LYRICS_META)
        if (!metaFile.isFile) return false
        return try {
            val props = Properties()
            InputStreamReader(FileInputStream(metaFile), Charsets.UTF_8).use { props.load(it) }
            props.setProperty(KEY_LYRICS_OFFSET_MS, LrcParser.clampOffsetMs(offsetMs).toString())
            OutputStreamWriter(FileOutputStream(metaFile), Charsets.UTF_8).use { writer ->
                props.store(writer, "StemSolo Saved Lyrics")
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun loadLyrics(trackId: String): LyricsTrack? {
        val trackDir = File(libraryRoot, trackId)
        val lrcFile = File(trackDir, FILE_LYRICS_LRC)
        if (!lrcFile.isFile || lrcFile.length() <= 0L) return null
        return try {
            val raw = lrcFile.readText(Charsets.UTF_8)
            val metaFile = File(trackDir, FILE_LYRICS_META)
            var sourceLabel = "Saved"
            var savedOffset: Int? = null
            if (metaFile.isFile) {
                val props = Properties()
                InputStreamReader(FileInputStream(metaFile), Charsets.UTF_8).use { props.load(it) }
                sourceLabel = props.getProperty(KEY_LYRICS_SOURCE)?.takeIf { it.isNotBlank() } ?: "Saved"
                savedOffset = props.getProperty(KEY_LYRICS_OFFSET_MS)?.toIntOrNull()
            }
            val parsed = LrcParser.parse(raw, sourceLabel = sourceLabel)
            if (parsed.lines.isEmpty()) return null
            parsed.copy(
                offsetMs = LrcParser.clampOffsetMs(savedOffset ?: parsed.offsetMs)
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun deleteLyrics(trackId: String) {
        val trackDir = File(libraryRoot, trackId)
        if (!trackDir.isDirectory) return
        File(trackDir, FILE_LYRICS_LRC).delete()
        File(trackDir, FILE_LYRICS_META).delete()
    }

    private fun readVocalTakeSettingsProps(props: Properties): Triple<Float, Int, VocalFxSettings> {
        val gain = RecordingAlignment.clampVocalGain(
            props.getProperty(KEY_VTAKE_GAIN)?.toFloatOrNull() ?: 1.0f
        )
        val offsetMs = RecordingAlignment.clampOffsetMs(
            props.getProperty(KEY_VTAKE_OFFSET_MS)?.toIntOrNull() ?: RecordingAlignment.DEFAULT_OFFSET_MS
        )
        val preset = props.getProperty(KEY_VTAKE_FX_PRESET)?.let { name ->
            VocalFxPreset.entries.firstOrNull { it.name == name }
        } ?: VocalFxPreset.STUDIO_POP
        val fx = VocalFxSettings(
            preset = preset,
            reverbMix = (props.getProperty(KEY_VTAKE_FX_REVERB)?.toFloatOrNull() ?: preset.defaultReverb).coerceIn(0f, 0.65f),
            clarity = (props.getProperty(KEY_VTAKE_FX_CLARITY)?.toFloatOrNull() ?: preset.defaultClarity).coerceIn(0f, 1f),
            compression = (props.getProperty(KEY_VTAKE_FX_COMP)?.toFloatOrNull() ?: preset.defaultCompression).coerceIn(0f, 1f),
            deEsser = (props.getProperty(KEY_VTAKE_FX_DEESSER)?.toFloatOrNull() ?: preset.defaultDeEsser).coerceIn(0f, 1f),
            doubler = (props.getProperty(KEY_VTAKE_FX_DOUBLER)?.toFloatOrNull() ?: preset.defaultDoubler).coerceIn(0f, 1f),
            mixGlueEnabled = props.getProperty(KEY_VTAKE_FX_GLUE)?.toBoolean() ?: (preset != VocalFxPreset.RAW)
        )
        return Triple(gain, offsetMs, fx)
    }

    private fun writeVocalTakeSettingsProps(
        props: Properties,
        gain: Float,
        offsetMs: Int,
        fxSettings: VocalFxSettings
    ) {
        props.setProperty(KEY_VTAKE_GAIN, "%.4f".format(Locale.US, RecordingAlignment.clampVocalGain(gain)))
        props.setProperty(KEY_VTAKE_OFFSET_MS, RecordingAlignment.clampOffsetMs(offsetMs).toString())
        props.setProperty(KEY_VTAKE_FX_PRESET, fxSettings.preset.name)
        props.setProperty(KEY_VTAKE_FX_REVERB, "%.4f".format(Locale.US, fxSettings.reverbMix))
        props.setProperty(KEY_VTAKE_FX_CLARITY, "%.4f".format(Locale.US, fxSettings.clarity))
        props.setProperty(KEY_VTAKE_FX_COMP, "%.4f".format(Locale.US, fxSettings.compression))
        props.setProperty(KEY_VTAKE_FX_DEESSER, "%.4f".format(Locale.US, fxSettings.deEsser))
        props.setProperty(KEY_VTAKE_FX_DOUBLER, "%.4f".format(Locale.US, fxSettings.doubler))
        props.setProperty(KEY_VTAKE_FX_GLUE, fxSettings.mixGlueEnabled.toString())
    }

    private fun findVocalTakeFiles(dir: File): List<File> {
        val result = mutableListOf<File>()
        val indexFile = File(dir, FILE_VTAKES_INDEX)
        if (indexFile.isFile) {
            try {
                val props = Properties()
                InputStreamReader(FileInputStream(indexFile), Charsets.UTF_8).use { props.load(it) }
                val ids = props.getProperty(KEY_VTAKES_IDS).orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
                for (id in ids) {
                    val slotMeta = File(dir, "vtake_${id}.properties")
                    if (!slotMeta.isFile) continue
                    val sp = Properties()
                    InputStreamReader(FileInputStream(slotMeta), Charsets.UTF_8).use { sp.load(it) }
                    val fn = sp.getProperty(KEY_VTAKE_FILE)?.takeIf { it.isNotBlank() } ?: continue
                    File(dir, fn).takeIf { it.isFile && it.length() > 0L }?.let { result.add(it) }
                }
            } catch (_: Exception) {}
        }
        if (result.isEmpty()) {
            val meta = File(dir, FILE_VOCAL_TAKE_META)
            if (meta.isFile) {
                try {
                    val props = Properties()
                    InputStreamReader(FileInputStream(meta), Charsets.UTF_8).use { props.load(it) }
                    val name = props.getProperty(KEY_VTAKE_FILE)?.takeIf { it.isNotBlank() }
                    if (name != null) {
                        File(dir, name).takeIf { it.isFile && it.length() > 0L }?.let { result.add(it) }
                    }
                } catch (_: Exception) {}
            }
        }
        return result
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

            val vocalTakeFiles = findVocalTakeFiles(dir)
            val lyricsFile = File(dir, FILE_LYRICS_LRC).takeIf { it.isFile && it.length() > 0L }
            val totalSizeBytes = stemFiles.values.sumOf { it.length() } +
                vocalTakeFiles.sumOf { it.length() } +
                (lyricsFile?.length() ?: 0L)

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
                sizeBytes = totalSizeBytes,
                isCompressed = isCompressed,
                waveformPeaks = peaks,
                stemFiles = stemFiles,
                hasVocalTake = vocalTakeFiles.isNotEmpty(),
                hasLyrics = lyricsFile != null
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
        const val MAX_VOCAL_TAKES = 5

        private const val FILE_META = "meta.properties"
        private const val FILE_INSTRUMENTAL_PCM = "instrumental.pcm"
        private const val FILE_VOCALS_PCM = "vocals.pcm"
        private const val FILE_VOCAL_TAKE_META = "vocal_take.properties"
        private const val FILE_VOCAL_TAKE_PCM = "vocal_take.pcm"
        private const val FILE_VTAKES_INDEX = "vocal_takes_index.properties"
        private const val FILE_LYRICS_LRC = "lyrics.lrc"
        private const val FILE_LYRICS_META = "lyrics.properties"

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

        private const val KEY_VTAKE_ID = "id"
        private const val KEY_VTAKE_LABEL = "label"
        private const val KEY_VTAKES_IDS = "takeIds"
        private const val KEY_VTAKES_ACTIVE_ID = "activeTakeId"
        private const val KEY_VTAKE_FILE = "fileName"
        private const val KEY_VTAKE_COMPRESSED = "isCompressed"
        private const val KEY_VTAKE_START_FRAME = "startFrame"
        private const val KEY_VTAKE_FRAME_COUNT = "frameCount"
        private const val KEY_VTAKE_SAMPLE_RATE = "sampleRate"
        private const val KEY_VTAKE_GAIN = "gain"
        private const val KEY_VTAKE_OFFSET_MS = "offsetMs"
        private const val KEY_VTAKE_FX_PRESET = "fxPreset"
        private const val KEY_VTAKE_FX_REVERB = "fxReverb"
        private const val KEY_VTAKE_FX_CLARITY = "fxClarity"
        private const val KEY_VTAKE_FX_COMP = "fxCompression"
        private const val KEY_VTAKE_FX_DEESSER = "fxDeEsser"
        private const val KEY_VTAKE_FX_DOUBLER = "fxDoubler"
        private const val KEY_VTAKE_FX_GLUE = "fxMixGlue"

        private const val KEY_LYRICS_OFFSET_MS = "offsetMs"
        private const val KEY_LYRICS_SYNCED = "isSynced"
        private const val KEY_LYRICS_SOURCE = "sourceLabel"
    }
}
