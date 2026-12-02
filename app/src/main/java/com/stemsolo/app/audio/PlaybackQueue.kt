package com.stemsolo.app.audio

/**
 * Playback repeat & queue cycling modes.
 *
 * - [ALL]: Plays through the saved library and loops seamlessly back to the first song.
 * - [ONE]: Repeats the current song seamlessly from the start.
 * - [OFF]: Auto-advances through the saved library and stops after the last song.
 */
enum class RepeatMode(val label: String, val shortLabel: String) {
    ALL("Loop All Songs", "Loop All"),
    ONE("Repeat This Song", "Repeat 1"),
    OFF("Repeat Off", "Repeat Off");

    fun next(): RepeatMode = when (this) {
        ALL -> ONE
        ONE -> OFF
        OFF -> ALL
    }
}

sealed interface QueueNavigationResult {
    data class PlayTrack(val trackId: String) : QueueNavigationResult
    data object RestartCurrent : QueueNavigationResult
    data object Stop : QueueNavigationResult
}

/**
 * Pure-Kotlin queue navigation logic for Previous / Next track buttons and automatic end-of-song
 * transitions across the Saved Library.
 */
object PlaybackQueue {

    const val PREVIOUS_RESTART_THRESHOLD_MS = 3000L

    /**
     * Resolves what should happen when the active song finishes naturally.
     */
    fun resolveOnTrackComplete(
        trackIds: List<String>,
        currentTrackId: String?,
        repeatMode: RepeatMode
    ): QueueNavigationResult {
        if (repeatMode == RepeatMode.ONE) {
            return QueueNavigationResult.RestartCurrent
        }
        if (trackIds.isEmpty()) return QueueNavigationResult.Stop

        val idx = currentTrackId?.let { trackIds.indexOf(it) } ?: -1
        if (idx < 0) {
            return QueueNavigationResult.PlayTrack(trackIds.first())
        }

        val nextIdx = idx + 1
        return when {
            nextIdx < trackIds.size -> QueueNavigationResult.PlayTrack(trackIds[nextIdx])
            repeatMode == RepeatMode.ALL -> {
                if (trackIds.size == 1) QueueNavigationResult.RestartCurrent
                else QueueNavigationResult.PlayTrack(trackIds.first())
            }
            else -> QueueNavigationResult.Stop
        }
    }

    /**
     * Resolves what should happen when the user explicitly taps Next (`>|`).
     */
    fun resolveManualNext(
        trackIds: List<String>,
        currentTrackId: String?,
        repeatMode: RepeatMode
    ): QueueNavigationResult {
        if (trackIds.isEmpty()) return QueueNavigationResult.RestartCurrent
        if (trackIds.size == 1) return QueueNavigationResult.RestartCurrent

        val idx = currentTrackId?.let { trackIds.indexOf(it) } ?: -1
        if (idx < 0) return QueueNavigationResult.PlayTrack(trackIds.first())

        val nextIdx = idx + 1
        return if (nextIdx < trackIds.size) {
            QueueNavigationResult.PlayTrack(trackIds[nextIdx])
        } else if (repeatMode == RepeatMode.ALL || repeatMode == RepeatMode.ONE) {
            QueueNavigationResult.PlayTrack(trackIds.first())
        } else {
            // Even in Repeat Off, manual Next wraps gracefully so the button always responds
            QueueNavigationResult.PlayTrack(trackIds.first())
        }
    }

    /**
     * Resolves what should happen when the user explicitly taps Previous (`|<`).
     *
     * Standard music-player convention: if > 3 seconds into the song, restarts the current song;
     * otherwise jumps to the previous song (wrapping to the last song from index 0).
     */
    fun resolveManualPrevious(
        trackIds: List<String>,
        currentTrackId: String?,
        positionMs: Long
    ): QueueNavigationResult {
        if (positionMs > PREVIOUS_RESTART_THRESHOLD_MS) {
            return QueueNavigationResult.RestartCurrent
        }
        if (trackIds.size <= 1) return QueueNavigationResult.RestartCurrent

        val idx = currentTrackId?.let { trackIds.indexOf(it) } ?: -1
        if (idx < 0) return QueueNavigationResult.PlayTrack(trackIds.first())

        val prevIdx = if (idx > 0) idx - 1 else trackIds.lastIndex
        return QueueNavigationResult.PlayTrack(trackIds[prevIdx])
    }
}
