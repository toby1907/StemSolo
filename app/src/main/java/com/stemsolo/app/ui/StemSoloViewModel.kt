package com.stemsolo.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.stemsolo.app.audio.AacM4aCodec
import com.stemsolo.app.audio.AudioDecoder
import com.stemsolo.app.audio.AudioExporter
import com.stemsolo.app.audio.DecodedAudio
import com.stemsolo.app.audio.EnginePreference
import com.stemsolo.app.audio.ExportFormat
import com.stemsolo.app.audio.LibraryFilter
import com.stemsolo.app.audio.MasterEqPreset
import com.stemsolo.app.audio.MasterEqSettings
import com.stemsolo.app.audio.MetronomeMath
import com.stemsolo.app.audio.MixPreset
import com.stemsolo.app.audio.PlaybackQueue
import com.stemsolo.app.audio.PracticeMath
import com.stemsolo.app.audio.QueueNavigationResult
import com.stemsolo.app.audio.RecordingAlignment
import com.stemsolo.app.audio.RecordingCountInPlayer
import com.stemsolo.app.audio.RepeatMode
import com.stemsolo.app.audio.SavedTrack
import com.stemsolo.app.audio.SeparatedStems
import com.stemsolo.app.audio.SeparationProgress
import com.stemsolo.app.audio.SeparationStage
import com.stemsolo.app.audio.StemType
import com.stemsolo.app.audio.TrackLibraryRepository
import com.stemsolo.app.audio.VocalFxPreset
import com.stemsolo.app.audio.VocalFxSettings
import com.stemsolo.app.audio.VocalOverdubInput
import com.stemsolo.app.audio.VocalRecorder
import com.stemsolo.app.audio.VocalTakeTrack
import com.stemsolo.app.lyrics.LrcLibClient
import com.stemsolo.app.lyrics.LrcParser
import com.stemsolo.app.lyrics.LrcSearchResult
import com.stemsolo.app.lyrics.LyricLine
import com.stemsolo.app.lyrics.LyricsTrack
import com.stemsolo.app.ml.ModelRepository
import com.stemsolo.app.ml.TFLiteModelSource
import com.stemsolo.app.service.StemSessionHolder
import com.stemsolo.app.service.StemSoloService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ShareAudioPayload(
    val uri: Uri,
    val mimeType: String,
    val fileName: String
)

data class StemSoloUiState(
    val isProcessing: Boolean = false,
    val progress: SeparationProgress? = null,
    val stems: SeparatedStems? = null,
    val activeTrackId: String? = null,
    val savedTracks: List<SavedTrack> = emptyList(),
    val libraryQuery: String = "",
    val libraryFilter: LibraryFilter = LibraryFilter.ALL,
    val canReprocessCurrentTrack: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val stemLevels: Map<StemType, Float> = emptyMap(),
    val masterLevel: Float = 0f,
    val vocalTakeLevel: Float = 0f,
    val isRecording: Boolean = false,
    val micLevel: Float = 0f,
    val recordedDurationMs: Long = 0L,
    val vocalTakes: List<VocalTakeTrack> = emptyList(),
    val vocalTake: VocalTakeTrack? = null,
    val vocalTakeGain: Float = 1.0f,
    val isVocalTakeMuted: Boolean = false,
    val vocalTakeOffsetMs: Int = RecordingAlignment.DEFAULT_OFFSET_MS,
    val vocalFx: VocalFxSettings = VocalFxSettings(),
    val lyrics: LyricsTrack? = null,
    val isSyncingLyrics: Boolean = false,
    val syncCursorIndex: Int = 0,
    val isSearchingLyrics: Boolean = false,
    val lyricsSearchQuery: String = "",
    val lyricsSearchResults: List<LrcSearchResult> = emptyList(),
    val lyricsSearchError: String? = null,
    val playbackSpeed: Float = 1.0f,
    val pitchSemitones: Int = 0,
    val loopStartMs: Long? = null,
    val loopEndMs: Long? = null,
    val isLoopEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val isShuffleEnabled: Boolean = false,
    val masterEq: MasterEqSettings = MasterEqSettings(),
    val metronomeEnabled: Boolean = false,
    val metronomeBpm: Int = MetronomeMath.DEFAULT_BPM,
    val metronomeVolume: Float = 0.65f,
    val countInEnabled: Boolean = true,
    val countInBeatRemaining: Int? = null,
    val stemVolumes: Map<StemType, Float> = defaultInstrumentalVolumes(),
    val mutedStems: Set<StemType> = emptySet(),
    val soloStem: StemType? = null,
    val activePreset: MixPreset? = MixPreset.INSTRUMENTS_ONLY,
    val availableModels: List<TFLiteModelSource> = emptyList(),
    val selectedModelName: String? = null,
    val isImportedModel: Boolean = false,
    val enginePreference: EnginePreference = EnginePreference.AUTO,
    val isExporting: Boolean = false,
    val exportStatusLabel: String? = null,
    val pendingShare: ShareAudioPayload? = null,
    val errorMessage: String? = null,
    val statusMessage: String? = null
) {
    val activeEngineLabel: String
        get() = when {
            enginePreference == EnginePreference.SPECTRAL_DSP -> "Spectral DSP"
            selectedModelName?.contains("4stem", ignoreCase = true) == true -> "4-Stem AI"
            selectedModelName?.contains("2stem", ignoreCase = true) == true -> "2-Stem AI"
            selectedModelName != null -> "AI Model"
            else -> "Spectral DSP"
        }

    val totalLibraryBytes: Long
        get() = savedTracks.sumOf { it.sizeBytes }

    val filteredSavedTracks: List<SavedTrack>
        get() {
            val q = libraryQuery.trim()
            return savedTracks.filter { track ->
                libraryFilter.matches(track) && (
                    q.isEmpty() ||
                        track.title.contains(q, ignoreCase = true) ||
                        track.engineName.contains(q, ignoreCase = true)
                    )
            }
        }

    val hasActiveVocalTake: Boolean
        get() = vocalTake != null && !isVocalTakeMuted && vocalTakeGain > 0.01f

    fun effectiveGain(stemType: StemType): Float {
        val solo = soloStem
        if (solo != null) {
            return if (stemType == solo) (stemVolumes[stemType] ?: 1f) else 0f
        }
        return if (stemType in mutedStems) 0f else (stemVolumes[stemType] ?: 1f)
    }

    fun isEffectivelyMuted(stemType: StemType): Boolean = effectiveGain(stemType) <= 0.005f

    companion object {
        fun defaultInstrumentalVolumes(): Map<StemType, Float> = mapOf(
            StemType.INSTRUMENTS to 1f,
            StemType.DRUMS to 1f,
            StemType.BASS to 1f,
            StemType.OTHER to 1f,
            StemType.VOCALS to 0f
        )
    }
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
    private val recordingCacheDir = File(appContext.cacheDir, "active_recording")
    private val vocalRecorder = VocalRecorder(recordingCacheDir)
    private val player = StemSessionHolder.player
    @Volatile
    private var playbackStartedForRecording = false
    private var settingsPersistJob: Job? = null
    private var lyricsSearchJob: Job? = null
    private var trackSwitchJob: Job? = null
    private var countInJob: Job? = null
    private var tapTempoTimestamps: List<Long> = emptyList()
    private var shuffledTrackOrder: List<String> = emptyList()

    private var cachedDecodedAudio: DecodedAudio? = null

    private val _uiState = MutableStateFlow(StemSoloUiState())
    val uiState: StateFlow<StemSoloUiState> = _uiState.asStateFlow()

    init {
        StemSessionHolder.cancelSeparationCallback = { cancelSeparation() }
        StemSessionHolder.skipPreviousCallback = {
            if (_uiState.value.stems != null && !_uiState.value.isProcessing) {
                skipToPreviousTrack()
                true
            } else {
                false
            }
        }
        StemSessionHolder.skipNextCallback = {
            if (_uiState.value.stems != null && !_uiState.value.isProcessing) {
                skipToNextTrack()
                true
            } else {
                false
            }
        }
        player.setRepeatSingleTrack(_uiState.value.repeatMode == RepeatMode.ONE)
        player.onTrackCompleted = { handleTrackCompleted() }
        player.onMissingCacheFiles = { recoverActiveTrackFromLibrary(autoPlay = true) }
        restoreFromActiveSession()
        refreshModelInfo()
        refreshLibrary()

        viewModelScope.launch {
            player.playbackState.collect { playback ->
                if (playback.isPlaying && _uiState.value.isRecording) {
                    playbackStartedForRecording = true
                }
                val shouldAutoStopRecording = !playback.isPlaying &&
                    _uiState.value.isRecording &&
                    playbackStartedForRecording
                _uiState.update { state ->
                    state.copy(
                        isPlaying = playback.isPlaying,
                        positionMs = playback.positionMs,
                        durationMs = if (playback.durationMs > 0) playback.durationMs else state.durationMs,
                        stemLevels = playback.stemLevels,
                        masterLevel = playback.masterLevel,
                        vocalTakeLevel = playback.vocalTakeLevel
                    )
                }
                if (shouldAutoStopRecording) {
                    stopVocalRecording()
                }
            }
        }

        viewModelScope.launch {
            vocalRecorder.recordingState.collect { rec ->
                _uiState.update { state ->
                    state.copy(
                        isRecording = rec.isRecording,
                        micLevel = rec.micLevel,
                        recordedDurationMs = rec.recordedMs
                    )
                }
            }
        }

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
        discardVocalTakeInternal()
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

    fun openSavedTrack(
        track: SavedTrack,
        autoPlay: Boolean = false,
        preservePreset: Boolean = false
    ) {
        if (_uiState.value.isProcessing) return
        if (track.stemFiles.values.any { !it.exists() }) {
            _uiState.update { it.copy(errorMessage = "Saved audio files for '${track.title}' are missing.") }
            refreshLibrary()
            return
        }

        val previousPreset = if (preservePreset) {
            _uiState.value.activePreset ?: MixPreset.INSTRUMENTS_ONLY
        } else {
            MixPreset.INSTRUMENTS_ONLY
        }

        trackSwitchJob?.cancel()
        player.pause()
        discardVocalTakeInternal()
        trackSwitchJob = StemSessionHolder.workScope.launch(Dispatchers.IO) {
            if (track.isCompressed && !autoPlay) {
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
                val restoredTakes = libraryRepository.loadVocalTakesForPlayback(track.id, recordingCacheDir)
                val restoredActiveTake = restoredTakes?.activeTake
                val restoredLyrics = libraryRepository.loadLyrics(track.id)
                val initialVolumes = volumesForPreset(previousPreset)
                val mixLabel = mixLabelFor(playableStems.orderedStems, initialVolumes, previousPreset, solo = null)

                player.load(playableStems)
                player.setStemGains(initialVolumes)
                player.setPlaybackSpeed(1.0f)
                player.setPitchSemitones(0)
                player.setRepeatSingleTrack(_uiState.value.repeatMode == RepeatMode.ONE)
                if (restoredTakes != null && restoredActiveTake != null) {
                    player.setVocalTake(restoredActiveTake)
                    player.setVocalTakeGain(restoredTakes.gain)
                    player.setVocalTakeOffsetMs(restoredTakes.offsetMs)
                    player.setVocalFxSettings(restoredTakes.fxSettings)
                }
                StemSessionHolder.updatePlaybackSpeed(1.0f)
                StemSessionHolder.updateProcessing(false)
                StemSessionHolder.updateActiveStems(playableStems, mixLabel = mixLabel)

                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = null,
                        stems = playableStems,
                        activeTrackId = track.id,
                        canReprocessCurrentTrack = false,
                        durationMs = playableStems.durationMs,
                        positionMs = 0L,
                        playbackSpeed = 1.0f,
                        pitchSemitones = 0,
                        loopStartMs = null,
                        loopEndMs = null,
                        isLoopEnabled = false,
                        stemVolumes = initialVolumes,
                        mutedStems = emptySet(),
                        soloStem = null,
                        activePreset = previousPreset,
                        vocalTakes = restoredTakes?.takes ?: emptyList(),
                        vocalTake = restoredActiveTake,
                        vocalTakeGain = restoredTakes?.gain ?: 1.0f,
                        isVocalTakeMuted = false,
                        vocalTakeOffsetMs = restoredTakes?.offsetMs ?: RecordingAlignment.DEFAULT_OFFSET_MS,
                        vocalFx = restoredTakes?.fxSettings ?: VocalFxSettings(),
                        lyrics = restoredLyrics,
                        isSyncingLyrics = false,
                        syncCursorIndex = 0,
                        statusMessage = if (!autoPlay && restoredTakes != null && restoredActiveTake != null) {
                            val countLabel = if (restoredTakes.takes.size > 1) "${restoredTakes.takes.size} takes" else formatElapsed(restoredActiveTake.durationMs)
                            "Restored saved vocals ($countLabel)"
                        } else {
                            null
                        },
                        errorMessage = null
                    )
                }

                if (autoPlay) {
                    player.play()
                    StemSoloService.startOrSync(appContext)
                }
            } catch (_: CancellationException) {
                StemSessionHolder.updateProcessing(false)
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

    fun cycleRepeatMode() {
        val nextMode = _uiState.value.repeatMode.next()
        player.setRepeatSingleTrack(nextMode == RepeatMode.ONE && !_uiState.value.isRecording)
        _uiState.update {
            it.copy(
                repeatMode = nextMode,
                statusMessage = nextMode.label
            )
        }
    }

    fun toggleShuffle() {
        val state = _uiState.value
        val nextShuffle = !state.isShuffleEnabled
        shuffledTrackOrder = if (nextShuffle) {
            PlaybackQueue.buildShuffledOrder(
                trackIds = state.savedTracks.map { it.id },
                currentTrackId = state.activeTrackId
            )
        } else {
            emptyList()
        }
        _uiState.update {
            it.copy(
                isShuffleEnabled = nextShuffle,
                statusMessage = if (nextShuffle) "Shuffle On" else "Shuffle Off"
            )
        }
    }

    private fun activeQueueTrackIds(state: StemSoloUiState): List<String> {
        val rawIds = state.savedTracks.map { it.id }
        if (!state.isShuffleEnabled) return rawIds
        val reconciled = PlaybackQueue.reconcileShuffledOrder(
            existingOrder = shuffledTrackOrder,
            latestTrackIds = rawIds,
            currentTrackId = state.activeTrackId
        )
        shuffledTrackOrder = reconciled
        return reconciled
    }

    fun skipToNextTrack() {
        val state = _uiState.value
        if (state.isProcessing || state.isRecording) return
        val tracks = state.savedTracks
        val queueIds = activeQueueTrackIds(state)
        val action = PlaybackQueue.resolveManualNext(
            trackIds = queueIds,
            currentTrackId = state.activeTrackId,
            repeatMode = state.repeatMode
        )
        executeQueueAction(action, tracks, autoPlay = true)
    }

    fun skipToPreviousTrack() {
        val state = _uiState.value
        if (state.isProcessing || state.isRecording) return
        val tracks = state.savedTracks
        val queueIds = activeQueueTrackIds(state)
        val action = PlaybackQueue.resolveManualPrevious(
            trackIds = queueIds,
            currentTrackId = state.activeTrackId,
            positionMs = state.positionMs
        )
        executeQueueAction(action, tracks, autoPlay = true)
    }

    private fun handleTrackCompleted() {
        val state = _uiState.value
        if (state.isProcessing || state.isRecording) return
        val tracks = state.savedTracks
        val queueIds = activeQueueTrackIds(state)
        val action = PlaybackQueue.resolveOnTrackComplete(
            trackIds = queueIds,
            currentTrackId = state.activeTrackId,
            repeatMode = state.repeatMode
        )
        executeQueueAction(action, tracks, autoPlay = true)
    }

    private fun executeQueueAction(
        action: QueueNavigationResult,
        tracks: List<SavedTrack>,
        autoPlay: Boolean
    ) {
        when (action) {
            is QueueNavigationResult.PlayTrack -> {
                val target = tracks.firstOrNull { it.id == action.trackId } ?: return
                openSavedTrack(target, autoPlay = autoPlay, preservePreset = true)
            }
            QueueNavigationResult.RestartCurrent -> {
                player.seekToMs(0L)
                StemSessionHolder.notifySeeked()
                if (autoPlay && !player.playbackState.value.isPlaying) {
                    player.play()
                    StemSoloService.startOrSync(appContext)
                }
            }
            QueueNavigationResult.Stop -> {
                // Player already stopped cleanly at EOF
            }
        }
    }

    private fun volumesForPreset(preset: MixPreset): Map<StemType, Float> = when (preset) {
        MixPreset.INSTRUMENTS_ONLY -> StemSoloUiState.defaultInstrumentalVolumes()
        MixPreset.ORIGINAL -> StemType.entries.associateWith { 1f }
        MixPreset.VOCALS_ONLY -> StemType.entries.associateWith { if (it == StemType.VOCALS) 1f else 0f }
        MixPreset.DRUMS_ONLY -> StemType.entries.associateWith { if (it == StemType.DRUMS) 1f else 0f }
        MixPreset.BASS_ONLY -> StemType.entries.associateWith { if (it == StemType.BASS) 1f else 0f }
        MixPreset.OTHER_ONLY -> StemType.entries.associateWith { if (it == StemType.OTHER) 1f else 0f }
    }

    fun deleteSavedTrack(track: SavedTrack) {
        viewModelScope.launch(Dispatchers.IO) {
            val isActive = _uiState.value.activeTrackId == track.id
            if (isActive) {
                discardVocalTakeInternal()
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
                    lyrics = if (isActive) null else state.lyrics,
                    isSyncingLyrics = if (isActive) false else state.isSyncingLyrics,
                    statusMessage = "Deleted '${track.title}' from library"
                )
            }
        }
    }

    fun setLibraryQuery(query: String) {
        _uiState.update { it.copy(libraryQuery = query) }
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _uiState.update { it.copy(libraryFilter = filter) }
    }

    fun renameSavedTrack(track: SavedTrack, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty() || cleaned == track.title) return
        viewModelScope.launch(Dispatchers.IO) {
            val savedName = libraryRepository.rename(track.id, cleaned) ?: return@launch
            val updated = libraryRepository.listAll()
            val isActive = _uiState.value.activeTrackId == track.id
            val updatedStems = if (isActive) _uiState.value.stems?.copy(title = savedName) else _uiState.value.stems
            if (isActive && updatedStems != null) {
                StemSessionHolder.updateActiveStems(updatedStems)
            }
            _uiState.update { state ->
                state.copy(
                    savedTracks = updated,
                    stems = updatedStems,
                    statusMessage = "Renamed to \"$savedName\""
                )
            }
        }
    }

    private suspend fun runSeparation(decoded: DecodedAudio) {
        val stateSnap = _uiState.value
        val engine = modelRepository.resolveEngine(stateSnap.enginePreference, stateSnap.selectedModelName)
        val separated = engine.separate(decoded) { sepProgress ->
            val p = SeparationProgress(
                stage = SeparationStage.SEPARATING,
                fraction = 0.30f + sepProgress * 0.65f,
                statusText = "Isolating stems via ${engine.name} (${(sepProgress * 100).toInt()}%)..."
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
                val warmMap = LinkedHashMap<StemType, File>()
                for ((type, srcFile) in separated.stemFiles) {
                    val warmFile = File(playbackCacheDir, "${savedTrack.id}_${type.key}.pcm")
                    if (!srcFile.renameTo(warmFile)) {
                        srcFile.copyTo(warmFile, overwrite = true)
                        srcFile.delete()
                    }
                    warmMap[type] = warmFile
                }
                savedTrack.toSeparatedStems(
                    playableStemFiles = warmMap,
                    playableFrameCount = separated.frameCount
                )
            }
        }
        val updatedLibrary = withContext(Dispatchers.IO) {
            libraryRepository.listAll()
        }

        val initialVolumes = StemSoloUiState.defaultInstrumentalVolumes()
        player.load(playableStems)
        player.setStemGains(initialVolumes)
        player.setPlaybackSpeed(1.0f)
        player.setPitchSemitones(0)
        StemSessionHolder.updatePlaybackSpeed(1.0f)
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
                playbackSpeed = 1.0f,
                pitchSemitones = 0,
                loopStartMs = null,
                loopEndMs = null,
                isLoopEnabled = false,
                stemVolumes = initialVolumes,
                mutedStems = emptySet(),
                soloStem = null,
                activePreset = MixPreset.INSTRUMENTS_ONLY,
                lyrics = null,
                isSyncingLyrics = false,
                syncCursorIndex = 0,
                statusMessage = "Saved & isolated in ${formatElapsed(playableStems.processingTimeMs)}"
            )
        }
    }

    fun cancelSeparation() {
        activeSeparationJob?.cancel()
    }

    fun togglePlayPause() {
        if (_uiState.value.isRecording) {
            stopVocalRecording()
            return
        }
        val willPlay = !player.playbackState.value.isPlaying
        if (willPlay && !player.hasPlayableFiles()) {
            recoverActiveTrackFromLibrary(autoPlay = true)
            return
        }
        player.togglePlayPause()
        if (willPlay && _uiState.value.stems != null) {
            StemSoloService.startOrSync(appContext)
        }
    }

    private fun recoverActiveTrackFromLibrary(autoPlay: Boolean) {
        val state = _uiState.value
        if (state.isProcessing) return
        val activeId = state.activeTrackId
        val target = state.savedTracks.firstOrNull { it.id == activeId }
            ?: state.savedTracks.firstOrNull { it.title == state.stems?.title }
            ?: return
        openSavedTrack(target, autoPlay = autoPlay, preservePreset = true)
    }

    fun startVocalRecording() {
        val state = _uiState.value
        val currentStems = state.stems ?: return
        if (state.isProcessing || state.isRecording) return
        if (state.countInBeatRemaining != null) {
            cancelCountIn()
            return
        }

        // Keep backing track at 1.0x speed during recording so mic & backing stay sample-rate locked
        if (state.playbackSpeed != 1.0f) {
            setPlaybackSpeed(1.0f)
        }

        // If at end of song, restart from 0:00
        if (state.durationMs > 1000L && state.positionMs >= state.durationMs - 500L) {
            player.seekToMs(0L)
        }

        if (state.countInEnabled) {
            player.pause()
            countInJob?.cancel()
            countInJob = viewModelScope.launch(Dispatchers.Default) {
                try {
                    val finished = RecordingCountInPlayer.playCountIn(
                        bpm = _uiState.value.metronomeBpm,
                        sampleRate = currentStems.sampleRate
                    ) { beat ->
                        _uiState.update { it.copy(countInBeatRemaining = beat) }
                    }
                    _uiState.update { it.copy(countInBeatRemaining = null) }
                    if (finished) {
                        beginActualVocalRecording(currentStems)
                    }
                } catch (_: CancellationException) {
                    _uiState.update { it.copy(countInBeatRemaining = null) }
                }
            }
        } else {
            beginActualVocalRecording(currentStems)
        }
    }

    fun cancelCountIn() {
        countInJob?.cancel()
        countInJob = null
        _uiState.update { it.copy(countInBeatRemaining = null) }
    }

    private fun beginActualVocalRecording(currentStems: SeparatedStems) {
        val startFrame = player.currentFrame()
        playbackStartedForRecording = false
        player.setRepeatSingleTrack(false)
        player.setVocalTakeMutedForRecording(true)

        val started = vocalRecorder.start(
            sampleRate = currentStems.sampleRate,
            startFrame = startFrame,
            onError = { err ->
                player.setVocalTakeMutedForRecording(false)
                player.pause()
                _uiState.update { it.copy(errorMessage = err, isRecording = false, micLevel = 0f) }
            }
        )
        if (!started) {
            player.setVocalTakeMutedForRecording(false)
            return
        }

        if (!player.playbackState.value.isPlaying) {
            player.play()
            StemSoloService.startOrSync(appContext)
        }
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun toggleCountInEnabled() {
        _uiState.update { it.copy(countInEnabled = !it.countInEnabled) }
    }

    fun selectMasterEqPreset(preset: MasterEqPreset) {
        val updated = MasterEqSettings.fromPreset(preset)
        player.setMasterEqSettings(updated)
        _uiState.update { it.copy(masterEq = updated) }
    }

    fun setMasterEqBand(bassDb: Float? = null, midDb: Float? = null, trebleDb: Float? = null) {
        val cur = _uiState.value.masterEq
        val b = MasterEqSettings.clampDb(bassDb ?: cur.bassDb)
        val m = MasterEqSettings.clampDb(midDb ?: cur.midDb)
        val t = MasterEqSettings.clampDb(trebleDb ?: cur.trebleDb)
        val matched = MasterEqPreset.entries.firstOrNull {
            kotlin.math.abs(it.bassDb - b) < 0.05f &&
                kotlin.math.abs(it.midDb - m) < 0.05f &&
                kotlin.math.abs(it.trebleDb - t) < 0.05f
        }
        val updated = MasterEqSettings(bassDb = b, midDb = m, trebleDb = t, preset = matched)
        player.setMasterEqSettings(updated)
        _uiState.update { it.copy(masterEq = updated) }
    }

    fun toggleMetronomeEnabled() {
        val state = _uiState.value
        val next = !state.metronomeEnabled
        player.setMetronome(next, state.metronomeBpm, state.metronomeVolume)
        _uiState.update { it.copy(metronomeEnabled = next) }
    }

    fun adjustMetronomeBpm(delta: Int) {
        val state = _uiState.value
        val nextBpm = MetronomeMath.clampBpm(state.metronomeBpm + delta)
        player.setMetronome(state.metronomeEnabled, nextBpm, state.metronomeVolume)
        _uiState.update { it.copy(metronomeBpm = nextBpm) }
    }

    fun setMetronomeVolume(volume: Float) {
        val state = _uiState.value
        val clamped = volume.coerceIn(0f, 1f)
        player.setMetronome(state.metronomeEnabled, state.metronomeBpm, clamped)
        _uiState.update { it.copy(metronomeVolume = clamped) }
    }

    fun tapMetronomeTempo() {
        val now = System.currentTimeMillis()
        val (updatedTaps, computedBpm) = MetronomeMath.recordTap(tapTempoTimestamps, now)
        tapTempoTimestamps = updatedTaps
        if (computedBpm != null) {
            val state = _uiState.value
            player.setMetronome(state.metronomeEnabled, computedBpm, state.metronomeVolume)
            _uiState.update { it.copy(metronomeBpm = computedBpm) }
        }
    }

    fun stopVocalRecording() {
        if (!_uiState.value.isRecording && !playbackStartedForRecording) return
        playbackStartedForRecording = false
        player.pause()
        viewModelScope.launch {
            val stateBefore = _uiState.value
            val existingTakes = stateBefore.vocalTakes
            val nextNumber = (existingTakes.mapNotNull { it.label.removePrefix("Take ").toIntOrNull() }.maxOrNull() ?: existingTakes.size) + 1
            val takeId = "t${System.currentTimeMillis()}"
            val takeLabel = "Take $nextNumber"

            val take = vocalRecorder.stopAndFinalize(takeId = takeId, takeLabel = takeLabel)
            player.setVocalTakeMutedForRecording(false)
            player.setRepeatSingleTrack(_uiState.value.repeatMode == RepeatMode.ONE)
            if (take != null) {
                val state = _uiState.value
                val updatedTakes = (state.vocalTakes + take).takeLast(TrackLibraryRepository.MAX_VOCAL_TAKES)
                player.setVocalTake(take)
                player.setVocalTakeGain(if (state.isVocalTakeMuted) 0f else state.vocalTakeGain)
                player.setVocalTakeOffsetMs(state.vocalTakeOffsetMs)
                player.setVocalFxSettings(state.vocalFx)
                player.seekToMs(take.startMs)
                StemSessionHolder.notifySeeked()
                _uiState.update {
                    it.copy(
                        isRecording = false,
                        micLevel = 0f,
                        recordedDurationMs = 0L,
                        vocalTakes = updatedTakes,
                        vocalTake = take,
                        isVocalTakeMuted = false,
                        statusMessage = "Saved ${take.label} (${formatElapsed(take.durationMs)}) — tap Play to audition!"
                    )
                }
                val trackId = state.activeTrackId
                if (trackId != null) {
                    viewModelScope.launch(Dispatchers.IO) {
                        val saved = libraryRepository.saveVocalTakeSlot(
                            trackId = trackId,
                            take = take,
                            gain = state.vocalTakeGain,
                            offsetMs = state.vocalTakeOffsetMs,
                            fxSettings = state.vocalFx
                        )
                        if (saved) {
                            val updatedLibrary = libraryRepository.listAll()
                            _uiState.update { it.copy(savedTracks = updatedLibrary) }
                        }
                    }
                }
            } else {
                _uiState.update {
                    it.copy(
                        isRecording = false,
                        micLevel = 0f,
                        recordedDurationMs = 0L
                    )
                }
            }
        }
    }

    fun onMicPermissionDenied() {
        _uiState.update {
            it.copy(errorMessage = "Microphone permission is required to record vocals in Sing-Along Studio.")
        }
    }

    fun setVocalTakeGain(gain: Float) {
        val clamped = RecordingAlignment.clampVocalGain(gain)
        player.setVocalTakeGain(clamped)
        _uiState.update { it.copy(vocalTakeGain = clamped, isVocalTakeMuted = false) }
        persistVocalTakeSettingsDebounced()
    }

    fun toggleVocalTakeMute() {
        val nextMuted = !_uiState.value.isVocalTakeMuted
        player.setVocalTakeGain(if (nextMuted) 0f else _uiState.value.vocalTakeGain)
        _uiState.update { it.copy(isVocalTakeMuted = nextMuted) }
    }

    fun setVocalTakeOffsetMs(offsetMs: Int) {
        val clamped = RecordingAlignment.clampOffsetMs(offsetMs)
        player.setVocalTakeOffsetMs(clamped)
        _uiState.update { it.copy(vocalTakeOffsetMs = clamped) }
        persistVocalTakeSettingsDebounced()
    }

    fun resetVocalTakeOffset() {
        setVocalTakeOffsetMs(RecordingAlignment.DEFAULT_OFFSET_MS)
    }

    fun selectVocalFxPreset(preset: VocalFxPreset) {
        val updated = VocalFxSettings.fromPreset(
            preset = preset,
            mixGlueEnabled = if (preset == VocalFxPreset.RAW) false else _uiState.value.vocalFx.mixGlueEnabled || _uiState.value.vocalFx.isBypassed
        )
        player.setVocalFxSettings(updated)
        _uiState.update { it.copy(vocalFx = updated) }
        persistVocalTakeSettingsDebounced()
    }

    fun setVocalReverbMix(reverbMix: Float) {
        val current = _uiState.value.vocalFx
        val updated = current.copy(reverbMix = reverbMix.coerceIn(0f, 0.65f))
        player.setVocalFxSettings(updated)
        _uiState.update { it.copy(vocalFx = updated) }
        persistVocalTakeSettingsDebounced()
    }

    fun setVocalClarity(clarity: Float) {
        val current = _uiState.value.vocalFx
        val updated = current.copy(clarity = clarity.coerceIn(0f, 1f))
        player.setVocalFxSettings(updated)
        _uiState.update { it.copy(vocalFx = updated) }
        persistVocalTakeSettingsDebounced()
    }

    fun setVocalCompression(compression: Float) {
        val current = _uiState.value.vocalFx
        val updated = current.copy(compression = compression.coerceIn(0f, 1f))
        player.setVocalFxSettings(updated)
        _uiState.update { it.copy(vocalFx = updated) }
        persistVocalTakeSettingsDebounced()
    }

    fun setVocalDeEsser(deEsser: Float) {
        val current = _uiState.value.vocalFx
        val updated = current.copy(deEsser = deEsser.coerceIn(0f, 1f))
        player.setVocalFxSettings(updated)
        _uiState.update { it.copy(vocalFx = updated) }
        persistVocalTakeSettingsDebounced()
    }

    fun setVocalDoubler(doubler: Float) {
        val current = _uiState.value.vocalFx
        val updated = current.copy(doubler = doubler.coerceIn(0f, 1f))
        player.setVocalFxSettings(updated)
        _uiState.update { it.copy(vocalFx = updated) }
        persistVocalTakeSettingsDebounced()
    }

    fun selectVocalTake(takeId: String) {
        val state = _uiState.value
        val target = state.vocalTakes.firstOrNull { it.id == takeId } ?: return
        if (target.id == state.vocalTake?.id) return
        player.setVocalTake(target)
        _uiState.update { it.copy(vocalTake = target) }
        val trackId = state.activeTrackId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.setActiveVocalTake(trackId, target.id)
        }
    }

    fun toggleVocalMixGlue() {
        val current = _uiState.value.vocalFx
        val updated = current.copy(mixGlueEnabled = !current.mixGlueEnabled)
        player.setVocalFxSettings(updated)
        _uiState.update { it.copy(vocalFx = updated) }
        persistVocalTakeSettingsDebounced()
    }

    private fun persistVocalTakeSettingsDebounced() {
        val trackId = _uiState.value.activeTrackId ?: return
        if (_uiState.value.vocalTake == null) return
        settingsPersistJob?.cancel()
        settingsPersistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(250L)
            val snap = _uiState.value
            if (snap.activeTrackId == trackId && snap.vocalTake != null) {
                libraryRepository.updateVocalTakeSettings(
                    trackId = trackId,
                    gain = snap.vocalTakeGain,
                    offsetMs = snap.vocalTakeOffsetMs,
                    fxSettings = snap.vocalFx
                )
            }
        }
    }

    fun auditionVocalTakeFromStart() {
        val take = _uiState.value.vocalTake ?: return
        if (_uiState.value.isRecording) return
        player.seekToMs(take.startMs)
        StemSessionHolder.notifySeeked()
        if (!player.playbackState.value.isPlaying) {
            player.play()
            StemSoloService.startOrSync(appContext)
        }
    }

    fun discardVocalTake() {
        val state = _uiState.value
        val activeTake = state.vocalTake ?: return
        val trackId = state.activeTrackId
        val remaining = state.vocalTakes.filter { it.id != activeTake.id }
        val nextActive = remaining.lastOrNull()

        if (activeTake.pcmFile.parentFile?.canonicalPath == recordingCacheDir.canonicalPath) {
            activeTake.pcmFile.delete()
        }
        player.setVocalTake(nextActive)
        _uiState.update {
            it.copy(
                vocalTakes = remaining,
                vocalTake = nextActive,
                vocalTakeLevel = if (nextActive == null) 0f else it.vocalTakeLevel,
                statusMessage = "${activeTake.label} discarded."
            )
        }

        if (trackId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                libraryRepository.deleteVocalTakeSlot(trackId, activeTake.id)
                val updatedLibrary = libraryRepository.listAll()
                _uiState.update { it.copy(savedTracks = updatedLibrary) }
            }
        }
    }

    private fun discardVocalTakeInternal() {
        countInJob?.cancel()
        countInJob = null
        settingsPersistJob?.cancel()
        playbackStartedForRecording = false
        vocalRecorder.cancelAndDiscard()
        player.setVocalTakeMutedForRecording(false)
        player.setVocalTake(null)
        val recCanon = recordingCacheDir.canonicalPath
        _uiState.value.vocalTakes.forEach { take ->
            if (take.pcmFile.parentFile?.canonicalPath == recCanon) {
                take.pcmFile.delete()
            }
        }
        _uiState.update {
            it.copy(
                isRecording = false,
                countInBeatRemaining = null,
                micLevel = 0f,
                recordedDurationMs = 0L,
                vocalTakes = emptyList(),
                vocalTake = null,
                vocalTakeLevel = 0f,
                isVocalTakeMuted = false
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        if (_uiState.value.isRecording) {
            vocalRecorder.cancelAndDiscard()
            player.setVocalTakeMutedForRecording(false)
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

    fun seekToMs(targetMs: Long) {
        val duration = _uiState.value.durationMs
        if (duration <= 0L) return
        val clamped = targetMs.coerceIn(0L, duration)
        player.seekToMs(clamped)
        StemSessionHolder.notifySeeked()
    }

    fun importLyricsFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val raw = appContext.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                    it.readText()
                } ?: throw IllegalStateException("Could not read lyrics file.")
                val parsed = LrcParser.parse(raw, sourceLabel = "LRC File")
                if (parsed.lines.isEmpty()) {
                    _uiState.update { it.copy(errorMessage = "No lyric lines found in that file.") }
                    return@launch
                }
                applyAndPersistLyrics(
                    parsed,
                    statusText = if (parsed.isSynced) {
                        "Loaded ${parsed.lines.size} synced lyric lines"
                    } else {
                        "Loaded ${parsed.lines.size} lines — tap Sync to timestamp!"
                    }
                )
            } catch (e: Throwable) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Failed to import lyrics file.") }
            }
        }
    }

    fun savePastedLyrics(rawText: String) {
        val parsed = LrcParser.parse(rawText, sourceLabel = "Pasted")
        if (parsed.lines.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Paste at least one line of lyrics.") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            applyAndPersistLyrics(
                parsed,
                statusText = if (parsed.isSynced) {
                    "Saved ${parsed.lines.size} synced lyric lines"
                } else {
                    "Saved ${parsed.lines.size} lines — use Tap-to-Sync to time them!"
                }
            )
        }
    }

    private fun applyAndPersistLyrics(lyrics: LyricsTrack, statusText: String) {
        val trackId = _uiState.value.activeTrackId
        if (trackId != null) {
            libraryRepository.saveLyrics(trackId, lyrics)
            val updatedLibrary = libraryRepository.listAll()
            _uiState.update {
                it.copy(
                    lyrics = lyrics,
                    isSyncingLyrics = false,
                    syncCursorIndex = 0,
                    savedTracks = updatedLibrary,
                    statusMessage = statusText
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    lyrics = lyrics,
                    isSyncingLyrics = false,
                    syncCursorIndex = 0,
                    statusMessage = statusText
                )
            }
        }
    }

    fun nudgeLyricsOffset(deltaMs: Int) {
        val current = _uiState.value.lyrics ?: return
        val nextOffset = LrcParser.clampOffsetMs(current.offsetMs + deltaMs)
        val updated = current.copy(offsetMs = nextOffset)
        _uiState.update { it.copy(lyrics = updated) }
        val trackId = _uiState.value.activeTrackId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.updateLyricsOffset(trackId, nextOffset)
        }
    }

    fun resetLyricsOffset() {
        val current = _uiState.value.lyrics ?: return
        if (current.offsetMs == 0) return
        val updated = current.copy(offsetMs = 0)
        _uiState.update { it.copy(lyrics = updated) }
        val trackId = _uiState.value.activeTrackId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepository.updateLyricsOffset(trackId, 0)
        }
    }

    fun seekToLyricLine(line: LyricLine) {
        if (!line.isTimestamped) return
        val offset = _uiState.value.lyrics?.offsetMs ?: 0
        val targetMs = (line.timestampMs - offset).coerceAtLeast(0L)
        seekToMs(targetMs)
    }

    fun startTapToSync() {
        val current = _uiState.value.lyrics ?: return
        if (current.lines.isEmpty()) return
        val resetLines = current.lines.map { it.copy(timestampMs = -1L) }
        val working = current.copy(lines = resetLines, offsetMs = 0, isSynced = false)
        _uiState.update {
            it.copy(
                lyrics = working,
                isSyncingLyrics = true,
                syncCursorIndex = 0
            )
        }
        player.seekToMs(0L)
        StemSessionHolder.notifySeeked()
        if (!player.playbackState.value.isPlaying) {
            player.play()
            StemSoloService.startOrSync(appContext)
        }
    }

    fun stampNextLyricLine() {
        val state = _uiState.value
        val current = state.lyrics ?: return
        if (!state.isSyncingLyrics) return
        val idx = state.syncCursorIndex
        if (idx !in current.lines.indices) return

        val stampedPosMs = state.positionMs.coerceAtLeast(0L)
        val updatedLines = current.lines.toMutableList()
        updatedLines[idx] = updatedLines[idx].copy(timestampMs = stampedPosMs)

        val nextIdx = idx + 1
        if (nextIdx >= updatedLines.size) {
            val finalized = current.copy(
                lines = updatedLines.sortedBy { it.timestampMs },
                isSynced = true,
                sourceLabel = "Synced"
            )
            viewModelScope.launch(Dispatchers.IO) {
                applyAndPersistLyrics(finalized, statusText = "All ${finalized.lines.size} lines synced & saved!")
            }
        } else {
            _uiState.update {
                it.copy(
                    lyrics = current.copy(lines = updatedLines),
                    syncCursorIndex = nextIdx
                )
            }
        }
    }

    fun undoLastLyricStamp() {
        val state = _uiState.value
        val current = state.lyrics ?: return
        if (!state.isSyncingLyrics || state.syncCursorIndex <= 0) return
        val prevIdx = state.syncCursorIndex - 1
        val updatedLines = current.lines.toMutableList()
        val prevTimestamp = updatedLines[prevIdx].timestampMs
        updatedLines[prevIdx] = updatedLines[prevIdx].copy(timestampMs = -1L)
        _uiState.update {
            it.copy(
                lyrics = current.copy(lines = updatedLines),
                syncCursorIndex = prevIdx
            )
        }
        if (prevTimestamp > 1500L) {
            seekToMs(prevTimestamp - 1500L)
        }
    }

    fun finishTapToSync() {
        val state = _uiState.value
        val current = state.lyrics ?: return
        val stampedOnly = current.lines.filter { it.isTimestamped }.sortedBy { it.timestampMs }
        if (stampedOnly.isEmpty()) {
            _uiState.update { it.copy(isSyncingLyrics = false, syncCursorIndex = 0) }
            return
        }
        val finalized = current.copy(
            lines = stampedOnly,
            isSynced = true,
            sourceLabel = "Synced"
        )
        viewModelScope.launch(Dispatchers.IO) {
            applyAndPersistLyrics(finalized, statusText = "Saved ${finalized.lines.size} synced lyric lines!")
        }
    }

    fun cancelTapToSync() {
        val trackId = _uiState.value.activeTrackId
        _uiState.update { it.copy(isSyncingLyrics = false, syncCursorIndex = 0) }
        if (trackId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                val saved = libraryRepository.loadLyrics(trackId)
                if (saved != null) {
                    _uiState.update { it.copy(lyrics = saved) }
                }
            }
        }
    }

    fun clearLyrics() {
        val trackId = _uiState.value.activeTrackId
        _uiState.update {
            it.copy(
                lyrics = null,
                isSyncingLyrics = false,
                syncCursorIndex = 0,
                statusMessage = "Lyrics removed."
            )
        }
        if (trackId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                libraryRepository.deleteLyrics(trackId)
                val updatedLibrary = libraryRepository.listAll()
                _uiState.update { it.copy(savedTracks = updatedLibrary) }
            }
        }
    }

    fun setGuideVocalsLevel(level: Float) {
        setStemVolume(StemType.VOCALS, level.coerceIn(0f, 0.5f))
    }

    fun prepareAndSearchOnlineLyrics() {
        val currentTitle = _uiState.value.stems?.title.orEmpty()
        val cleaned = LrcLibClient.cleanSearchQuery(currentTitle)
        _uiState.update {
            it.copy(
                lyricsSearchQuery = cleaned,
                lyricsSearchError = null
            )
        }
        if (cleaned.isNotBlank()) {
            searchOnlineLyrics(cleaned)
        }
    }

    fun updateLyricsSearchQuery(query: String) {
        _uiState.update { it.copy(lyricsSearchQuery = query) }
    }

    fun searchOnlineLyrics(query: String = _uiState.value.lyricsSearchQuery) {
        val q = query.trim()
        if (q.isEmpty()) {
            _uiState.update { it.copy(lyricsSearchResults = emptyList(), lyricsSearchError = "Enter a song title or artist name.") }
            return
        }
        val durationMs = _uiState.value.durationMs.takeIf { it > 0L }
        lyricsSearchJob?.cancel()
        lyricsSearchJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isSearchingLyrics = true,
                    lyricsSearchQuery = q,
                    lyricsSearchError = null
                )
            }
            try {
                val results = LrcLibClient.search(q, durationMs)
                _uiState.update {
                    it.copy(
                        isSearchingLyrics = false,
                        lyricsSearchResults = results,
                        lyricsSearchError = if (results.isEmpty()) {
                            "No lyrics found for \"$q\". Try shortening to \"Artist Title\"."
                        } else null
                    )
                }
            } catch (_: CancellationException) {
                // Superseded by newer search
            } catch (e: Throwable) {
                val msg = when {
                    e is java.net.UnknownHostException || e is java.net.ConnectException ->
                        "No internet connection. You can still import a .LRC file or paste lyrics offline."
                    e is java.net.SocketTimeoutException ->
                        "Lyrics server timed out. Tap Search to try again."
                    else -> e.message ?: "Failed to search lyrics."
                }
                _uiState.update {
                    it.copy(
                        isSearchingLyrics = false,
                        lyricsSearchError = msg
                    )
                }
            }
        }
    }

    fun selectOnlineLyricsResult(result: LrcSearchResult) {
        val raw = result.bestLyricsText
        if (raw.isBlank()) return
        val parsed = LrcParser.parse(raw, sourceLabel = "LRCLIB")
        if (parsed.lines.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            applyAndPersistLyrics(
                parsed,
                statusText = if (parsed.isSynced) {
                    "Downloaded & cached synced lyrics (${parsed.lines.size} lines)!"
                } else {
                    "Saved plain lyrics (${parsed.lines.size} lines) — tap Sync to time them!"
                }
            )
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = PracticeMath.clampSpeed(speed)
        player.setPlaybackSpeed(clamped)
        StemSessionHolder.updatePlaybackSpeed(clamped)
        _uiState.update { it.copy(playbackSpeed = clamped) }
    }

    fun adjustPitchSemitones(delta: Int) {
        val target = PracticeMath.clampSemitones(_uiState.value.pitchSemitones + delta)
        player.setPitchSemitones(target)
        _uiState.update { it.copy(pitchSemitones = target) }
    }

    fun resetPitch() {
        player.setPitchSemitones(0)
        _uiState.update { it.copy(pitchSemitones = 0) }
    }

    fun setLoopStart() {
        val state = _uiState.value
        if (state.durationMs <= PracticeMath.MIN_LOOP_MS) return
        val newA = state.positionMs.coerceIn(0L, state.durationMs - PracticeMath.MIN_LOOP_MS)
        val existingB = state.loopEndMs
        val validRange = if (existingB != null) {
            PracticeMath.validateLoopRangeMs(newA, existingB, state.durationMs)
        } else {
            null
        }

        if (validRange != null) {
            player.setLoopRegionMs(validRange.first, validRange.second, state.isLoopEnabled)
            _uiState.update { it.copy(loopStartMs = validRange.first, loopEndMs = validRange.second) }
        } else {
            player.clearLoop()
            _uiState.update {
                it.copy(
                    loopStartMs = newA,
                    loopEndMs = null,
                    isLoopEnabled = false
                )
            }
        }
    }

    fun setLoopEnd() {
        val state = _uiState.value
        if (state.durationMs <= PracticeMath.MIN_LOOP_MS) return
        val startA = state.loopStartMs ?: 0L
        val candidateB = state.positionMs.coerceIn(0L, state.durationMs)
        val validRange = PracticeMath.validateLoopRangeMs(startA, candidateB, state.durationMs)
        if (validRange == null) {
            _uiState.update { it.copy(statusMessage = "Set point B at least 1 second after point A.") }
            return
        }
        player.setLoopRegionMs(validRange.first, validRange.second, enabled = true)
        _uiState.update {
            it.copy(
                loopStartMs = validRange.first,
                loopEndMs = validRange.second,
                isLoopEnabled = true
            )
        }
    }

    fun toggleLoopEnabled() {
        val state = _uiState.value
        val a = state.loopStartMs
        val b = state.loopEndMs
        if (a == null || b == null) {
            _uiState.update { it.copy(statusMessage = "Tap A and B while playing to set a loop section.") }
            return
        }
        val nextEnabled = !state.isLoopEnabled
        player.setLoopRegionMs(a, b, nextEnabled)
        if (nextEnabled && (state.positionMs < a || state.positionMs >= b)) {
            player.seekToMs(a)
            StemSessionHolder.notifySeeked()
        }
        _uiState.update { it.copy(isLoopEnabled = nextEnabled) }
    }

    fun clearLoop() {
        player.clearLoop()
        _uiState.update {
            it.copy(
                loopStartMs = null,
                loopEndMs = null,
                isLoopEnabled = false
            )
        }
    }

    fun selectPreset(preset: MixPreset) {
        val volumes = when (preset) {
            MixPreset.INSTRUMENTS_ONLY -> mapOf(
                StemType.INSTRUMENTS to 1f,
                StemType.DRUMS to 1f,
                StemType.BASS to 1f,
                StemType.OTHER to 1f,
                StemType.VOCALS to 0f
            )
            MixPreset.ORIGINAL -> StemType.entries.associateWith { 1f }
            MixPreset.VOCALS_ONLY -> StemType.entries.associateWith { if (it == StemType.VOCALS) 1f else 0f }
            MixPreset.DRUMS_ONLY -> StemType.entries.associateWith { if (it == StemType.DRUMS) 1f else 0f }
            MixPreset.BASS_ONLY -> StemType.entries.associateWith { if (it == StemType.BASS) 1f else 0f }
            MixPreset.OTHER_ONLY -> StemType.entries.associateWith { if (it == StemType.OTHER) 1f else 0f }
        }
        applyMixerState(volumes = volumes, muted = emptySet(), solo = null, explicitPreset = preset)
    }

    fun setStemVolume(stemType: StemType, volume: Float) {
        val state = _uiState.value
        val updatedVolumes = state.stemVolumes.toMutableMap().apply {
            this[stemType] = volume.coerceIn(0f, 1f)
        }
        val updatedMuted = state.mutedStems - stemType
        val updatedSolo = if (state.soloStem != null && state.soloStem != stemType && volume > 0.02f) {
            null
        } else {
            state.soloStem
        }
        applyMixerState(updatedVolumes, updatedMuted, updatedSolo)
    }

    fun toggleStemMute(stemType: StemType) {
        val state = _uiState.value
        val updatedSolo = if (state.soloStem == stemType) null else state.soloStem
        val updatedMuted = if (stemType in state.mutedStems) {
            state.mutedStems - stemType
        } else {
            state.mutedStems + stemType
        }
        applyMixerState(state.stemVolumes, updatedMuted, updatedSolo)
    }

    fun toggleStemSolo(stemType: StemType) {
        val state = _uiState.value
        val newSolo = if (state.soloStem == stemType) null else stemType
        val updatedVolumes = if (newSolo != null && (state.stemVolumes[newSolo] ?: 0f) <= 0.05f) {
            state.stemVolumes.toMutableMap().apply { this[newSolo] = 1f }
        } else {
            state.stemVolumes
        }
        val updatedMuted = if (newSolo != null) state.mutedStems - newSolo else state.mutedStems
        applyMixerState(updatedVolumes, updatedMuted, newSolo)
    }

    fun setEnginePreference(preference: EnginePreference) {
        _uiState.update { it.copy(enginePreference = preference) }
    }

    fun selectModel(modelName: String) {
        _uiState.update {
            it.copy(
                selectedModelName = modelName,
                enginePreference = EnginePreference.TFLITE_MODEL
            )
        }
    }

    fun onModelSelected(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val imported = modelRepository.importModel(uri)
                refreshModelInfo(preferModelName = imported.displayName)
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
            refreshModelInfo(preferModelName = null)
            _uiState.update {
                it.copy(
                    enginePreference = EnginePreference.AUTO,
                    statusMessage = "Removed imported model."
                )
            }
        }
    }

    fun exportCurrentMix(destinationUri: Uri, format: ExportFormat) {
        val state = _uiState.value
        val currentStems = state.stems ?: return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isExporting = true,
                    exportStatusLabel = "Exporting ${format.extension.uppercase()}...",
                    errorMessage = null
                )
            }
            try {
                val stemsWithGains = activeStemsWithGains(state, currentStems)
                val vocalOverdub = activeVocalOverdub(state, currentStems)
                AudioExporter.exportToUri(
                    context = appContext,
                    stemsWithGains = stemsWithGains,
                    frameCount = currentStems.frameCount,
                    sampleRate = currentStems.sampleRate,
                    format = format,
                    destinationUri = destinationUri,
                    vocalOverdub = vocalOverdub,
                    masterEq = state.masterEq
                )
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportStatusLabel = null,
                        statusMessage = "Saved ${format.extension.uppercase()} successfully!"
                    )
                }
            } catch (e: Throwable) {
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportStatusLabel = null,
                        errorMessage = e.message ?: "Failed to export ${format.extension.uppercase()}."
                    )
                }
            }
        }
    }

    fun shareCurrentMix(format: ExportFormat = ExportFormat.M4A) {
        val state = _uiState.value
        val currentStems = state.stems ?: return
        val fileName = suggestedExportFilename(format)
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isExporting = true,
                    exportStatusLabel = "Preparing ${format.extension.uppercase()} to share...",
                    errorMessage = null
                )
            }
            try {
                val stemsWithGains = activeStemsWithGains(state, currentStems)
                val vocalOverdub = activeVocalOverdub(state, currentStems)
                val shareUri = AudioExporter.prepareShareUri(
                    context = appContext,
                    stemsWithGains = stemsWithGains,
                    frameCount = currentStems.frameCount,
                    sampleRate = currentStems.sampleRate,
                    format = format,
                    fileName = fileName,
                    vocalOverdub = vocalOverdub,
                    masterEq = state.masterEq
                )
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportStatusLabel = null,
                        pendingShare = ShareAudioPayload(shareUri, format.mimeType, fileName)
                    )
                }
            } catch (e: Throwable) {
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        exportStatusLabel = null,
                        errorMessage = e.message ?: "Failed to prepare audio for sharing."
                    )
                }
            }
        }
    }

    fun consumePendingShare() {
        _uiState.update { it.copy(pendingShare = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearStatus() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun suggestedExportFilename(format: ExportFormat = ExportFormat.M4A): String {
        val state = _uiState.value
        val title = state.stems?.title ?: "track"
        val clean = title.replace(Regex("[^a-zA-Z0-9._ -]"), "").trim().ifEmpty { "track" }
        val suffix = if (state.hasActiveVocalTake) {
            "cover"
        } else {
            when (state.activePreset) {
                MixPreset.INSTRUMENTS_ONLY -> "instrumental"
                MixPreset.VOCALS_ONLY -> "vocals"
                MixPreset.DRUMS_ONLY -> "drums"
                MixPreset.BASS_ONLY -> "bass"
                MixPreset.OTHER_ONLY -> "other"
                MixPreset.ORIGINAL -> "original"
                null -> state.soloStem?.key ?: "mix"
            }
        }
        return "${clean}_${suffix}.${format.extension}"
    }

    private fun activeVocalOverdub(
        state: StemSoloUiState,
        stems: SeparatedStems
    ): VocalOverdubInput? {
        val take = state.vocalTake ?: return null
        if (state.isVocalTakeMuted || state.vocalTakeGain <= 0.005f || !take.pcmFile.isFile) return null
        return VocalOverdubInput(
            pcmFile = take.pcmFile,
            startFrame = take.startFrame,
            latencyOffsetFrames = RecordingAlignment.offsetMsToFrames(state.vocalTakeOffsetMs, stems.sampleRate),
            gain = state.vocalTakeGain,
            fxSettings = state.vocalFx
        )
    }

    private fun activeStemsWithGains(
        state: StemSoloUiState,
        stems: SeparatedStems
    ): List<Pair<File, Float>> {
        return stems.orderedStems.mapNotNull { type ->
            val file = stems.stemFiles[type] ?: return@mapNotNull null
            file to state.effectiveGain(type)
        }
    }

    private fun applyMixerState(
        volumes: Map<StemType, Float>,
        muted: Set<StemType>,
        solo: StemType?,
        explicitPreset: MixPreset? = null
    ) {
        val currentStems = _uiState.value.stems
        val activeTypes = currentStems?.orderedStems ?: StemType.TWO_STEM_ORDER
        val effectiveGains = StemType.entries.associateWith { type ->
            if (solo != null) {
                if (type == solo) (volumes[type] ?: 1f) else 0f
            } else if (type in muted) {
                0f
            } else {
                volumes[type] ?: 1f
            }
        }

        val preset = explicitPreset ?: detectPreset(activeTypes, effectiveGains)
        player.setStemGains(effectiveGains)
        StemSessionHolder.updateMixLabel(mixLabelFor(activeTypes, effectiveGains, preset, solo))

        _uiState.update {
            it.copy(
                stemVolumes = volumes,
                mutedStems = muted,
                soloStem = solo,
                activePreset = preset
            )
        }
    }

    private fun detectPreset(activeTypes: List<StemType>, gains: Map<StemType, Float>): MixPreset? {
        fun g(t: StemType) = gains[t] ?: 0f
        val nonVocalTypes = activeTypes.filter { it != StemType.VOCALS }
        val allNonVocalsFull = nonVocalTypes.isNotEmpty() && nonVocalTypes.all { g(it) >= 0.95f }
        val allNonVocalsSilent = nonVocalTypes.all { g(it) <= 0.05f }

        if (allNonVocalsFull && g(StemType.VOCALS) <= 0.05f) return MixPreset.INSTRUMENTS_ONLY
        if (allNonVocalsFull && g(StemType.VOCALS) >= 0.95f) return MixPreset.ORIGINAL
        if (allNonVocalsSilent && g(StemType.VOCALS) >= 0.95f) return MixPreset.VOCALS_ONLY

        if (activeTypes.size >= 4) {
            fun only(target: StemType) = g(target) >= 0.95f && activeTypes.filter { it != target }.all { g(it) <= 0.05f }
            if (only(StemType.DRUMS)) return MixPreset.DRUMS_ONLY
            if (only(StemType.BASS)) return MixPreset.BASS_ONLY
            if (only(StemType.OTHER)) return MixPreset.OTHER_ONLY
        }
        return null
    }

    private fun mixLabelFor(
        activeTypes: List<StemType>,
        gains: Map<StemType, Float>,
        preset: MixPreset?,
        solo: StemType?
    ): String {
        if (solo != null) return "${solo.label} Solo"
        return when (preset) {
            MixPreset.INSTRUMENTS_ONLY -> "Instruments Only"
            MixPreset.ORIGINAL -> "Original Mix"
            MixPreset.VOCALS_ONLY -> "Vocals Only"
            MixPreset.DRUMS_ONLY -> "Drums Only"
            MixPreset.BASS_ONLY -> "Bass Only"
            MixPreset.OTHER_ONLY -> "Other Instruments"
            null -> {
                val activeNames = activeTypes.filter { (gains[it] ?: 0f) > 0.05f }.map { it.label }
                if (activeNames.isEmpty()) "Muted" else "Mix: ${activeNames.joinToString(" + ")}"
            }
        }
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

    private fun refreshModelInfo(preferModelName: String? = _uiState.value.selectedModelName) {
        val allModels = modelRepository.listAvailableModels()
        val chosen = modelRepository.findAvailableModel(preferModelName)
        _uiState.update {
            it.copy(
                availableModels = allModels,
                selectedModelName = chosen?.displayName,
                isImportedModel = allModels.any { m -> m is TFLiteModelSource.LocalFile }
            )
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
