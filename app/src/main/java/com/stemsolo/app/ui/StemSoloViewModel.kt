package com.stemsolo.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.stemsolo.app.audio.AacM4aCodec
import com.stemsolo.app.audio.AudioDecoder
import com.stemsolo.app.audio.DecodedAudio
import com.stemsolo.app.audio.EnginePreference
import com.stemsolo.app.audio.MixPreset
import com.stemsolo.app.audio.SavedTrack
import com.stemsolo.app.audio.SeparatedStems
import com.stemsolo.app.audio.SeparationProgress
import com.stemsolo.app.audio.SeparationStage
import com.stemsolo.app.audio.TrackLibraryRepository
import com.stemsolo.app.audio.WavFileWriter
import com.stemsolo.app.ml.ModelRepository
import com.stemsolo.app.ml.TFLiteModelSource
import com.stemsolo.app.service.StemSessionHolder
import com.stemsolo.app.service.StemSoloService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class StemSoloUiState(
    val isProcessing: Boolean = false,
    val progress: SeparationProgress? = null,
    val stems: SeparatedStems? = null,
    val activeTrackId: String? = null,
    val savedTracks: List<SavedTrack> = emptyList(),
    val canReprocessCurrentTrack: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val instrumentalVolume: Float = 1f,
    val vocalVolume: Float = 0f,
    val instrumentalMuted: Boolean = false,
    val vocalMuted: Boolean = false,
    val activePreset: MixPreset? = MixPreset.INSTRUMENTS_ONLY,
    val availableModelName: String? = null,
    val isImportedModel: Boolean = false,
    val enginePreference: EnginePreference = EnginePreference.AUTO,
    val isExporting: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null
) {
    val activeEngineLabel: String
        get() = when {
            enginePreference == EnginePreference.SPECTRAL_DSP -> "Spectral DSP"
            availableModelName != null -> "AI Model (TFLite)"
            else -> "Spectral DSP"
        }

    val totalLibraryBytes: Long
        get() = savedTracks.sumOf { it.sizeBytes }
}

class StemSoloViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val decoder = AudioDecoder(appContext)
    private val modelRepository = ModelRepository(appContext)
    private val libraryRepository = TrackLibraryRepository(
        libraryRoot = File(appContext.filesDir, "library"),
        stemCodec = AacM4aCodec(bitRate = 160_000)
    )
    private val playbackCacheDir = File(appContext.cacheDir, "active_playback")
    private val player = StemSessionHolder.player

    private var cachedDecodedAudio: DecodedAudio? = null

    private val _uiState = MutableStateFlow(StemSoloUiState())
    val uiState: StateFlow<StemSoloUiState> = _uiState.asStateFlow()

    init {
        StemSessionHolder.cancelSeparationCallback = { cancelSeparation() }
        restoreFromActiveSession()
        refreshModelInfo()
        refreshLibrary()

        viewModelScope.launch {
            player.playbackState.collect { playback ->
                _uiState.update { state ->
                    state.copy(
                        isPlaying = playback.isPlaying,
                        positionMs = playback.positionMs,
                        durationMs = if (playback.durationMs > 0) playback.durationMs else state.durationMs
                    )
                }
            }
        }

        // Keep UI synced if background separation progresses or finishes while Activity was recreated
        viewModelScope.launch {
            StemSessionHolder.sessionState.collect { bg ->
                _uiState.update { state ->
                    state.copy(
                        isProcessing = bg.isProcessing,
                        progress = bg.progress,
                        stems = bg.activeStems ?: state.stems,
                        durationMs = bg.activeStems?.durationMs ?: state.durationMs
                    )
                }
            }
        }
    }

    private fun restoreFromActiveSession() {
        val bg = StemSessionHolder.sessionState.value
        val playback = player.playbackState.value
        if (bg.activeStems != null || bg.isProcessing) {
            _uiState.update {
                it.copy(
                    isProcessing = bg.isProcessing,
                    progress = bg.progress,
                    stems = bg.activeStems,
                    isPlaying = playback.isPlaying,
                    positionMs = playback.positionMs,
                    durationMs = bg.activeStems?.durationMs ?: playback.durationMs
                )
            }
        }
    }

    fun onAudioSelected(uri: Uri) {
        activeSeparationJob?.cancel()
        player.pause()

        activeSeparationJob = StemSessionHolder.workScope.launch(Dispatchers.Default) {
            val initialProgress = SeparationProgress(
                stage = SeparationStage.DECODING,
                fraction = 0f,
                statusText = "Decoding audio track..."
            )
            StemSessionHolder.updateProcessing(true, title = "Audio Track", progress = initialProgress)
            StemSoloService.startOrSync(appContext)

            _uiState.update {
                it.copy(
                    isProcessing = true,
                    errorMessage = null,
                    statusMessage = null,
                    progress = initialProgress
                )
            }

            try {
                val decoded = decoder.decode(uri) { decodeProgress ->
                    val p = SeparationProgress(
                        stage = SeparationStage.DECODING,
                        fraction = decodeProgress * 0.30f,
                        statusText = "Decoding audio (${(decodeProgress * 100).toInt()}%)..."
                    )
                    StemSessionHolder.updateProcessing(true, progress = p)
                }
                StemSessionHolder.updateProcessing(true, title = decoded.title)
                cachedDecodedAudio = decoded
                runSeparation(decoded)
            } catch (_: CancellationException) {
                StemSessionHolder.updateProcessing(false)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = null,
                        statusMessage = "Separation cancelled."
                    )
                }
            } catch (e: Throwable) {
                StemSessionHolder.updateProcessing(false)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = null,
                        errorMessage = e.message ?: "Failed to process audio file."
                    )
                }
            }
        }
    }

    fun reprocessCurrentTrack() {
        val decoded = cachedDecodedAudio?.takeIf { it.pcmFile.exists() } ?: return
        activeSeparationJob?.cancel()
        player.pause()
        activeSeparationJob = StemSessionHolder.workScope.launch(Dispatchers.Default) {
            val startProgress = SeparationProgress(
                stage = SeparationStage.SEPARATING,
                fraction = 0.05f,
                statusText = "Re-separating track..."
            )
            StemSessionHolder.updateProcessing(true, title = decoded.title, progress = startProgress)
            StemSoloService.startOrSync(appContext)
            _uiState.update { it.copy(errorMessage = null) }

            try {
                runSeparation(decoded)
            } catch (_: CancellationException) {
                StemSessionHolder.updateProcessing(false)
            } catch (e: Throwable) {
                StemSessionHolder.updateProcessing(false)
                _uiState.update {
                    it.copy(errorMessage = e.message ?: "Failed to re-separate audio.")
                }
            }
        }
    }

    fun openSavedTrack(track: SavedTrack) {
        if (_uiState.value.isProcessing) return
        if (!track.instrumentalFile.exists() || !track.vocalsFile.exists()) {
            _uiState.update { it.copy(errorMessage = "Saved audio files for '${track.title}' are missing.") }
            refreshLibrary()
            return
        }

        player.pause()
        viewModelScope.launch(Dispatchers.IO) {
            if (track.isCompressed) {
                val loadProg = SeparationProgress(
                    stage = SeparationStage.DECODING,
                    fraction = 0.5f,
                    statusText = "Loading '${track.title}' from library..."
                )
                StemSessionHolder.updateProcessing(true, title = track.title, progress = loadProg)
                _uiState.update { it.copy(errorMessage = null) }
            }

            try {
                val playableStems = libraryRepository.prepareForPlayback(track, playbackCacheDir)
                player.load(playableStems)
                applyGains(instVolume = 1f, vocalVolume = 0f, instMuted = false, vocalMuted = false)
                StemSessionHolder.updateProcessing(false)
                StemSessionHolder.updateActiveStems(playableStems, mixLabel = "Instruments Only")

                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = null,
                        stems = playableStems,
                        activeTrackId = track.id,
                        canReprocessCurrentTrack = false,
                        durationMs = playableStems.durationMs,
                        positionMs = 0L,
                        instrumentalVolume = 1f,
                        vocalVolume = 0f,
                        instrumentalMuted = false,
                        vocalMuted = false,
                        activePreset = MixPreset.INSTRUMENTS_ONLY,
                        errorMessage = null
                    )
                }
            } catch (e: Throwable) {
                StemSessionHolder.updateProcessing(false)
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = null,
                        errorMessage = e.message ?: "Failed to open saved track."
                    )
                }
            }
        }
    }

    fun deleteSavedTrack(track: SavedTrack) {
        viewModelScope.launch(Dispatchers.IO) {
            val isActive = _uiState.value.activeTrackId == track.id
            if (isActive) {
                player.pause()
                playbackCacheDir.listFiles()?.forEach { it.delete() }
                StemSessionHolder.updateActiveStems(null)
            }
            libraryRepository.delete(track.id)
            val updated = libraryRepository.listAll()
            _uiState.update { state ->
                state.copy(
                    savedTracks = updated,
                    stems = if (isActive) null else state.stems,
                    activeTrackId = if (isActive) null else state.activeTrackId,
                    canReprocessCurrentTrack = if (isActive) false else state.canReprocessCurrentTrack,
                    isPlaying = if (isActive) false else state.isPlaying,
                    positionMs = if (isActive) 0L else state.positionMs,
                    durationMs = if (isActive) 0L else state.durationMs,
                    statusMessage = "Deleted '${track.title}' from library"
                )
            }
        }
    }

    private suspend fun runSeparation(decoded: DecodedAudio) {
        val engine = modelRepository.resolveEngine(_uiState.value.enginePreference)
        val separated = engine.separate(decoded) { sepProgress ->
            val p = SeparationProgress(
                stage = SeparationStage.SEPARATING,
                fraction = 0.30f + sepProgress * 0.65f,
                statusText = "Isolating instruments via ${engine.name} (${(sepProgress * 100).toInt()}%)..."
            )
            StemSessionHolder.updateProcessing(true, title = decoded.title, progress = p)
        }

        StemSessionHolder.updateProcessing(
            true,
            title = decoded.title,
            progress = SeparationProgress(
                stage = SeparationStage.FINALIZING,
                fraction = 0.95f,
                statusText = "Compressing stems (0%)..."
            )
        )

        val savedTrack = withContext(Dispatchers.IO) {
            libraryRepository.save(separated) { compProgress ->
                val p = SeparationProgress(
                    stage = SeparationStage.FINALIZING,
                    fraction = 0.95f + compProgress * 0.05f,
                    statusText = "Compressing stems (${(compProgress * 100).toInt()}%)..."
                )
                StemSessionHolder.updateProcessing(true, title = decoded.title, progress = p)
            }
        }

        val playableStems = withContext(Dispatchers.IO) {
            if (!savedTrack.isCompressed) {
                savedTrack.toSeparatedStems()
            } else {
                if (!playbackCacheDir.exists()) playbackCacheDir.mkdirs()
                playbackCacheDir.listFiles()?.forEach { it.delete() }
                val warmInst = File(playbackCacheDir, "${savedTrack.id}_inst.pcm")
                val warmVox = File(playbackCacheDir, "${savedTrack.id}_vox.pcm")
                if (!separated.instrumentalFile.renameTo(warmInst)) {
                    separated.instrumentalFile.copyTo(warmInst, overwrite = true)
                    separated.instrumentalFile.delete()
                }
                if (!separated.vocalsFile.renameTo(warmVox)) {
                    separated.vocalsFile.copyTo(warmVox, overwrite = true)
                    separated.vocalsFile.delete()
                }
                savedTrack.toSeparatedStems(
                    playableInstrumentalFile = warmInst,
                    playableVocalsFile = warmVox,
                    playableFrameCount = separated.frameCount
                )
            }
        }
        val updatedLibrary = withContext(Dispatchers.IO) {
            libraryRepository.listAll()
        }

        player.load(playableStems)
        applyGains(instVolume = 1f, vocalVolume = 0f, instMuted = false, vocalMuted = false)
        StemSessionHolder.updateActiveStems(playableStems, mixLabel = "Instruments Only")
        StemSessionHolder.updateProcessing(false)

        _uiState.update {
            it.copy(
                isProcessing = false,
                progress = null,
                stems = playableStems,
                activeTrackId = savedTrack.id,
                savedTracks = updatedLibrary,
                canReprocessCurrentTrack = decoded.pcmFile.exists(),
                durationMs = playableStems.durationMs,
                positionMs = 0L,
                instrumentalVolume = 1f,
                vocalVolume = 0f,
                instrumentalMuted = false,
                vocalMuted = false,
                activePreset = MixPreset.INSTRUMENTS_ONLY,
                statusMessage = "Saved & isolated in ${formatElapsed(playableStems.processingTimeMs)}"
            )
        }
    }

    fun cancelSeparation() {
        activeSeparationJob?.cancel()
    }

    fun togglePlayPause() {
        val willPlay = !player.playbackState.value.isPlaying
        player.togglePlayPause()
        if (willPlay && _uiState.value.stems != null) {
            StemSoloService.startOrSync(appContext)
        }
    }

    fun seekToFraction(fraction: Float) {
        val duration = _uiState.value.durationMs
        if (duration <= 0L) return
        val targetMs = (fraction.coerceIn(0f, 1f) * duration).toLong()
        player.seekToMs(targetMs)
        StemSessionHolder.notifySeeked()
    }

    fun skipByMs(deltaMs: Long) {
        val target = (_uiState.value.positionMs + deltaMs).coerceIn(0L, _uiState.value.durationMs)
        player.seekToMs(target)
        StemSessionHolder.notifySeeked()
    }

    fun selectPreset(preset: MixPreset) {
        val (instVol, voxVol) = when (preset) {
            MixPreset.INSTRUMENTS_ONLY -> 1f to 0f
            MixPreset.ORIGINAL -> 1f to 1f
            MixPreset.VOCALS_ONLY -> 0f to 1f
        }
        applyGains(instVol, voxVol, instMuted = false, vocalMuted = false)
        StemSessionHolder.updateMixLabel(mixLabelFor(instVol, voxVol, false, false, preset))
        _uiState.update {
            it.copy(
                instrumentalVolume = instVol,
                vocalVolume = voxVol,
                instrumentalMuted = false,
                vocalMuted = false,
                activePreset = preset
            )
        }
    }

    fun setInstrumentalVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        val state = _uiState.value
        val muted = false
        val preset = detectPreset(v, state.vocalVolume, muted, state.vocalMuted)
        applyGains(v, state.vocalVolume, muted, state.vocalMuted)
        StemSessionHolder.updateMixLabel(mixLabelFor(v, state.vocalVolume, muted, state.vocalMuted, preset))
        _uiState.update {
            it.copy(
                instrumentalVolume = v,
                instrumentalMuted = muted,
                activePreset = preset
            )
        }
    }

    fun setVocalVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        val state = _uiState.value
        val muted = false
        val preset = detectPreset(state.instrumentalVolume, v, state.instrumentalMuted, muted)
        applyGains(state.instrumentalVolume, v, state.instrumentalMuted, muted)
        StemSessionHolder.updateMixLabel(mixLabelFor(state.instrumentalVolume, v, state.instrumentalMuted, muted, preset))
        _uiState.update {
            it.copy(
                vocalVolume = v,
                vocalMuted = muted,
                activePreset = preset
            )
        }
    }

    fun toggleInstrumentalMute() {
        val state = _uiState.value
        val newMuted = !state.instrumentalMuted
        val preset = detectPreset(state.instrumentalVolume, state.vocalVolume, newMuted, state.vocalMuted)
        applyGains(state.instrumentalVolume, state.vocalVolume, newMuted, state.vocalMuted)
        StemSessionHolder.updateMixLabel(mixLabelFor(state.instrumentalVolume, state.vocalVolume, newMuted, state.vocalMuted, preset))
        _uiState.update {
            it.copy(
                instrumentalMuted = newMuted,
                activePreset = preset
            )
        }
    }

    fun toggleVocalMute() {
        val state = _uiState.value
        val newMuted = !state.vocalMuted
        val preset = detectPreset(state.instrumentalVolume, state.vocalVolume, state.instrumentalMuted, newMuted)
        applyGains(state.instrumentalVolume, state.vocalVolume, state.instrumentalMuted, newMuted)
        StemSessionHolder.updateMixLabel(mixLabelFor(state.instrumentalVolume, state.vocalVolume, state.instrumentalMuted, newMuted, preset))
        _uiState.update {
            it.copy(
                vocalMuted = newMuted,
                activePreset = preset
            )
        }
    }

    fun setEnginePreference(preference: EnginePreference) {
        _uiState.update { it.copy(enginePreference = preference) }
    }

    fun onModelSelected(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val imported = modelRepository.importModel(uri)
                refreshModelInfo()
                _uiState.update {
                    it.copy(
                        enginePreference = EnginePreference.TFLITE_MODEL,
                        statusMessage = "Loaded model: ${imported.displayName}"
                    )
                }
            } catch (e: Throwable) {
                _uiState.update {
                    it.copy(errorMessage = e.message ?: "Failed to import .tflite model.")
                }
            }
        }
    }

    fun removeImportedModel() {
        viewModelScope.launch(Dispatchers.IO) {
            modelRepository.clearImportedModel()
            refreshModelInfo()
            _uiState.update {
                it.copy(
                    enginePreference = EnginePreference.AUTO,
                    statusMessage = "Removed imported model. Using built-in Spectral DSP."
                )
            }
        }
    }

    fun exportInstrumental(destinationUri: Uri) {
        val currentStems = _uiState.value.stems ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isExporting = true, errorMessage = null) }
            try {
                val contentResolver = appContext.contentResolver
                contentResolver.openOutputStream(destinationUri)?.use { out ->
                    WavFileWriter.writeFromPcm16File(
                        outputStream = out,
                        pcm16File = currentStems.instrumentalFile,
                        sampleRate = currentStems.sampleRate
                    )
                } ?: throw IllegalStateException("Could not open destination file for writing.")

                _uiState.update {
                    it.copy(
                        isExporting = false,
                        statusMessage = "Instrumental WAV exported successfully!"
                    )
                }
            } catch (e: Throwable) {
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        errorMessage = e.message ?: "Failed to export instrumental WAV."
                    )
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun suggestedExportFilename(): String {
        val title = _uiState.value.stems?.title ?: "track"
        val clean = title.replace(Regex("[^a-zA-Z0-9._ -]"), "").trim().ifEmpty { "track" }
        return "${clean}_instrumental.wav"
    }

    private fun refreshLibrary() {
        viewModelScope.launch(Dispatchers.IO) {
            val tracks = libraryRepository.listAll()
            _uiState.update { state ->
                val matchingId = state.activeTrackId ?: tracks.firstOrNull {
                    it.title == state.stems?.title
                }?.id
                state.copy(savedTracks = tracks, activeTrackId = matchingId)
            }
        }
    }

    private fun refreshModelInfo() {
        val found = modelRepository.findAvailableModel()
        _uiState.update {
            it.copy(
                availableModelName = found?.displayName,
                isImportedModel = found is TFLiteModelSource.LocalFile
            )
        }
    }

    private fun applyGains(instVolume: Float, vocalVolume: Float, instMuted: Boolean, vocalMuted: Boolean) {
        player.setGains(
            instrumental = if (instMuted) 0f else instVolume,
            vocal = if (vocalMuted) 0f else vocalVolume
        )
    }

    private fun detectPreset(
        instVol: Float,
        voxVol: Float,
        instMuted: Boolean,
        voxMuted: Boolean
    ): MixPreset? {
        val effectiveInst = if (instMuted) 0f else instVol
        val effectiveVox = if (voxMuted) 0f else voxVol
        return when {
            effectiveInst >= 0.95f && effectiveVox <= 0.05f -> MixPreset.INSTRUMENTS_ONLY
            effectiveInst >= 0.95f && effectiveVox >= 0.95f -> MixPreset.ORIGINAL
            effectiveInst <= 0.05f && effectiveVox >= 0.95f -> MixPreset.VOCALS_ONLY
            else -> null
        }
    }

    private fun mixLabelFor(
        instVol: Float,
        voxVol: Float,
        instMuted: Boolean,
        voxMuted: Boolean,
        preset: MixPreset?
    ): String {
        return when (preset) {
            MixPreset.INSTRUMENTS_ONLY -> "Instruments Only"
            MixPreset.ORIGINAL -> "Original Mix"
            MixPreset.VOCALS_ONLY -> "Vocals Only"
            null -> {
                val iPct = if (instMuted) 0 else (instVol * 100).toInt()
                val vPct = if (voxMuted) 0 else (voxVol * 100).toInt()
                "Mix: $iPct% Instruments • $vPct% Vocals"
            }
        }
    }

    private fun formatElapsed(ms: Long): String {
        return if (ms < 1000L) "${ms}ms" else String.format("%.1fs", ms / 1000.0)
    }

    companion object {
        @Volatile
        private var activeSeparationJob: Job? = null
    }
}
