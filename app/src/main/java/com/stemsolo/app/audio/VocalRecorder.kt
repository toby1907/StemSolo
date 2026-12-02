package com.stemsolo.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

data class RecordingState(
    val isRecording: Boolean = false,
    val micLevel: Float = 0f,
    val recordedMs: Long = 0L
)

/**
 * Low-memory streaming vocal recorder backed by Android [AudioRecord].
 *
 * Captures mono 16-bit PCM from the microphone at the backing track's sample rate and writes
 * stereo 16-bit LE PCM directly to disk (`cacheDir/active_recording/`), keeping heap usage < 32 KB
 * even for long songs.
 */
class VocalRecorder(private val recordingDir: File) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var recordingActive = false
    private var recordJob: Job? = null

    private val _recordingState = MutableStateFlow(RecordingState())
    val recordingState: StateFlow<RecordingState> = _recordingState.asStateFlow()

    @Volatile
    private var activeFile: File? = null

    @Volatile
    private var activeStartFrame: Int = 0

    @Volatile
    private var activeSampleRate: Int = 44100

    @Volatile
    private var capturedFrames: Int = 0

    /**
     * Starts streaming microphone audio into a fresh PCM file.
     * Caller must verify `Manifest.permission.RECORD_AUDIO` before calling.
     */
    @SuppressLint("MissingPermission")
    fun start(
        sampleRate: Int,
        startFrame: Int,
        onError: (String) -> Unit
    ): Boolean {
        if (recordingActive) return false

        val safeRate = sampleRate.coerceIn(8000, 48000)
        val minBufBytes = AudioRecord.getMinBufferSize(
            safeRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes <= 0) {
            onError("Microphone does not support $safeRate Hz recording on this device.")
            return false
        }

        val audioRecord = try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(safeRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBufBytes * 2)
                .build()
        } catch (e: Throwable) {
            onError(e.message ?: "Could not initialize microphone recorder.")
            return false
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            try { audioRecord.release() } catch (_: Exception) {}
            onError("Microphone could not be initialized. Check if another app is using it.")
            return false
        }

        if (!recordingDir.exists()) recordingDir.mkdirs()
        val outFile = File(recordingDir, "vocal_take_${System.currentTimeMillis()}.pcm")

        activeFile = outFile
        activeStartFrame = startFrame.coerceAtLeast(0)
        activeSampleRate = safeRate
        capturedFrames = 0
        recordingActive = true
        _recordingState.value = RecordingState(isRecording = true, micLevel = 0f, recordedMs = 0L)

        try {
            audioRecord.startRecording()
        } catch (e: Throwable) {
            recordingActive = false
            _recordingState.value = RecordingState()
            try { audioRecord.release() } catch (_: Exception) {}
            onError(e.message ?: "Failed to start microphone capture.")
            return false
        }

        recordJob = scope.launch {
            val chunkSamples = 1024
            val monoBuf = ShortArray(chunkSamples)
            val stereoBytes = ByteArray(chunkSamples * PcmFileIo.BYTES_PER_FRAME)
            var lastUiMs = 0L

            try {
                BufferedOutputStream(FileOutputStream(outFile), 32 * 1024).use { out ->
                    while (recordingActive && isActive) {
                        val read = audioRecord.read(monoBuf, 0, chunkSamples)
                        if (read <= 0) {
                            if (read < 0) break
                            continue
                        }
                        val level = RecordingAlignment.monoShortsToStereoBytesAndLevel(
                            monoSamples = monoBuf,
                            sampleCount = read,
                            stereoBytesOut = stereoBytes
                        )
                        out.write(stereoBytes, 0, read * PcmFileIo.BYTES_PER_FRAME)
                        capturedFrames += read

                        val now = System.currentTimeMillis()
                        if (now - lastUiMs >= 65L) {
                            lastUiMs = now
                            val recMs = (capturedFrames.toLong() * 1000L) / safeRate
                            _recordingState.value = RecordingState(
                                isRecording = true,
                                micLevel = level,
                                recordedMs = recMs
                            )
                        }
                    }
                    out.flush()
                }
            } catch (e: Throwable) {
                if (recordingActive) {
                    onError(e.message ?: "Recording interrupted unexpectedly.")
                }
            } finally {
                recordingActive = false
                try { audioRecord.stop() } catch (_: Exception) {}
                try { audioRecord.release() } catch (_: Exception) {}
                _recordingState.value = RecordingState(isRecording = false, micLevel = 0f, recordedMs = 0L)
            }
        }

        return true
    }

    /**
     * Stops active recording, waits for the file flush to finish, and returns the finalized [VocalTakeTrack]
     * if any audio frames were captured.
     */
    suspend fun stopAndFinalize(): VocalTakeTrack? {
        recordingActive = false
        recordJob?.join()
        recordJob = null
        _recordingState.value = RecordingState(isRecording = false, micLevel = 0f, recordedMs = 0L)

        val file = activeFile ?: return null
        val frames = (file.length() / PcmFileIo.BYTES_PER_FRAME).toInt()
        if (frames <= 0 || !file.isFile) {
            file.delete()
            return null
        }

        // Clean up older vocal take files in recordingDir
        recordingDir.listFiles()?.forEach { candidate ->
            if (candidate.absolutePath != file.absolutePath) {
                candidate.delete()
            }
        }

        return VocalTakeTrack(
            pcmFile = file,
            startFrame = activeStartFrame,
            frameCount = frames,
            sampleRate = activeSampleRate
        )
    }

    fun cancelAndDiscard() {
        recordingActive = false
        recordJob?.cancel()
        recordJob = null
        activeFile?.delete()
        activeFile = null
        capturedFrames = 0
        _recordingState.value = RecordingState()
    }

    fun release() {
        cancelAndDiscard()
        scope.cancel()
    }
}
