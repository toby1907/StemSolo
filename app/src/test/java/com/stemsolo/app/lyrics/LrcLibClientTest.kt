package com.stemsolo.app.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcLibClientTest {

    @Test
    fun cleanSearchQuery_stripsExtensionsNoiseBracketsAndPrefixes() {
        assertEquals(
            "Timbaland - Carry Out",
            LrcLibClient.cleanSearchQuery("Timbaland - Carry Out (Official Video) [320kbps].mp3")
        )
        assertEquals(
            "Adele - Hello",
            LrcLibClient.cleanSearchQuery("ytmp3.cc_Adele_-_Hello_(Official_Audio).m4a")
        )
        assertEquals(
            "Bohemian Rhapsody",
            LrcLibClient.cleanSearchQuery("01. Bohemian Rhapsody (Remastered 2011) [Lyrics].flac")
        )
    }

    @Test
    fun parseSearchResultsJson_ranksSyncedFirstAndClosestDurationFirst() {
        val sampleJson = """
            [
              {
                "id": 1,
                "trackName": "Carry Out",
                "artistName": "Timbaland",
                "albumName": "Shock Value II",
                "duration": 232.0,
                "syncedLyrics": null,
                "plainLyrics": "Plain lyrics only\nLine two"
              },
              {
                "id": 2,
                "trackName": "Carry Out (Extended)",
                "artistName": "Timbaland",
                "albumName": "Single",
                "duration": 310.0,
                "syncedLyrics": "[00:10.00] Extended synced\n[00:15.00] Line two",
                "plainLyrics": "Extended synced"
              },
              {
                "id": 3,
                "trackName": "Carry Out",
                "artistName": "Timbaland",
                "albumName": "Shock Value II",
                "duration": 233.4,
                "syncedLyrics": "[00:12.50] Album synced\n[00:16.00] \"Quoted\" line",
                "plainLyrics": "Album synced"
              },
              {
                "id": 4,
                "trackName": "Carry Out (Instrumental)",
                "artistName": "Timbaland",
                "albumName": "",
                "duration": 232.0,
                "syncedLyrics": null,
                "plainLyrics": ""
              }
            ]
        """.trimIndent()

        val results = LrcLibClient.parseSearchResultsJson(sampleJson, targetDurationSec = 233)
        // Entry #4 (empty lyrics) dropped
        assertEquals(3, results.size)

        // Entry #3 (synced + 233s exact duration match) ranked #1
        assertEquals(3L, results[0].id)
        assertTrue(results[0].hasSyncedLyrics)
        assertTrue(results[0].syncedLyrics!!.contains("\"Quoted\" line"))

        // Entry #2 (synced + 310s) ranked #2
        assertEquals(2L, results[1].id)
        assertTrue(results[1].hasSyncedLyrics)

        // Entry #1 (plain-only) ranked #3 even though duration matched
        assertEquals(1L, results[2].id)
        assertFalse(results[2].hasSyncedLyrics)
    }
}
