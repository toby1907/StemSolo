package com.stemsolo.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.RandomAccessFile
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlin.math.roundToInt

data class PlaybackState(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

/**
 * Sample-accurate dual-stem audio player backed by a single serialized Android AudioTrack.
 *
 * - Uses a dedicated single-thread dispatcher so a previous AudioTrack is always released before
 *   a new one can be created (preventing AudioFlinger status -12 track exhaustion).
 * - Handles live scrubbing (`seekToMs`) in-place via an atomic seek request without tearing down
 *   or recreating the AudioTrack, allowing silky-smooth 60fps waveform dragging.
 */
class StemAudioPlayer {

    private val audioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "StemSolo-AudioTrack").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
        }
    }
    private val audioDispatcher = audioExecutor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + audioDispatcher)

    @Volatile
    private var stems: SeparatedStems? = null

    @Volatile
    private var shouldPlay: Boolean = false

    private var playbackJob: Job? = null
    private val frameCursor = AtomicInteger(0)
    private val pendingSeekFrame = AtomicInteger(NO_SEEK)

    @Volatile
    private var instGain: Float = 1f

    @Volatile
    private var vocalGain: Float = 0f

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    fun load(separatedStems: SeparatedStems) {
        pause()
        stems = separatedStems
        frameCursor.set(0)
        pendingSeekFrame.set(NO_SEEK)
        _playbackState.value = PlaybackState(
            isPlaying = false,
            positionMs = 0L,
            durationMs = separatedStems.durationMs
        )
    }

    fun setGains(instrumental: Float, vocal: Float) {
        instGain = instrumental.coerceIn(0f, 1.5f)
        vocalGain = vocal.coerceIn(0f, 1.5f)
    }

    fun play() {
        val currentStems = stems ?: return
        if (shouldPlay && playbackJob?.isActive == true) return

        if (frameCursor.get() >= currentStems.frameCount - 1) {
            frameCursor.set(0)
        }
        pendingSeekFrame.set(NO_SEEK)
        shouldPlay = true
        _playbackState.value = _playbackState.value.copy(isPlaying = true)

        playbackJob = scope.launch {
            streamAudio(currentStems)
        }
    }

    fun pause() {
        shouldPlay = false
        playbackJob?.cancel()
        playbackJob = null
        val currentStems = stems
        val posMs = if (currentStems != null && currentStems.sampleRate > 0) {
            (frameCursor.get().toLong() * 1000L) / currentStems.sampleRate
        } else {
            0L
        }
        _playbackState.value = _playbackState.value.copy(
            isPlaying = false,
            positionMs = posMs
        )
    }

    fun togglePlayPause() {
        if (shouldPlay && _playbackState.value.isPlaying) pause() else play()
    }

    /**
     * Seeks without destroying or recreating the active AudioTrack, so dragging the waveform
     * scrubber at 60fps never spawns extra AudioTrack instances.
     */
    fun seekToMs(targetMs: Long) {
        val currentStems = stems ?: return
        val clampedMs = targetMs.coerceIn(0L, currentStems.durationMs)
        val targetFrame = ((clampedMs * currentStems.sampleRate) / 1000L)
            .toInt()
            .coerceIn(0, (currentStems.frameCount - 1).coerceAtLeast(0))

        frameCursor.set(targetFrame)
        pendingSeekFrame.set(targetFrame)
        _playbackState.value = _playbackState.value.copy(positionMs = clampedMs)
    }

    fun release() {
        pause()
        stems = null
        scope.cancel()
        audioExecutor.shutdownNow()
    }

    private fun streamAudio(track: SeparatedStems) {
        val sampleRate = track.sampleRate.coerceIn(8000, 192000)
        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val audioTrack = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBufBytes * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Throwable) {
            shouldPlay = false
            _playbackState.value = _playbackState.value.copy(isPlaying = false)
            return
        }

        val chunkFrames = 1024
        val instBytes = ByteArray(chunkFrames * PcmFileIo.BYTES_PER_FRAME)
        val voxBytes = ByteArray(chunkFrames * PcmFileIo.BYTES_PER_FRAME)
        val outShorts = ShortArray(chunkFrames * 2)
        val totalFrames = track.frameCount

        var instRaf: RandomAccessFile? = null
        var voxRaf: RandomAccessFile? = null

        try {
            instRaf = RandomAccessFile(track.instrumentalFile, "r")
            voxRaf = RandomAccessFile(track.vocalsFile, "r")
            val initialByteOffset = frameCursor.get().toLong() * PcmFileIo.BYTES_PER_FRAME
            instRaf.seek(initialByteOffset)
            voxRaf.seek(initialByteOffset)

            audioTrack.play()
            var lastUiUpdateMs = 0L

            while (shouldPlay && scope.isActive) {
                // Apply any in-place seek request immediately on the same AudioTrack
                val seekFrame = pendingSeekFrame.getAndSet(NO_SEEK)
                if (seekFrame >= 0) {
                    val byteOffset = seekFrame.toLong() * PcmFileIo.BYTES_PER_FRAME
                    instRaf.seek(byteOffset)
                    voxRaf.seek(byteOffset)
                    frameCursor.set(seekFrame)
                }

                val startFrame = frameCursor.get()
                if (startFrame >= totalFrames) {
                    shouldPlay = false
                    frameCursor.set(0)
                    _playbackState.value = _playbackState.value.copy(
                        isPlaying = false,
                        positionMs = 0L
                    )
                    break
                }

                val framesToRead = min(chunkFrames, totalFrames - startFrame)
                val bytesToRead = framesToRead * PcmFileIo.BYTES_PER_FRAME
                val readInst = readFullyOrEof(instRaf, instBytes, bytesToRead)
                val readVox = readFullyOrEof(voxRaf, voxBytes, bytesToRead)
                val validFrames = min(readInst, readVox) / PcmFileIo.BYTES_PER_FRAME
                if (validFrames <= 0) break

                val gInst = instGain
                val gVox = vocalGain

                for (f in 0 until validFrames) {
                    val bi = f * 4
                    val instL = ((instBytes[bi + 1].toInt() shl 8) or (instBytes[bi].toInt() and 0xFF)).toFloat()
                    val instR = ((instBytes[bi + 3].toInt() shl 8) or (instBytes[bi + 2].toInt() and 0xFF)).toFloat()
                    val voxL = ((voxBytes[bi + 1].toInt() shl 8) or (voxBytes[bi].toInt() and 0xFF)).toFloat()
                    val voxR = ((voxBytes[bi + 3].toInt() shl 8) or (voxBytes[bi + 2].toInt() and 0xFF)).toFloat()

                    val outIdx = f * 2
                    outShorts[outIdx] = (instL * gInst + voxL * gVox).roundToInt().coerceIn(-32768, 32767).toShort()
                    outShorts[outIdx + 1] = (instR * gInst + voxR * gVox).roundToInt().coerceIn(-32768, 32767).toShort()
                }

                val written = audioTrack.write(outShorts, 0, validFrames * 2)
                if (written < 0) break

                // Only advance cursor if a newer seek didn't just jump us elsewhere
                if (pendingSeekFrame.get() == NO_SEEK) {
                    val nextFrame = startFrame + validFrames
                    frameCursor.set(nextFrame)

                    val now = System.currentTimeMillis()
                    if (now - lastUiUpdateMs >= 80L) {
                        lastUiUpdateMs = now
                        val posMs = (nextFrame.toLong() * 1000L) / sampleRate
                        _playbackState.value = _playbackState.value.copy(
                            isPlaying = true,
                            positionMs = posMs.coerceAtMost(track.durationMs)
                        )
                    }
                }
            }
        } finally {
            try { instRaf?.close() } catch (_: Exception) {}
            try { voxRaf?.close() } catch (_: Exception) {}
            try {
                audioTrack.pause()
                audioTrack.flush()
                audioTrack.stop()
            } catch (_: Exception) {}
            try { audioTrack.release() } catch (_: Exception) {}
        }
    }

    private fun readFullyOrEof(raf: RandomAccessFile, buf: ByteArray, length: Int): Int {
        var total = 0
        while (total < length) {
            val r = raf.read(buf, total, length - total)
            if (r <= 0) break
            total += r
        }
        return total
    }

    companion object {
        private const val NO_SEEK = -1
    }
}
