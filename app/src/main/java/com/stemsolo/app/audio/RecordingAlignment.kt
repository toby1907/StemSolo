package com.stemsolo.app.audio

import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Represents a disk-backed stereo 16-bit PCM vocal take recorded over an instrumental track.
 */
data class VocalTakeTrack(
    val pcmFile: File,
    /** Song frame index where recording began (supports punch-in mid-song). */
    val startFrame: Int,
    /** Total stereo frames stored in [pcmFile]. */
    val frameCount: Int,
    val sampleRate: Int,
    val id: String = "take_1",
    val label: String = "Take 1"
) {
    val durationMs: Long
        get() = if (sampleRate > 0) (frameCount.toLong() * 1000L) / sampleRate else 0L

    val startMs: Long
        get() = if (sampleRate > 0) (startFrame.toLong() * 1000L) / sampleRate else 0L
}

/**
 * Optional vocal overdub input passed to [AudioExporter] and [WavFileWriter].
 */
data class VocalOverdubInput(
    val pcmFile: File,
    val startFrame: Int,
    val latencyOffsetFrames: Int,
    val gain: Float,
    val fxSettings: VocalFxSettings = VocalFxSettings.fromPreset(VocalFxPreset.RAW)
)

/**
 * Pure-Kotlin alignment, clamping, and metering math for synced vocal overdub recording.
 */
object RecordingAlignment {

    const val MIN_OFFSET_MS = -250
    const val MAX_OFFSET_MS = 250
    const val DEFAULT_OFFSET_MS = -80
    const val MIN_VOCAL_GAIN = 0f
    const val MAX_VOCAL_GAIN = 1.5f

    fun clampOffsetMs(offsetMs: Int): Int = offsetMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)

    fun clampVocalGain(gain: Float): Float = gain.coerceIn(MIN_VOCAL_GAIN, MAX_VOCAL_GAIN)

    /**
     * Converts a latency offset in milliseconds into signed audio frames.
     *
     * Negative values shift the recorded vocal **earlier** in the mix (compensating for Android
     * output + input round-trip latency so the voice lands right on the beat).
     */
    fun offsetMsToFrames(offsetMs: Int, sampleRate: Int): Int {
        if (sampleRate <= 0) return 0
        val clamped = clampOffsetMs(offsetMs)
        return ((clamped.toLong() * sampleRate) / 1000.0).roundToInt()
    }

    /**
     * Maps a [songFrame] to the corresponding frame index inside the recorded vocal take.
     *
     * Returns `-1` when [songFrame] falls outside the recorded take window.
     *
     * Convention:
     * - `takeStartInSong = recordingStartFrame + latencyOffsetFrames`
     * - `recFrame = songFrame - takeStartInSong`
     * So when `latencyOffsetFrames = -3528` (-80 ms at 44.1 kHz), the take is pulled 80 ms earlier
     * relative to the backing track.
     */
    fun songFrameToTakeFrame(
        songFrame: Int,
        recordingStartFrame: Int,
        latencyOffsetFrames: Int,
        takeTotalFrames: Int
    ): Int {
        if (takeTotalFrames <= 0) return -1
        val takeStartInSong = recordingStartFrame + latencyOffsetFrames
        val recFrame = songFrame - takeStartInSong
        return if (recFrame in 0 until takeTotalFrames) recFrame else -1
    }

    /**
     * Computes the overlapping slice of a playback/export chunk `[chunkStartSongFrame, chunkStartSongFrame + chunkFrameCount)`
     * that intersects the aligned vocal take.
     *
     * Returns `null` if there is no overlap.
     * Otherwise returns `Triple(chunkLocalOffsetFrames, takeFileStartFrame, overlapFrameCount)`.
     */
    fun computeChunkOverlap(
        chunkStartSongFrame: Int,
        chunkFrameCount: Int,
        recordingStartFrame: Int,
        latencyOffsetFrames: Int,
        takeTotalFrames: Int
    ): Triple<Int, Int, Int>? {
        if (chunkFrameCount <= 0 || takeTotalFrames <= 0) return null
        val takeStartInSong = recordingStartFrame + latencyOffsetFrames
        val takeEndInSong = takeStartInSong + takeTotalFrames
        val chunkEndSongFrame = chunkStartSongFrame + chunkFrameCount

        val overlapStartSong = maxOf(chunkStartSongFrame, takeStartInSong)
        val overlapEndSong = minOf(chunkEndSongFrame, takeEndInSong)
        val overlapFrames = overlapEndSong - overlapStartSong
        if (overlapFrames <= 0) return null

        val chunkLocalOffset = overlapStartSong - chunkStartSongFrame
        val takeFileStart = overlapStartSong - takeStartInSong
        return Triple(chunkLocalOffset, takeFileStart, overlapFrames)
    }

    /**
     * Converts mono 16-bit PCM samples into stereo 16-bit little-endian bytes (`L = R = mono`)
     * and returns the perceived meter level in `[0f..1f]`.
     */
    fun monoShortsToStereoBytesAndLevel(
        monoSamples: ShortArray,
        sampleCount: Int,
        stereoBytesOut: ByteArray
    ): Float {
        if (sampleCount <= 0) return 0f
        var sqSum = 0.0
        for (i in 0 until sampleCount) {
            val s = monoSamples[i].toInt()
            val norm = s / 32768.0
            sqSum += norm * norm
            val lo = (s and 0xFF).toByte()
            val hi = ((s shr 8) and 0xFF).toByte()
            val bi = i * 4
            stereoBytesOut[bi] = lo
            stereoBytesOut[bi + 1] = hi
            stereoBytesOut[bi + 2] = lo
            stereoBytesOut[bi + 3] = hi
        }
        val rms = sqrt(sqSum / sampleCount).toFloat()
        return (sqrt(rms) * 1.55f).coerceIn(0f, 1f)
    }

    fun formatOffsetLabel(offsetMs: Int): String {
        val clamped = clampOffsetMs(offsetMs)
        return when {
            clamped > 0 -> "+${clamped} ms"
            clamped < 0 -> "${clamped} ms"
            else -> "0 ms"
        }
    }
}
