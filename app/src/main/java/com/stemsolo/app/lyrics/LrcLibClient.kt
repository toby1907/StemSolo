package com.stemsolo.app.lyrics

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.roundToInt

data class LrcSearchResult(
    val id: Long,
    val trackName: String,
    val artistName: String,
    val albumName: String,
    val durationSec: Int,
    val syncedLyrics: String?,
    val plainLyrics: String?
) {
    val hasSyncedLyrics: Boolean
        get() = !syncedLyrics.isNullOrBlank()

    val bestLyricsText: String
        get() = syncedLyrics?.takeIf { it.isNotBlank() } ?: plainLyrics.orEmpty()
}

/**
 * Zero-dependency client for the free, open [LRCLIB](https://lrclib.net) synced-lyrics API.
 *
 * All audio separation and playback remain 100% offline; this client is invoked strictly when
 * the user taps "Find Synced Lyrics", and the chosen `.lrc` is cached permanently in the local
 * library directory.
 */
object LrcLibClient {

    private const val SEARCH_ENDPOINT = "https://lrclib.net/api/search?q="
    private const val USER_AGENT = "StemSolo/1.0 (Android; On-Device Stem Mixer)"

    private val EXTENSION_REGEX = Regex("""\.(mp3|m4a|wav|flac|ogg|aac|opus|wma)$""", RegexOption.IGNORE_CASE)
    private val NOISE_BRACKETS_REGEX = Regex(
        """[\(\[]\s*(official\s*(music\s*)?(video|audio|lyric\s*video|visualizer)|lyrics?|audio|hd|hq|4k|320\s*kbps|128\s*kbps|explicit|clean|remastered(\s*\d{4})?|full\s*song|mp3)\s*[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val SITE_PREFIX_REGEX = Regex("""^(ytmp3[a-z0-9.-]*|y2mate[a-z0-9.-]*|spotifydown[a-z0-9.-]*)[_\-\s]+""", RegexOption.IGNORE_CASE)
    private val TRACK_NUM_PREFIX_REGEX = Regex("""^\d{1,2}\s*[.\-_]\s+""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    /**
     * Cleans common filename clutter (extensions, `(Official Video)`, `[320kbps]`, underscores,
     * leading track numbers) so LRCLIB returns accurate matches on the first tap.
     */
    fun cleanSearchQuery(rawTitle: String): String {
        var q = rawTitle.trim()
        q = EXTENSION_REGEX.replace(q, "")
        q = SITE_PREFIX_REGEX.replace(q, "")
        q = q.replace('_', ' ')
        q = TRACK_NUM_PREFIX_REGEX.replace(q, "")
        q = NOISE_BRACKETS_REGEX.replace(q, " ")
        q = MULTI_SPACE_REGEX.replace(q, " ").trim()
        return q.ifEmpty { rawTitle.trim() }
    }

    /**
     * Queries `lrclib.net/api/search` synchronously (call from `Dispatchers.IO`).
     */
    fun search(query: String, targetDurationMs: Long? = null): List<LrcSearchResult> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = URL("$SEARCH_ENDPOINT$encoded")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Lyrics server returned HTTP $code.")
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val targetSec = targetDurationMs?.takeIf { it > 0L }?.let { (it / 1000.0).roundToInt() }
            return parseSearchResultsJson(body, targetSec)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Pure-Kotlin JSON parser and smart ranker:
     * 1. Drops instrumental-only / empty entries.
     * 2. Ranks time-synced (`syncedLyrics`) results ahead of plain-only lyrics.
     * 3. Within each tier, prefers tracks whose duration is closest to [targetDurationSec].
     */
    fun parseSearchResultsJson(json: String, targetDurationSec: Int? = null): List<LrcSearchResult> {
        val trimmed = json.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("[")) return emptyList()

        val root = SimpleJsonReader(trimmed).parseValue() as? List<*> ?: return emptyList()
        val parsed = ArrayList<LrcSearchResult>(root.size)
        for ((index, item) in root.withIndex()) {
            val obj = item as? Map<*, *> ?: continue
            val synced = (obj["syncedLyrics"] as? String)?.takeIf { it.isNotBlank() }
            val plain = (obj["plainLyrics"] as? String)?.takeIf { it.isNotBlank() }
            if (synced == null && plain == null) continue

            val trackName = (obj["trackName"] as? String).orEmpty().trim()
            val artistName = (obj["artistName"] as? String).orEmpty().trim()
            if (trackName.isEmpty() && artistName.isEmpty()) continue

            val albumName = (obj["albumName"] as? String).orEmpty().trim()
            val durationNum = (obj["duration"] as? Number)?.toDouble() ?: 0.0
            val durationSec = if (durationNum.isNaN()) 0 else durationNum.roundToInt()
            val idVal = (obj["id"] as? Number)?.toLong() ?: index.toLong()

            parsed.add(
                LrcSearchResult(
                    id = idVal,
                    trackName = trackName.ifEmpty { "Unknown Track" },
                    artistName = artistName.ifEmpty { "Unknown Artist" },
                    albumName = albumName,
                    durationSec = durationSec.coerceAtLeast(0),
                    syncedLyrics = synced,
                    plainLyrics = plain
                )
            )
        }

        return parsed.sortedWith(
            compareByDescending<LrcSearchResult> { it.hasSyncedLyrics }
                .thenBy { res ->
                    if (targetDurationSec != null && targetDurationSec > 0 && res.durationSec > 0) {
                        abs(res.durationSec - targetDurationSec)
                    } else {
                        Int.MAX_VALUE / 2
                    }
                }
        )
    }

    /**
     * Minimal RFC-8259 JSON reader so JSON parsing runs identically on Android and pure JVM tests
     * with zero external dependencies.
     */
    private class SimpleJsonReader(private val s: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { pos += 4; true }
                'f' -> { pos += 5; false }
                'n' -> { pos += 4; null }
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // '{'
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (pos < s.length) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') break
                val key = parseString()
                skipWs()
                if (pos < s.length && s[pos] == ':') pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else {
                    if (pos < s.length && s[pos] == '}') pos++
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // '['
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (pos < s.length) {
                list.add(parseValue())
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else {
                    if (pos < s.length && s[pos] == ']') pos++
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> if (pos < s.length) {
                        when (val esc = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> if (pos + 4 <= s.length) {
                                val hex = s.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < s.length && s[pos] in "0123456789+-.eE") pos++
            val token = s.substring(start, pos)
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: 0.0
        }

        private fun skipWs() {
            while (pos < s.length && s[pos] <= ' ') pos++
        }
    }
}
