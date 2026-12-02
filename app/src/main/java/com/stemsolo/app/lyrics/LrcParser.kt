package com.stemsolo.app.lyrics

import kotlin.math.abs

data class LyricLine(
    /** Timestamp in milliseconds from start of track, or `-1L` when unsynced. */
    val timestampMs: Long,
    val text: String
) {
    val isTimestamped: Boolean
        get() = timestampMs >= 0L
}

data class LyricsTrack(
    val lines: List<LyricLine>,
    /** User timing nudge in ms (`-5000..+5000`): positive pulls lyrics earlier, negative delays them. */
    val offsetMs: Int = 0,
    val isSynced: Boolean = lines.any { it.isTimestamped },
    val sourceLabel: String = "Local"
)

/**
 * Pure-Kotlin LRC & plain-lyrics parser, serializer, and real-time playback synchronization math.
 *
 * Supports:
 * - Standard `[mm:ss.xx]`, `[mm:ss.xxx]`, `[mm:ss:xx]`, and `[mm:ss]` tags
 * - Multiple timestamps on a single line (e.g. `[00:20.00][01:35.00] Chorus`)
 * - LRC `[offset:+/-ms]` header tags
 * - Stripping inline enhanced word timestamps `<mm:ss.xx>` for crisp display
 * - Fallback parsing of plain unsynced lyrics for Tap-to-Sync studio timestamping
 */
object LrcParser {

    const val MIN_OFFSET_MS = -5000
    const val MAX_OFFSET_MS = 5000
    const val OFFSET_STEP_MS = 250
    const val COUNTDOWN_MIN_GAP_MS = 4000L
    const val COUNTDOWN_WINDOW_MS = 3000L

    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_TAG_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val METADATA_TAG_REGEX = Regex("""^\[[a-zA-Z]+:.*]$""")
    private val INLINE_WORD_TAG_REGEX = Regex("""<\d{1,3}:\d{2}(?:[.:]\d{1,3})?>""")

    fun clampOffsetMs(offsetMs: Int): Int = offsetMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)

    fun parse(rawText: String, sourceLabel: String = "Local"): LyricsTrack {
        val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n')
        val rawLines = normalized.split('\n')

        var headerOffsetMs = 0
        val syncedEntries = mutableListOf<LyricLine>()

        for (rawLine in rawLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val offsetMatch = OFFSET_TAG_REGEX.find(trimmed)
            if (offsetMatch != null) {
                headerOffsetMs = clampOffsetMs(offsetMatch.groupValues[1].toIntOrNull() ?: 0)
                continue
            }

            val matches = TIMESTAMP_REGEX.findAll(trimmed).toList()
            if (matches.isNotEmpty()) {
                val strippedText = TIMESTAMP_REGEX.replace(trimmed, "")
                    .let { INLINE_WORD_TAG_REGEX.replace(it, "") }
                    .trim()
                if (strippedText.isEmpty()) continue

                for (m in matches) {
                    val mins = m.groupValues[1].toLongOrNull() ?: 0L
                    val secs = m.groupValues[2].toLongOrNull() ?: 0L
                    val fracStr = m.groupValues[3]
                    val millis = when (fracStr.length) {
                        0 -> 0L
                        1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                        2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                        else -> (fracStr.take(3).toLongOrNull() ?: 0L)
                    }
                    val tsMs = (mins * 60_000L) + (secs * 1000L) + millis
                    syncedEntries.add(LyricLine(timestampMs = tsMs, text = strippedText))
                }
            }
        }

        if (syncedEntries.isNotEmpty()) {
            val sorted = syncedEntries.sortedBy { it.timestampMs }
            return LyricsTrack(
                lines = sorted,
                offsetMs = headerOffsetMs,
                isSynced = true,
                sourceLabel = sourceLabel
            )
        }

        // Plain unsynced lyrics fallback
        val plainLines = rawLines
            .map { it.trim() }
            .filter { it.isNotEmpty() && !METADATA_TAG_REGEX.matches(it) }
            .map { LyricLine(timestampMs = -1L, text = it) }

        return LyricsTrack(
            lines = plainLines,
            offsetMs = 0,
            isSynced = false,
            sourceLabel = sourceLabel
        )
    }

    fun serializeToLrc(track: LyricsTrack): String {
        val sb = StringBuilder()
        if (track.offsetMs != 0) {
            sb.append("[offset:").append(track.offsetMs).append("]\n")
        }
        for (line in track.lines) {
            if (line.isTimestamped) {
                sb.append(formatTimestampTag(line.timestampMs)).append(' ').append(line.text).append('\n')
            } else {
                sb.append(line.text).append('\n')
            }
        }
        return sb.toString()
    }

    fun formatTimestampTag(timestampMs: Long): String {
        val safe = timestampMs.coerceAtLeast(0L)
        val mins = safe / 60_000L
        val secs = (safe % 60_000L) / 1000L
        val centis = (safe % 1000L) / 10L
        return String.format("[%02d:%02d.%02d]", mins, secs, centis)
    }

    fun formatOffsetLabel(offsetMs: Int): String {
        val clamped = clampOffsetMs(offsetMs)
        if (clamped == 0) return "0.0s"
        val sign = if (clamped > 0) "+" else "−"
        val sec = abs(clamped) / 1000.0
        return String.format("%s%.2fs", sign, sec)
    }

    /**
     * Returns the index of the currently active lyric line for [positionMs] adjusted by [offsetMs],
     * or `-1` if playback is before the first timestamped line or lyrics are unsynced.
     */
    fun activeLineIndex(
        lines: List<LyricLine>,
        positionMs: Long,
        offsetMs: Int = 0
    ): Int {
        if (lines.isEmpty()) return -1
        val effectivePos = positionMs + offsetMs
        var lo = 0
        var hi = lines.lastIndex
        var result = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val ts = lines[mid].timestampMs
            if (ts < 0L) {
                return -1
            }
            if (ts <= effectivePos) {
                result = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return result
    }

    /**
     * Computes a `[0f..1f]` countdown progress indicator before the next lyric line enters when
     * there is a long intro or instrumental break (`>= 4.0s` gap) and playback is within the last
     * `3.0s` before the next line. Returns `null` when no countdown should be shown.
     */
    fun countdownProgress(
        lines: List<LyricLine>,
        activeIndex: Int,
        positionMs: Long,
        offsetMs: Int = 0
    ): Float? {
        if (lines.isEmpty()) return null
        val nextIndex = activeIndex + 1
        if (nextIndex !in lines.indices) return null

        val nextTs = lines[nextIndex].timestampMs
        if (nextTs < 0L) return null

        val prevTs = if (activeIndex in lines.indices) lines[activeIndex].timestampMs.coerceAtLeast(0L) else 0L
        val gapMs = nextTs - prevTs
        if (gapMs < COUNTDOWN_MIN_GAP_MS) return null

        val effectivePos = positionMs + offsetMs
        val remainingMs = nextTs - effectivePos
        if (remainingMs <= 0L || remainingMs > COUNTDOWN_WINDOW_MS) return null

        return ((COUNTDOWN_WINDOW_MS - remainingMs).toFloat() / COUNTDOWN_WINDOW_MS).coerceIn(0f, 1f)
    }
}
