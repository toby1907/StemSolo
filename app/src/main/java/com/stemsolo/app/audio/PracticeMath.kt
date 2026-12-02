package com.stemsolo.app.audio

import kotlin.math.min
import kotlin.math.pow

/**
 * Pure-Kotlin musician practice math helpers (key transpose, tempo clamping, and sample-exact
 * A-B loop boundary calculations) kept separate from Android APIs for direct JVM unit testing.
 */
object PracticeMath {

    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 1.5f
    const val MIN_SEMITONES = -6
    const val MAX_SEMITONES = 6
    const val MIN_LOOP_MS = 1000L

    val SPEED_PRESETS: List<Float> = listOf(0.5f, 0.75f, 0.85f, 1.0f, 1.25f, 1.5f)

    fun clampSpeed(speed: Float): Float = speed.coerceIn(MIN_SPEED, MAX_SPEED)

    fun clampSemitones(semitones: Int): Int = semitones.coerceIn(MIN_SEMITONES, MAX_SEMITONES)

    /** Converts semitone offset (e.g. -2, 0, +3) to an AudioTrack pitch multiplier. */
    fun semitonesToPitchFactor(semitones: Int): Float {
        if (semitones == 0) return 1.0f
        return 2.0.pow(semitones / 12.0).toFloat()
    }

    /**
     * Validates and clamps an A-B loop range in milliseconds.
     * Returns `null` if the resulting loop would be shorter than [MIN_LOOP_MS].
     */
    fun validateLoopRangeMs(startMs: Long, endMs: Long, durationMs: Long): Pair<Long, Long>? {
        if (durationMs <= MIN_LOOP_MS) return null
        val s = startMs.coerceIn(0L, durationMs - MIN_LOOP_MS)
        val e = endMs.coerceIn(0L, durationMs)
        return if (e - s >= MIN_LOOP_MS) s to e else null
    }

    /**
     * Computes how many stereo frames to read in the current chunk without overshooting either
     * end-of-track or an active A-B loop end boundary.
     */
    fun framesToReadInChunk(
        currentFrame: Int,
        chunkFrames: Int,
        totalFrames: Int,
        loopEnabled: Boolean,
        loopEndFrame: Int
    ): Int {
        val endLimit = if (loopEnabled && loopEndFrame > currentFrame) {
            min(totalFrames, loopEndFrame)
        } else {
            totalFrames
        }
        return min(chunkFrames, (endLimit - currentFrame).coerceAtLeast(0))
    }
}
