package com.stemsolo.app.lyrics

import com.stemsolo.app.audio.PcmFileIo
import com.stemsolo.app.audio.SeparatedStems
import com.stemsolo.app.audio.TrackLibraryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LrcParserTest {

    @Test
    fun parse_standardAndMultiTimestampLrcWithOffsetAndEnhancedTags() {
        val raw = """
            [ar:Test Artist]
            [ti:Test Song]
            [offset:-500]
            [00:12.50] First line here
            [00:20.00][01:05.250] Repeated chorus <00:20.40>line
            [00:16.00] Out of order second line
        """.trimIndent()

        val track = LrcParser.parse(raw, sourceLabel = "LRC File")
        assertTrue(track.isSynced)
        assertEquals(-500, track.offsetMs)
        assertEquals(4, track.lines.size)

        // Sorted chronologically
        assertEquals(12_500L, track.lines[0].timestampMs)
        assertEquals("First line here", track.lines[0].text)

        assertEquals(16_000L, track.lines[1].timestampMs)
        assertEquals("Out of order second line", track.lines[1].text)

        assertEquals(20_000L, track.lines[2].timestampMs)
        assertEquals("Repeated chorus line", track.lines[2].text)

        assertEquals(65_250L, track.lines[3].timestampMs)
        assertEquals("Repeated chorus line", track.lines[3].text)

        // Round-trip serialize -> parse
        val serialized = LrcParser.serializeToLrc(track)
        val reparsed = LrcParser.parse(serialized)
        assertEquals(track.offsetMs, reparsed.offsetMs)
        assertEquals(track.lines.size, reparsed.lines.size)
        assertEquals("Repeated chorus line", reparsed.lines[2].text)
    }

    @Test
    fun parse_plainUnsyncedLyricsFallsBackCleanly() {
        val raw = """
            Verse one line one
            
            Verse one line two
            Chorus line
        """.trimIndent()

        val track = LrcParser.parse(raw)
        assertFalse(track.isSynced)
        assertEquals(3, track.lines.size)
        assertTrue(track.lines.all { !it.isTimestamped })
        assertEquals(-1, LrcParser.activeLineIndex(track.lines, 5000L, 0))
    }

    @Test
    fun activeLineIndex_andCountdownProgress_trackPositionAndOffset() {
        val lines = listOf(
            LyricLine(10_000L, "Line A"),
            LyricLine(13_000L, "Line B"),
            LyricLine(25_000L, "Line C after long break")
        )

        // Before first line
        assertEquals(-1, LrcParser.activeLineIndex(lines, 5_000L, 0))
        // Countdown 1.5s before intro entrance at 10s (10s gap >= 4s)
        val introCountdown = LrcParser.countdownProgress(lines, -1, 8_500L, 0)
        assertNotNull(introCountdown)
        assertEquals(0.5f, introCountdown!!, 0.02f)

        // Active line with +500ms offset pulls Line A earlier to 9.5s
        assertEquals(0, LrcParser.activeLineIndex(lines, 9_600L, +500))
        // Short 3s gap between Line A (10s) and Line B (13s) -> no countdown
        assertNull(LrcParser.countdownProgress(lines, 0, 11_500L, 0))

        // Long 12s break between Line B (13s) and Line C (25s) -> countdown appears inside [22s, 25s)
        assertNull(LrcParser.countdownProgress(lines, 1, 18_000L, 0))
        val breakCountdown = LrcParser.countdownProgress(lines, 1, 24_000L, 0)
        assertNotNull(breakCountdown)
        assertTrue(breakCountdown!! > 0.6f)
    }

    @Test
    fun trackLibrary_persistsUpdatesAndDeletesLyricsPerTrack() {
        val root = Files.createTempDirectory("stemsolo_lyrics_lib_test").toFile()
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val libDir = File(root, "library")
        try {
            val repo = TrackLibraryRepository(libDir)
            val pcm = File(cacheDir, "s.pcm").also { PcmFileIo.writeFloatArrayToFile(it, floatArrayOf(0.1f, 0.1f)) }
            val saved = repo.save(
                SeparatedStems(
                    title = "Karaoke Song",
                    sampleRate = 44100,
                    frameCount = 1,
                    durationMs = 180_000L,
                    instrumentalFile = pcm,
                    vocalsFile = pcm,
                    waveformPeaks = listOf(0.5f),
                    engineName = "Test",
                    isNeuralModel = true,
                    processingTimeMs = 100L
                )
            )
            assertFalse(repo.listAll().single().hasLyrics)

            val lyrics = LrcParser.parse("[00:05.00] Hello world\n[00:10.50] Sing along", sourceLabel = "LRC File")
            assertTrue(repo.saveLyrics(saved.id, lyrics))
            assertTrue(repo.listAll().single().hasLyrics)

            assertTrue(repo.updateLyricsOffset(saved.id, -750))
            val reloaded = repo.loadLyrics(saved.id)
            assertNotNull(reloaded)
            assertEquals(-750, reloaded!!.offsetMs)
            assertEquals(2, reloaded.lines.size)
            assertEquals("Sing along", reloaded.lines[1].text)

            repo.deleteLyrics(saved.id)
            assertFalse(repo.listAll().single().hasLyrics)
            assertNull(repo.loadLyrics(saved.id))
        } finally {
            root.deleteRecursively()
        }
    }
}
