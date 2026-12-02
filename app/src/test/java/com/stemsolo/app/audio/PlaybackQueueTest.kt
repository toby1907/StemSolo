package com.stemsolo.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlaybackQueueTest {

    private val queue = listOf("track_1", "track_2", "track_3")

    @Test
    fun repeatMode_cyclesAllToOneToOffToAll() {
        assertEquals(RepeatMode.ONE, RepeatMode.ALL.next())
        assertEquals(RepeatMode.OFF, RepeatMode.ONE.next())
        assertEquals(RepeatMode.ALL, RepeatMode.OFF.next())
    }

    @Test
    fun resolveOnTrackComplete_respectsRepeatOneAllAndOff() {
        // Repeat ONE always restarts current song
        assertEquals(
            QueueNavigationResult.RestartCurrent,
            PlaybackQueue.resolveOnTrackComplete(queue, "track_2", RepeatMode.ONE)
        )

        // Repeat ALL advances to next and wraps from last back to first
        assertEquals(
            QueueNavigationResult.PlayTrack("track_2"),
            PlaybackQueue.resolveOnTrackComplete(queue, "track_1", RepeatMode.ALL)
        )
        assertEquals(
            QueueNavigationResult.PlayTrack("track_1"),
            PlaybackQueue.resolveOnTrackComplete(queue, "track_3", RepeatMode.ALL)
        )

        // Repeat ALL with a single track restarts it seamlessly
        assertEquals(
            QueueNavigationResult.RestartCurrent,
            PlaybackQueue.resolveOnTrackComplete(listOf("solo"), "solo", RepeatMode.ALL)
        )

        // Repeat OFF advances until last track, then stops
        assertEquals(
            QueueNavigationResult.PlayTrack("track_3"),
            PlaybackQueue.resolveOnTrackComplete(queue, "track_2", RepeatMode.OFF)
        )
        assertEquals(
            QueueNavigationResult.Stop,
            PlaybackQueue.resolveOnTrackComplete(queue, "track_3", RepeatMode.OFF)
        )
    }

    @Test
    fun resolveManualNextAndPrevious_followStandardPlayerBehavior() {
        // Manual Next wraps cleanly from last -> first
        assertEquals(
            QueueNavigationResult.PlayTrack("track_2"),
            PlaybackQueue.resolveManualNext(queue, "track_1", RepeatMode.ALL)
        )
        assertEquals(
            QueueNavigationResult.PlayTrack("track_1"),
            PlaybackQueue.resolveManualNext(queue, "track_3", RepeatMode.OFF)
        )

        // Manual Previous restarts current song when > 3s into playback
        assertEquals(
            QueueNavigationResult.RestartCurrent,
            PlaybackQueue.resolveManualPrevious(queue, "track_2", positionMs = 5_000L)
        )
        // Manual Previous jumps to previous track (wrapping to last from index 0) when <= 3s
        assertEquals(
            QueueNavigationResult.PlayTrack("track_1"),
            PlaybackQueue.resolveManualPrevious(queue, "track_2", positionMs = 1_200L)
        )
        assertEquals(
            QueueNavigationResult.PlayTrack("track_3"),
            PlaybackQueue.resolveManualPrevious(queue, "track_1", positionMs = 0L)
        )
    }

    @Test
    fun buildAndReconcileShuffledOrder_pinsCurrentTrackAndPreservesHistory() {
        val ids = listOf("a", "b", "c", "d", "e")
        val shuffled = PlaybackQueue.buildShuffledOrder(ids, currentTrackId = "c", random = Random(42))
        assertEquals(ids.size, shuffled.size)
        assertEquals("c", shuffled.first())
        assertEquals(ids.toSet(), shuffled.toSet())

        // Reconciling when "b" is deleted and "f" is added keeps remaining order intact and appends "f"
        val updatedIds = listOf("a", "c", "d", "e", "f")
        val reconciled = PlaybackQueue.reconcileShuffledOrder(shuffled, updatedIds, currentTrackId = "c", random = Random(7))
        assertEquals(5, reconciled.size)
        assertEquals("c", reconciled.first())
        assertTrue("b" !in reconciled)
        assertTrue("f" in reconciled)
        assertEquals("f", reconciled.last())
    }
}
