package com.stemsolo.app.service

import com.stemsolo.app.audio.SeparatedStems
import com.stemsolo.app.audio.SeparationProgress
import com.stemsolo.app.audio.StemAudioPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BackgroundSessionState(
    val isProcessing: Boolean = false,
    val processingTitle: String? = null,
    val progress: SeparationProgress? = null,
    val activeStems: SeparatedStems? = null,
    val activeMixLabel: String = "Instruments Only",
    val playbackSpeed: Float = 1.0f,
    val seekRevision: Long = 0L
)

/**
 * Process-scoped holder shared between [com.stemsolo.app.ui.StemSoloViewModel] and
 * [StemSoloService] so audio playback and stem separation survive Activity recreation and
 * screen-off backgrounding cleanly.
 */
object StemSessionHolder {

    val player: StemAudioPlayer = StemAudioPlayer()

    /** Application-lifetime coroutine scope for background separation jobs. */
    val workScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    var cancelSeparationCallback: (() -> Unit)? = null

    @Volatile
    var skipPreviousCallback: (() -> Boolean)? = null

    @Volatile
    var skipNextCallback: (() -> Boolean)? = null

    private val _sessionState = MutableStateFlow(BackgroundSessionState())
    val sessionState: StateFlow<BackgroundSessionState> = _sessionState.asStateFlow()

    fun updateProcessing(isProcessing: Boolean, title: String? = null, progress: SeparationProgress? = null) {
        _sessionState.update { state ->
            state.copy(
                isProcessing = isProcessing,
                processingTitle = if (isProcessing) (title ?: state.processingTitle) else null,
                progress = if (isProcessing) progress else null
            )
        }
    }

    fun updateActiveStems(stems: SeparatedStems?, mixLabel: String = "Instruments Only") {
        _sessionState.update { state ->
            state.copy(
                activeStems = stems,
                activeMixLabel = mixLabel
            )
        }
    }

    fun updateMixLabel(mixLabel: String) {
        _sessionState.update { it.copy(activeMixLabel = mixLabel) }
    }

    fun notifySeeked() {
        _sessionState.update { it.copy(seekRevision = it.seekRevision + 1L) }
    }

    fun updatePlaybackSpeed(speed: Float) {
        _sessionState.update {
            it.copy(playbackSpeed = speed, seekRevision = it.seekRevision + 1L)
        }
    }

    fun requestCancelSeparation() {
        cancelSeparationCallback?.invoke()
    }

    fun requestSkipPrevious(): Boolean = skipPreviousCallback?.invoke() == true

    fun requestSkipNext(): Boolean = skipNextCallback?.invoke() == true
}
