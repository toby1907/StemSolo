package com.stemsolo.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin BPM, Tap-Tempo, and studio woodblock click synthesizer used for both the live
 * Practice Metronome and the 4-Beat Recording Count-In.
 */
object MetronomeMath {

    const val MIN_BPM = 40
    const val MAX_BPM = 220
    const val DEFAULT_BPM = 100
    const val COUNT_IN_BEATS = 4
    private const val TAP_RESET_MS = 2500L

    fun clampBpm(bpm: Int): Int = bpm.coerceIn(MIN_BPM, MAX_BPM)

    fun beatIntervalMs(bpm: Int): Long {
        val safe = clampBpm(bpm)
        return (60_000.0 / safe).roundToInt().toLong()
    }

    fun framesPerBeat(bpm: Int, sampleRate: Int): Int {
        val safeBpm = clampBpm(bpm)
        val safeRate = sampleRate.coerceAtLeast(8000)
        return ((safeRate * 60.0) / safeBpm).roundToInt().coerceAtLeast(1)
    }

    /**
     * Computes an updated tap-tempo BPM from a running history of tap timestamps (ms).
     * Automatically resets history when a pause longer than 2.5 seconds occurs.
     * Returns `Pair(updatedTapHistory, computedBpmOrNull)`.
     */
    fun recordTap(existingTapsMs: List<Long>, nowMs: Long): Pair<List<Long>, Int?> {
        val fresh = if (existingTapsMs.isNotEmpty() && (nowMs - existingTapsMs.last()) > TAP_RESET_MS) {
            listOf(nowMs)
        } else {
            (existingTapsMs + nowMs).takeLast(7)
        }
        if (fresh.size < 2) return fresh to null

        var sumIntervals = 0L
        var count = 0
        for (i in 1 until fresh.size) {
            val diff = fresh[i] - fresh[i - 1]
            if (diff in 150L..2500L) {
                sumIntervals += diff
                count++
            }
        }
        if (count == 0) return fresh to null
        val avgMs = sumIntervals.toDouble() / count
        val bpm = clampBpm((60_000.0 / avgMs).roundToInt())
        return fresh to bpm
    }

    /**
     * Synthesizes a clean, warm studio woodblock click PCM16 buffer (`accent = true` for Beat 1
     * at 1320 Hz; `accent = false` for Beats 2–4 at 880 Hz).
     */
    fun generateClickPcm16(sampleRate: Int, accent: Boolean): ShortArray {
        val safeRate = sampleRate.coerceAtLeast(8000)
        val durationSec = if (accent) 0.028 else 0.022
        val samples = (safeRate * durationSec).toInt().coerceAtLeast(64)
        val freq = if (accent) 1320.0 else 880.0
        val overtone = if (accent) 2640.0 else 1760.0
        val decay = if (accent) 140.0 else 175.0
        val amp = if (accent) 0.72 else 0.50

        val out = ShortArray(samples)
        for (i in 0 until samples) {
            val t = i.toDouble() / safeRate
            // 1 ms soft attack so there is no DC pop, followed by crisp exponential woodblock decay
            val attack = (t / 0.001).coerceAtMost(1.0)
            val env = attack * exp(-t * decay)
            val wave = 0.80 * sin(2.0 * PI * freq * t) + 0.20 * sin(2.0 * PI * overtone * t)
            val v = (wave * env * amp * 32767.0).roundToInt().coerceIn(-32768, 32767)
            out[i] = v.toShort()
        }
        return out
    }

    /**
     * Returns the normalized studio click sample `[-1f..1f]` at [songFrame] for the live
     * Practice Metronome (beat 1 of every 4/4 bar is accented).
     */
    fun clickSampleAtFrame(
        songFrame: Int,
        bpm: Int,
        sampleRate: Int,
        accentClick: ShortArray,
        normalClick: ShortArray
    ): Float {
        if (songFrame < 0) return 0f
        val fpb = framesPerBeat(bpm, sampleRate)
        val posInBeat = songFrame % fpb
        val beatIndex = (songFrame / fpb) % 4
        val table = if (beatIndex == 0) accentClick else normalClick
        return if (posInBeat < table.size) table[posInBeat] / 32768f else 0f
    }
}

/**
 * Plays a crisp 4-beat studio audio + visual count-in (`4 -> 3 -> 2 -> 1`) right before vocal
 * recording begins so punch-in singing lands squarely on Beat 1.
 */
object RecordingCountInPlayer {

    suspend fun playCountIn(
        bpm: Int,
        sampleRate: Int = 44100,
        onBeat: (remainingBeats: Int) -> Unit
    ): Boolean {
        val safeRate = sampleRate.coerceIn(8000, 48000)
        val beatMs = MetronomeMath.beatIntervalMs(bpm)
        val accentMono = MetronomeMath.generateClickPcm16(safeRate, accent = true)
        val normalMono = MetronomeMath.generateClickPcm16(safeRate, accent = false)

        val minBuf = AudioTrack.getMinBufferSize(
            safeRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(safeRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, accentMono.size * 2 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Throwable) {
            null
        }

        try {
            track?.play()
            for (beat in MetronomeMath.COUNT_IN_BEATS downTo 1) {
                if (!coroutineContext.isActive) return false
                onBeat(beat)
                val click = if (beat == MetronomeMath.COUNT_IN_BEATS) accentMono else normalMono
                track?.write(click, 0, click.size)
                delay(beatMs)
            }
            return coroutineContext.isActive
        } finally {
            try {
                track?.pause()
                track?.flush()
                track?.stop()
            } catch (_: Exception) {}
            try { track?.release() } catch (_: Exception) {}
        }
    }
}
