package com.stemsolo.app.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Streams local audio files (MP3, M4A/AAC, WAV, FLAC, OGG) through Android's native
 * MediaExtractor + MediaCodec directly into a disk-backed 16-bit stereo PCM file in cacheDir.
 *
 * Uses < 1 MB of JVM heap regardless of song duration, preventing OutOfMemoryError.
 */
class AudioDecoder(private val context: Context) {

    suspend fun decode(
        uri: Uri,
        onProgress: (Float) -> Unit = {}
    ): DecodedAudio {
        val title = resolveDisplayName(uri)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null

        val workDir = File(context.cacheDir, "stemsolo_audio").apply { if (!exists()) mkdirs() }
        val pcmFile = File(workDir, "decoded_${System.currentTimeMillis()}.pcm")
        // Clean up old decoded files
        workDir.listFiles { f -> f.name.startsWith("decoded_") && f != pcmFile }?.forEach { it.delete() }

        val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
            ?: throw IllegalStateException("Unable to open selected audio file.")

        try {
            afd.use { descriptor ->
                if (descriptor.declaredLength < 0) {
                    extractor.setDataSource(descriptor.fileDescriptor)
                } else {
                    extractor.setDataSource(
                        descriptor.fileDescriptor,
                        descriptor.startOffset,
                        descriptor.declaredLength
                    )
                }

                var audioTrackIndex = -1
                var inputFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        inputFormat = format
                        break
                    }
                }

                if (audioTrackIndex < 0 || inputFormat == null) {
                    throw IllegalArgumentException("No audio track found in the selected file.")
                }

                extractor.selectTrack(audioTrackIndex)
                val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                    ?: throw IllegalArgumentException("Missing audio MIME type.")
                var sampleRate = inputFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
                var channelCount = inputFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
                val durationUs = inputFormat.getLongOrDefault(MediaFormat.KEY_DURATION, 0L)
                var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

                val decoder = MediaCodec.createDecoderByType(mime)
                codec = decoder
                decoder.configure(inputFormat, null, null, 0)
                decoder.start()

                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                var lastReportedProgress = 0f
                var totalFramesWritten = 0
                val scratchOut = ByteArray(16384)

                BufferedOutputStream(FileOutputStream(pcmFile), 64 * 1024).use { pcmOut ->
                    while (!sawOutputEos) {
                        currentCoroutineContext().ensureActive()

                        if (!sawInputEos) {
                            val inputBufferIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                            if (inputBufferIndex >= 0) {
                                val inputBuffer = decoder.getInputBuffer(inputBufferIndex)
                                if (inputBuffer != null) {
                                    val sampleSize = extractor.readSampleData(inputBuffer, 0)
                                    if (sampleSize < 0) {
                                        decoder.queueInputBuffer(
                                            inputBufferIndex,
                                            0,
                                            0,
                                            0L,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                        )
                                        sawInputEos = true
                                    } else {
                                        val pts = extractor.sampleTime.coerceAtLeast(0L)
                                        decoder.queueInputBuffer(inputBufferIndex, 0, sampleSize, pts, 0)
                                        extractor.advance()
                                    }
                                }
                            }
                        }

                        val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                        when {
                            outputIndex >= 0 -> {
                                val outputBuffer = decoder.getOutputBuffer(outputIndex)
                                if (outputBuffer != null && bufferInfo.size > 0) {
                                    outputBuffer.position(bufferInfo.offset)
                                    outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                    outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

                                    totalFramesWritten += writeStereo16BitPcm(
                                        buffer = outputBuffer,
                                        byteCount = bufferInfo.size,
                                        channelCount = channelCount,
                                        pcmEncoding = pcmEncoding,
                                        out = pcmOut,
                                        scratch = scratchOut
                                    )

                                    if (durationUs > 0L) {
                                        val progress = (bufferInfo.presentationTimeUs.toFloat() / durationUs)
                                            .coerceIn(0f, 0.99f)
                                        if (progress - lastReportedProgress >= 0.02f) {
                                            lastReportedProgress = progress
                                            onProgress(progress)
                                        }
                                    }
                                }

                                decoder.releaseOutputBuffer(outputIndex, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    sawOutputEos = true
                                }
                            }

                            outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val outFormat = decoder.outputFormat
                                sampleRate = outFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                                channelCount = outFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                                    outFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                ) {
                                    pcmEncoding = outFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                }
                            }
                        }
                    }
                    pcmOut.flush()
                }

                onProgress(1f)
                if (totalFramesWritten <= 0) {
                    pcmFile.delete()
                    throw IllegalStateException("Decoded audio was empty. Try a standard MP3, WAV, or M4A file.")
                }

                val computedDurationMs = (totalFramesWritten.toLong() * 1000L) / sampleRate.coerceAtLeast(1)
                return DecodedAudio(
                    title = title,
                    sampleRate = sampleRate,
                    originalChannels = channelCount,
                    pcmFile = pcmFile,
                    frameCount = totalFramesWritten,
                    durationMs = computedDurationMs
                )
            }
        } catch (e: Throwable) {
            pcmFile.delete()
            throw e
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun writeStereo16BitPcm(
        buffer: java.nio.ByteBuffer,
        byteCount: Int,
        channelCount: Int,
        pcmEncoding: Int,
        out: BufferedOutputStream,
        scratch: ByteArray
    ): Int {
        val safeChannels = channelCount.coerceAtLeast(1)
        var outPos = 0

        fun emitStereoShort(left: Int, right: Int) {
            if (outPos + 4 > scratch.size) {
                out.write(scratch, 0, outPos)
                outPos = 0
            }
            scratch[outPos++] = (left and 0xFF).toByte()
            scratch[outPos++] = ((left shr 8) and 0xFF).toByte()
            scratch[outPos++] = (right and 0xFF).toByte()
            scratch[outPos++] = ((right shr 8) and 0xFF).toByte()
        }

        val frameCount = when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val frames = (byteCount / 4) / safeChannels
                for (f in 0 until frames) {
                    val l = (buffer.float.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                    val r = if (safeChannels >= 2) {
                        (buffer.float.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                    } else l
                    for (c in 2 until safeChannels) buffer.float
                    emitStereoShort(l, r)
                }
                frames
            }

            AudioFormat.ENCODING_PCM_8BIT -> {
                val frames = byteCount / safeChannels
                for (f in 0 until frames) {
                    val l = (((buffer.get().toInt() and 0xFF) - 128) shl 8).coerceIn(-32768, 32767)
                    val r = if (safeChannels >= 2) {
                        (((buffer.get().toInt() and 0xFF) - 128) shl 8).coerceIn(-32768, 32767)
                    } else l
                    for (c in 2 until safeChannels) buffer.get()
                    emitStereoShort(l, r)
                }
                frames
            }

            else -> { // ENCODING_PCM_16BIT
                val frames = (byteCount / 2) / safeChannels
                for (f in 0 until frames) {
                    val l = buffer.short.toInt()
                    val r = if (safeChannels >= 2) buffer.short.toInt() else l
                    for (c in 2 until safeChannels) buffer.short
                    emitStereoShort(l, r)
                }
                frames
            }
        }

        if (outPos > 0) {
            out.write(scratch, 0, outPos)
        }
        return frameCount
    }

    private fun resolveDisplayName(uri: Uri): String {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val rawName = cursor.getString(idx)
                    if (!rawName.isNullOrBlank()) {
                        return rawName.substringBeforeLast('.')
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Imported Track"
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int {
        return if (containsKey(key)) getInteger(key) else default
    }

    private fun MediaFormat.getLongOrDefault(key: String, default: Long): Long {
        return if (containsKey(key)) getLong(key) else default
    }

    companion object {
        private const val TIMEOUT_US = 10_000L
    }
}
