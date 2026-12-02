package com.stemsolo.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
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
import kotlin.math.sqrt

data class PlaybackState(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val stemLevels: Map<StemType, Float> = emptyMap(),
    val masterLevel: Float = 0f,
    val vocalTakeLevel: Float = 0f
)

/**
 * Sample-accurate multi-stem (2-stem or 4-stem) audio player backed by a single serialized
 * Android AudioTrack.
 *
 * Streams all active stem PCM files in lockstep (~23 ms frames) so live faders, Mute/Solo toggles,
 * and 60fps waveform scrubbing respond immediately with zero drift and zero AudioTrack recreation.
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
    private var stemGains: Map<StemType, Float> = mapOf(
        StemType.INSTRUMENTS to 1f,
        StemType.DRUMS to 1f,
        StemType.BASS to 1f,
        StemType.OTHER to 1f,
        StemType.VOCALS to 0f
    )

    @Volatile
    private var playbackSpeed: Float = 1.0f

    @Volatile
    private var pitchSemitones: Int = 0

    @Volatile
    private var playbackParamsDirty: Boolean = false

    @Volatile
    private var loopEnabled: Boolean = false

    @Volatile
    private var loopStartFrame: Int = NO_LOOP

    @Volatile
    private var loopEndFrame: Int = NO_LOOP

    @Volatile
    private var vocalTake: VocalTakeTrack? = null

    @Volatile
    private var vocalTakeGain: Float = 1.0f

    @Volatile
    private var vocalTakeOffsetMs: Int = RecordingAlignment.DEFAULT_OFFSET_MS

    @Volatile
    private var vocalTakeMutedForRecording: Boolean = false

    @Volatile
    private var vocalFxSettings: VocalFxSettings = VocalFxSettings()

    @Volatile
    private var vocalFxDirty: Boolean = false

    @Volatile
    private var repeatSingleTrack: Boolean = false

    @Volatile
    private var masterEqSettings: MasterEqSettings = MasterEqSettings()

    @Volatile
    private var masterEqDirty: Boolean = false

    @Volatile
    private var metronomeEnabled: Boolean = false

    @Volatile
    private var metronomeBpm: Int = MetronomeMath.DEFAULT_BPM

    @Volatile
    private var metronomeVolume: Float = 0.65f

    @Volatile
    var onTrackCompleted: (() -> Unit)? = null

    @Volatile
    var onMissingCacheFiles: (() -> Unit)? = null

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    fun load(separatedStems: SeparatedStems) {
        pause()
        stems = separatedStems
        vocalTake = null
        vocalTakeMutedForRecording = false
        frameCursor.set(0)
        pendingSeekFrame.set(NO_SEEK)
        clearLoop()
        _playbackState.value = PlaybackState(
            isPlaying = false,
            positionMs = 0L,
            durationMs = separatedStems.durationMs
        )
    }

    fun currentFrame(): Int = frameCursor.get()

    fun hasPlayableFiles(): Boolean {
        val current = stems ?: return false
        return current.stemFiles.values.isNotEmpty() &&
            current.stemFiles.values.all { it.isFile && it.length() > 0L }
    }

    fun setVocalTake(take: VocalTakeTrack?) {
        vocalTake = take
    }

    fun setVocalTakeGain(gain: Float) {
        vocalTakeGain = RecordingAlignment.clampVocalGain(gain)
    }

    fun setVocalTakeOffsetMs(offsetMs: Int) {
        vocalTakeOffsetMs = RecordingAlignment.clampOffsetMs(offsetMs)
    }

    fun setVocalTakeMutedForRecording(muted: Boolean) {
        vocalTakeMutedForRecording = muted
    }

    fun setVocalFxSettings(settings: VocalFxSettings) {
        vocalFxSettings = settings
        vocalFxDirty = true
    }

    fun setRepeatSingleTrack(enabled: Boolean) {
        repeatSingleTrack = enabled
    }

    fun setMasterEqSettings(settings: MasterEqSettings) {
        masterEqSettings = settings
        masterEqDirty = true
    }

    fun setMetronome(enabled: Boolean, bpm: Int, volume: Float) {
        metronomeEnabled = enabled
        metronomeBpm = MetronomeMath.clampBpm(bpm)
        metronomeVolume = volume.coerceIn(0f, 1f)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = PracticeMath.clampSpeed(speed)
        if (playbackSpeed != clamped) {
            playbackSpeed = clamped
            playbackParamsDirty = true
        }
    }

    fun setPitchSemitones(semitones: Int) {
        val clamped = PracticeMath.clampSemitones(semitones)
        if (pitchSemitones != clamped) {
            pitchSemitones = clamped
            playbackParamsDirty = true
        }
    }

    fun setLoopRegionMs(startMs: Long?, endMs: Long?, enabled: Boolean) {
        val current = stems
        if (current == null || startMs == null || endMs == null || !enabled) {
            loopEnabled = false
            loopStartFrame = NO_LOOP
            loopEndFrame = NO_LOOP
            return
        }
        val valid = PracticeMath.validateLoopRangeMs(startMs, endMs, current.durationMs)
        if (valid == null) {
            loopEnabled = false
            loopStartFrame = NO_LOOP
            loopEndFrame = NO_LOOP
            return
        }
        val sFrame = ((valid.first * current.sampleRate) / 1000L).toInt().coerceIn(0, current.frameCount - 1)
        val eFrame = ((valid.second * current.sampleRate) / 1000L).toInt().coerceIn(sFrame + 1, current.frameCount)
        loopStartFrame = sFrame
        loopEndFrame = eFrame
        loopEnabled = true
    }

    fun clearLoop() {
        loopEnabled = false
        loopStartFrame = NO_LOOP
        loopEndFrame = NO_LOOP
    }

    fun setGains(instrumental: Float, vocal: Float) {
        val inst = instrumental.coerceIn(0f, 1.5f)
        val vox = vocal.coerceIn(0f, 1.5f)
        stemGains = mapOf(
            StemType.INSTRUMENTS to inst,
            StemType.DRUMS to inst,
            StemType.BASS to inst,
            StemType.OTHER to inst,
            StemType.VOCALS to vox
        )
    }

    fun setStemGains(gains: Map<StemType, Float>) {
        stemGains = gains.mapValues { (_, v) -> v.coerceIn(0f, 1.5f) }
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
            positionMs = posMs,
            stemLevels = emptyMap(),
            masterLevel = 0f,
            vocalTakeLevel = 0f
        )
    }

    fun togglePlayPause() {
        if (shouldPlay && _playbackState.value.isPlaying) pause() else play()
    }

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
        val orderedTypes = track.orderedStems
        if (orderedTypes.isEmpty()) {
            shouldPlay = false
            _playbackState.value = _playbackState.value.copy(isPlaying = false)
            return
        }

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
        val stemCount = orderedTypes.size
        val stemBuffers = Array(stemCount) { ByteArray(chunkFrames * PcmFileIo.BYTES_PER_FRAME) }
        val takeBuffer = ByteArray(chunkFrames * PcmFileIo.BYTES_PER_FRAME)
        val localGains = FloatArray(stemCount)
        val stemSqSums = DoubleArray(stemCount)
        val outShorts = ShortArray(chunkFrames * 2)
        val totalFrames = track.frameCount

        val rafs = arrayOfNulls<RandomAccessFile>(stemCount)
        var openedTake: VocalTakeTrack? = null
        var takeRaf: RandomAccessFile? = null
        val vocalFx = VocalFxProcessor(sampleRate).apply { configure(vocalFxSettings) }
        val masterEq = MasterEqProcessor(sampleRate).apply { configure(masterEqSettings) }
        val accentClick = MetronomeMath.generateClickPcm16(sampleRate, accent = true)
        val normalClick = MetronomeMath.generateClickPcm16(sampleRate, accent = false)
        val reverbTailFrames = (sampleRate * VocalFxProcessor.REVERB_TAIL_SECONDS).toInt()

        try {
            val initialByteOffset = frameCursor.get().toLong() * PcmFileIo.BYTES_PER_FRAME
            for (s in 0 until stemCount) {
                val file = track.stemFiles[orderedTypes[s]] ?: continue
                if (!file.isFile || file.length() <= 0L) {
                    shouldPlay = false
                    _playbackState.value = _playbackState.value.copy(
                        isPlaying = false,
                        stemLevels = emptyMap(),
                        masterLevel = 0f,
                        vocalTakeLevel = 0f
                    )
                    onMissingCacheFiles?.invoke()
                    return
                }
                val raf = RandomAccessFile(file, "r")
                raf.seek(initialByteOffset.coerceAtMost(raf.length()))
                rafs[s] = raf
            }

            applyPlaybackParamsSafe(audioTrack)
            audioTrack.play()
            var lastUiUpdateMs = 0L

            while (shouldPlay && scope.isActive) {
                if (playbackParamsDirty) {
                    playbackParamsDirty = false
                    applyPlaybackParamsSafe(audioTrack)
                }

                if (vocalFxDirty) {
                    vocalFxDirty = false
                    vocalFx.configure(vocalFxSettings)
                }

                if (masterEqDirty) {
                    masterEqDirty = false
                    masterEq.configure(masterEqSettings)
                }

                val seekFrame = pendingSeekFrame.getAndSet(NO_SEEK)
                if (seekFrame >= 0) {
                    val byteOffset = seekFrame.toLong() * PcmFileIo.BYTES_PER_FRAME
                    for (s in 0 until stemCount) {
                        rafs[s]?.let { raf -> raf.seek(byteOffset.coerceAtMost(raf.length())) }
                    }
                    vocalFx.reset()
                    masterEq.reset()
                    frameCursor.set(seekFrame)
                }

                var startFrame = frameCursor.get()

                // Sample-exact A-B loop wrap
                val lEnabled = loopEnabled
                val lStart = loopStartFrame
                val lEnd = loopEndFrame
                if (lEnabled && lStart >= 0 && lEnd > lStart && startFrame >= lEnd) {
                    val byteOffset = lStart.toLong() * PcmFileIo.BYTES_PER_FRAME
                    for (s in 0 until stemCount) {
                        rafs[s]?.let { raf -> raf.seek(byteOffset.coerceAtMost(raf.length())) }
                    }
                    vocalFx.reset()
                    frameCursor.set(lStart)
                    startFrame = lStart
                }

                if (startFrame >= totalFrames) {
                    if (lEnabled && lStart >= 0 && lEnd > lStart) {
                        val byteOffset = lStart.toLong() * PcmFileIo.BYTES_PER_FRAME
                        for (s in 0 until stemCount) {
                            rafs[s]?.let { raf -> raf.seek(byteOffset.coerceAtMost(raf.length())) }
                        }
                        vocalFx.reset()
                        frameCursor.set(lStart)
                        continue
                    }
                    if (repeatSingleTrack) {
                        for (s in 0 until stemCount) {
                            rafs[s]?.seek(0L)
                        }
                        vocalFx.reset()
                        frameCursor.set(0)
                        _playbackState.value = _playbackState.value.copy(positionMs = 0L)
                        continue
                    }
                    shouldPlay = false
                    frameCursor.set(0)
                    _playbackState.value = _playbackState.value.copy(
                        isPlaying = false,
                        positionMs = 0L,
                        stemLevels = emptyMap(),
                        masterLevel = 0f,
                        vocalTakeLevel = 0f
                    )
                    onTrackCompleted?.invoke()
                    break
                }

                val framesToRead = PracticeMath.framesToReadInChunk(
                    currentFrame = startFrame,
                    chunkFrames = chunkFrames,
                    totalFrames = totalFrames,
                    loopEnabled = lEnabled && lStart >= 0 && lEnd > lStart,
                    loopEndFrame = lEnd
                )
                if (framesToRead <= 0) continue
                val bytesToRead = framesToRead * PcmFileIo.BYTES_PER_FRAME

                var minBytesRead = bytesToRead
                for (s in 0 until stemCount) {
                    val raf = rafs[s]
                    if (raf != null) {
                        val r = readFullyOrEof(raf, stemBuffers[s], bytesToRead)
                        if (r < minBytesRead) minBytesRead = r
                    }
                }
                val validFrames = minBytesRead / PcmFileIo.BYTES_PER_FRAME
                if (validFrames <= 0) break

                // Sync optional vocal overdub RandomAccessFile if take changed
                val desiredTake = vocalTake
                if (desiredTake !== openedTake) {
                    try { takeRaf?.close() } catch (_: Exception) {}
                    takeRaf = null
                    openedTake = desiredTake
                    vocalFx.reset()
                    if (desiredTake != null && desiredTake.pcmFile.isFile) {
                        takeRaf = try {
                            RandomAccessFile(desiredTake.pcmFile, "r")
                        } catch (_: Exception) {
                            null
                        }
                    }
                }

                val currentTakeGain = if (vocalTakeMutedForRecording) 0f else vocalTakeGain
                val fxSnap = vocalFxSettings
                var takeOverlapStart = -1
                var takeOverlapEnd = -1
                var fxWindowActive = false
                val activeTake = openedTake
                val activeTakeRaf = takeRaf
                if (activeTake != null && activeTakeRaf != null && currentTakeGain > 0.0001f) {
                    val offsetFrames = RecordingAlignment.offsetMsToFrames(vocalTakeOffsetMs, sampleRate)
                    val takeStartInSong = activeTake.startFrame + offsetFrames
                    val tailEndInSong = takeStartInSong + activeTake.frameCount + if (fxSnap.isBypassed) 0 else reverbTailFrames
                    fxWindowActive = (startFrame + validFrames) > takeStartInSong && startFrame < tailEndInSong

                    val overlap = RecordingAlignment.computeChunkOverlap(
                        chunkStartSongFrame = startFrame,
                        chunkFrameCount = validFrames,
                        recordingStartFrame = activeTake.startFrame,
                        latencyOffsetFrames = offsetFrames,
                        takeTotalFrames = activeTake.frameCount
                    )
                    if (overlap != null) {
                        val (localOffset, fileStartFrame, overlapFrames) = overlap
                        val seekPos = fileStartFrame.toLong() * PcmFileIo.BYTES_PER_FRAME
                        val bytesNeeded = overlapFrames * PcmFileIo.BYTES_PER_FRAME
                        if (seekPos < activeTakeRaf.length()) {
                            activeTakeRaf.seek(seekPos)
                            val readTake = readFullyOrEof(activeTakeRaf, takeBuffer, bytesNeeded)
                            val gotTakeFrames = readTake / PcmFileIo.BYTES_PER_FRAME
                            if (gotTakeFrames > 0) {
                                takeOverlapStart = localOffset
                                takeOverlapEnd = localOffset + gotTakeFrames
                            }
                        }
                    }
                }

                val gainSnapshot = stemGains
                for (s in 0 until stemCount) {
                    localGains[s] = gainSnapshot[orderedTypes[s]] ?: 0f
                    stemSqSums[s] = 0.0
                }
                var masterSqSum = 0.0
                var vocalTakeSqSum = 0.0
                var meterSamples = 0
                val useGlueSoftClip = fxWindowActive && !fxSnap.isBypassed && fxSnap.mixGlueEnabled
                val applyEq = !masterEqSettings.isFlat
                val playMetronome = metronomeEnabled && metronomeVolume > 0.01f
                val metBpm = metronomeBpm
                val metGain = metronomeVolume * 32767f

                for (f in 0 until validFrames) {
                    val bi = f * 4
                    val sampleMeter = (f and 3) == 0
                    var sumL = 0f
                    var sumR = 0f
                    for (s in 0 until stemCount) {
                        val g = localGains[s]
                        if (g <= 0.0001f) continue
                        val b = stemBuffers[s]
                        val l = ((b[bi + 1].toInt() shl 8) or (b[bi].toInt() and 0xFF)).toFloat()
                        val r = ((b[bi + 3].toInt() shl 8) or (b[bi + 2].toInt() and 0xFF)).toFloat()
                        val gl = l * g
                        val gr = r * g
                        sumL += gl
                        sumR += gr
                        if (sampleMeter) {
                            val mono = (gl + gr) * (0.5f / 32768f)
                            stemSqSums[s] += (mono * mono).toDouble()
                        }
                    }
                    if (fxWindowActive) {
                        val rawInL: Float
                        val rawInR: Float
                        if (f in takeOverlapStart until takeOverlapEnd) {
                            val tbi = (f - takeOverlapStart) * 4
                            rawInL = ((takeBuffer[tbi + 1].toInt() shl 8) or (takeBuffer[tbi].toInt() and 0xFF)) / 32768f
                            rawInR = ((takeBuffer[tbi + 3].toInt() shl 8) or (takeBuffer[tbi + 2].toInt() and 0xFF)) / 32768f
                        } else {
                            rawInL = 0f
                            rawInR = 0f
                        }
                        vocalFx.processSample(rawInL, rawInR)
                        val duck = vocalFx.backingDuckGain
                        sumL *= duck
                        sumR *= duck
                        val vgl = vocalFx.outL * 32768f * currentTakeGain
                        val vgr = vocalFx.outR * 32768f * currentTakeGain
                        sumL += vgl
                        sumR += vgr
                        if (sampleMeter) {
                            val vMono = (vgl + vgr) * (0.5f / 32768f)
                            vocalTakeSqSum += (vMono * vMono).toDouble()
                        }
                    }
                    if (applyEq) {
                        masterEq.processSample(sumL / 32768f, sumR / 32768f)
                        sumL = masterEq.outL * 32767f
                        sumR = masterEq.outR * 32767f
                    }
                    if (useGlueSoftClip) {
                        sumL = VocalFxProcessor.softClip(sumL / 32768f) * 32767f
                        sumR = VocalFxProcessor.softClip(sumR / 32768f) * 32767f
                    }
                    if (playMetronome) {
                        val click = MetronomeMath.clickSampleAtFrame(
                            songFrame = startFrame + f,
                            bpm = metBpm,
                            sampleRate = sampleRate,
                            accentClick = accentClick,
                            normalClick = normalClick
                        ) * metGain
                        sumL += click
                        sumR += click
                    }
                    if (sampleMeter) {
                        val mMono = (sumL + sumR) * (0.5f / 32768f)
                        masterSqSum += (mMono * mMono).toDouble()
                        meterSamples++
                    }
                    val outIdx = f * 2
                    outShorts[outIdx] = sumL.roundToInt().coerceIn(-32768, 32767).toShort()
                    outShorts[outIdx + 1] = sumR.roundToInt().coerceIn(-32768, 32767).toShort()
                }

                val written = audioTrack.write(outShorts, 0, validFrames * 2)
                if (written < 0) break

                if (pendingSeekFrame.get() == NO_SEEK) {
                    val nextFrame = startFrame + validFrames
                    frameCursor.set(nextFrame)

                    val now = System.currentTimeMillis()
                    if (now - lastUiUpdateMs >= 75L) {
                        lastUiUpdateMs = now
                        val posMs = (nextFrame.toLong() * 1000L) / sampleRate
                        val denom = meterSamples.coerceAtLeast(1).toDouble()
                        val levels = HashMap<StemType, Float>(stemCount)
                        for (s in 0 until stemCount) {
                            val rms = sqrt(stemSqSums[s] / denom).toFloat()
                            levels[orderedTypes[s]] = (sqrt(rms) * 1.45f).coerceIn(0f, 1f)
                        }
                        val masterRms = sqrt(masterSqSum / denom).toFloat()
                        val masterLvl = (sqrt(masterRms) * 1.45f).coerceIn(0f, 1f)
                        val vTakeRms = sqrt(vocalTakeSqSum / denom).toFloat()
                        val vTakeLvl = (sqrt(vTakeRms) * 1.45f).coerceIn(0f, 1f)
                        _playbackState.value = _playbackState.value.copy(
                            isPlaying = true,
                            positionMs = posMs.coerceAtMost(track.durationMs),
                            stemLevels = levels,
                            masterLevel = masterLvl,
                            vocalTakeLevel = vTakeLvl
                        )
                    }
                }
            }
        } catch (_: Throwable) {
            shouldPlay = false
            _playbackState.value = _playbackState.value.copy(
                isPlaying = false,
                stemLevels = emptyMap(),
                masterLevel = 0f,
                vocalTakeLevel = 0f
            )
            if (!hasPlayableFiles()) {
                onMissingCacheFiles?.invoke()
            }
        } finally {
            try { takeRaf?.close() } catch (_: Exception) {}
            for (raf in rafs) {
                try { raf?.close() } catch (_: Exception) {}
            }
            try {
                audioTrack.pause()
                audioTrack.flush()
                audioTrack.stop()
            } catch (_: Exception) {}
            try { audioTrack.release() } catch (_: Exception) {}
        }
    }

    private fun applyPlaybackParamsSafe(audioTrack: AudioTrack) {
        try {
            val params = PlaybackParams()
                .setSpeed(playbackSpeed)
                .setPitch(PracticeMath.semitonesToPitchFactor(pitchSemitones))
            audioTrack.playbackParams = params
        } catch (_: Throwable) {
            // Ignore if device HAL rejects an unusual speed/pitch combination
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
        private const val NO_LOOP = -1
    }
}
