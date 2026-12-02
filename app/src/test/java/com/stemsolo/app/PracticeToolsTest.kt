package com.stemsolo.app

import com.stemsolo.app.audio.PracticeMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PracticeToolsTest {

    @Test
    fun semitonesToPitchFactorFollowsEqualTemperament() {
        assertEquals(1.0f, PracticeMath.semitonesToPitchFactor(0), 1e-6f)
        assertEquals(2.0f, PracticeMath.semitonesToPitchFactor(12), 1e-5f)
        assertEquals(0.5f, PracticeMath.semitonesToPitchFactor(-12), 1e-5f)
        // Perfect fifth (+7 semitones ≈ 1.4983)
        assertEquals(1.498307f, PracticeMath.semitonesToPitchFactor(7), 1e-4f)
    }

    @Test
    fun validateLoopRangeRejectsTooShortLoopsAndClampsBounds() {
        assertNull(PracticeMath.validateLoopRangeMs(5000L, 5500L, 60_000L))
        assertNull(PracticeMath.validateLoopRangeMs(10_000L, 8_000L, 60_000L))

        val valid = PracticeMath.validateLoopRangeMs(10_000L, 25_000L, 60_000L)
        assertEquals(10_000L to 25_000L, valid)

        val clamped = PracticeMath.validateLoopRangeMs(-500L, 90_000L, 60_000L)
        assertEquals(0L to 60_000L, clamped)
    }

    @Test
    fun framesToReadInChunkStopsExactlyAtLoopEndBoundary() {
        // Chunk size 1024, currentFrame = 9800, loopEndFrame = 10000 -> must read exactly 200 frames
        val toRead = PracticeMath.framesToReadInChunk(
            currentFrame = 9800,
            chunkFrames = 1024,
            totalFrames = 100_000,
            loopEnabled = true,
            loopEndFrame = 10_000
        )
        assertEquals(200, toRead)

        // With loop disabled, reads full chunk of 1024 frames
        val fullChunk = PracticeMath.framesToReadInChunk(
            currentFrame = 9800,
            chunkFrames = 1024,
            totalFrames = 100_000,
            loopEnabled = false,
            loopEndFrame = 10_000
        )
        assertEquals(1024, fullChunk)
    }
}
