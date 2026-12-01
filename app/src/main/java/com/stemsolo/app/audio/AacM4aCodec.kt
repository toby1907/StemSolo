package com.stemsolo.app.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Abstraction for compressing/decompressing stereo 16-bit PCM stems for the Saved Library.
 */
interface StemAudioCodec {
    val fileExtension: String
    fun encodePcm16(
        pcm16File: File,
        sampleRate: Int,
        outputFile: File,
        onProgress: (Float) -> Unit = {}
    )
    fun decodeToPcm16(encodedFile: File, outputPcm16File: File)
}

/**
 * Native Android MediaCodec + MediaMuxer AAC-LC (.m4a) codec.
 *
 * Uses non-blocking inner feed & drain loops so hardware/software AAC encoding completes in
 * ~1-3 seconds even on long songs (avoiding 10 ms per-frame timeout stalls).
 */
class AacM4aCodec(
    private val bitRate: Int = 160_000
) : StemAudioCodec {

    override val fileExtension: String = "m4a"

    override fun encodePcm16(
        pcm16File: File,
        sampleRate: Int,
        outputFile: File,
        onProgress: (Float) -> Unit
    ) {
        val safeRate = sampleRate.coerceIn(8000, 96000)
        val totalBytes = pcm16File.length().coerceAtLeast(1L)
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, safeRate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val bufferInfo = MediaCodec.BufferInfo()
            val readBuf = ByteArray(16384)
            var sawInputEos = false
            var sawOutputEos = false
            var totalFramesFed = 0L
            var totalBytesFed = 0L
            var lastReported = 0f

            BufferedInputStream(FileInputStream(pcm16File), 128 * 1024).use { pcmIn ->
                while (!sawOutputEos) {
                    if (Thread.currentThread().isInterrupted) {
                        throw InterruptedException("AAC encoding cancelled")
                    }

                    var madeProgress = false

                    // 1. Feed all currently available input buffers without blocking
                    while (!sawInputEos) {
                        val inIdx = encoder.dequeueInputBuffer(0L)
                        if (inIdx < 0) break
                        madeProgress = true

                        val inBuf = encoder.getInputBuffer(inIdx)
                        if (inBuf == null) {
                            encoder.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                            continue
                        }
                        inBuf.clear()
                        val maxBytes = min(inBuf.capacity(), readBuf.size)
                        val alignedMax = maxBytes - (maxBytes % PcmFileIo.BYTES_PER_FRAME)
                        val bytesRead = readAligned(pcmIn, readBuf, alignedMax)
                        if (bytesRead <= 0) {
                            val eosPtsUs = (totalFramesFed * 1_000_000L) / safeRate
                            encoder.queueInputBuffer(
                                inIdx,
                                0,
                                0,
                                eosPtsUs,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            sawInputEos = true
                        } else {
                            inBuf.put(readBuf, 0, bytesRead)
                            val ptsUs = (totalFramesFed * 1_000_000L) / safeRate
                            encoder.queueInputBuffer(inIdx, 0, bytesRead, ptsUs, 0)
                            totalFramesFed += (bytesRead / PcmFileIo.BYTES_PER_FRAME)
                            totalBytesFed += bytesRead

                            val frac = (totalBytesFed.toFloat() / totalBytes).coerceIn(0f, 0.99f)
                            if (frac - lastReported >= 0.05f) {
                                lastReported = frac
                                onProgress(frac)
                            }
                        }
                    }

                    // 2. Drain ALL currently ready output buffers (multiple AAC frames can be ready!)
                    while (!sawOutputEos) {
                        val waitUs = if (madeProgress) 0L else IDLE_WAIT_US
                        val outIdx = encoder.dequeueOutputBuffer(bufferInfo, waitUs)
                        when {
                            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break

                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                madeProgress = true
                                if (!muxerStarted) {
                                    trackIndex = muxer.addTrack(encoder.outputFormat)
                                    muxer.start()
                                    muxerStarted = true
                                }
                            }

                            outIdx >= 0 -> {
                                madeProgress = true
                                val outBuf = encoder.getOutputBuffer(outIdx)
                                val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                if (outBuf != null && bufferInfo.size > 0 && !isConfig && muxerStarted) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                                }
                                encoder.releaseOutputBuffer(outIdx, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    sawOutputEos = true
                                }
                            }

                            else -> break
                        }
                    }
                }
            }
            onProgress(1f)
        } catch (e: Throwable) {
            outputFile.delete()
            throw e
        } finally {
            try { encoder.stop() } catch (_: Exception) {}
            try { encoder.release() } catch (_: Exception) {}
            try {
                if (muxerStarted) muxer?.stop()
            } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    override fun decodeToPcm16(encodedFile: File, outputPcm16File: File) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null

        try {
            extractor.setDataSource(encodedFile.absolutePath)
            var trackIdx = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIdx = i
                    inputFormat = fmt
                    break
                }
            }
            if (trackIdx < 0 || inputFormat == null) {
                throw IllegalStateException("No audio track found in saved stem ${encodedFile.name}")
            }

            extractor.selectTrack(trackIdx)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val scratch = ByteArray(16384)
            var sawInputEos = false
            var sawOutputEos = false

            BufferedOutputStream(FileOutputStream(outputPcm16File), 128 * 1024).use { pcmOut ->
                while (!sawOutputEos) {
                    var madeProgress = false

                    // 1. Feed all available input buffers
                    while (!sawInputEos) {
                        val inIdx = decoder.dequeueInputBuffer(0L)
                        if (inIdx < 0) break
                        madeProgress = true
                        val inBuf = decoder.getInputBuffer(inIdx) ?: break
                        val size = extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            sawInputEos = true
                        } else {
                            decoder.queueInputBuffer(
                                inIdx, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0
                            )
                            extractor.advance()
                        }
                    }

                    // 2. Drain all available output buffers
                    while (!sawOutputEos) {
                        val waitUs = if (madeProgress) 0L else IDLE_WAIT_US
                        val outIdx = decoder.dequeueOutputBuffer(bufferInfo, waitUs)
                        when {
                            outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break

                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                madeProgress = true
                                val outFmt = decoder.outputFormat
                                if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                                    outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                ) {
                                    pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                }
                            }

                            outIdx >= 0 -> {
                                madeProgress = true
                                val outBuf = decoder.getOutputBuffer(outIdx)
                                if (outBuf != null && bufferInfo.size > 0) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    outBuf.order(ByteOrder.LITTLE_ENDIAN)
                                    writeStereo16(outBuf, bufferInfo.size, channelCount, pcmEncoding, pcmOut, scratch)
                                }
                                decoder.releaseOutputBuffer(outIdx, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    sawOutputEos = true
                                }
                            }

                            else -> break
                        }
                    }
                }
                pcmOut.flush()
            }
        } catch (e: Throwable) {
            outputPcm16File.delete()
            throw e
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun readAligned(input: BufferedInputStream, dst: ByteArray, maxBytes: Int): Int {
        var total = 0
        while (total < maxBytes) {
            val r = input.read(dst, total, maxBytes - total)
            if (r <= 0) break
            total += r
        }
        return total - (total % PcmFileIo.BYTES_PER_FRAME)
    }

    private fun writeStereo16(
        buffer: java.nio.ByteBuffer,
        byteCount: Int,
        channelCount: Int,
        pcmEncoding: Int,
        out: BufferedOutputStream,
        scratch: ByteArray
    ) {
        val safeCh = channelCount.coerceAtLeast(1)
        if (pcmEncoding == AudioFormat.ENCODING_PCM_16BIT && safeCh == 2) {
            var remaining = byteCount
            while (remaining > 0) {
                val chunk = min(remaining, scratch.size)
                buffer.get(scratch, 0, chunk)
                out.write(scratch, 0, chunk)
                remaining -= chunk
            }
            return
        }

        var pos = 0
        fun emit(l: Int, r: Int) {
            if (pos + 4 > scratch.size) {
                out.write(scratch, 0, pos)
                pos = 0
            }
            scratch[pos++] = (l and 0xFF).toByte()
            scratch[pos++] = ((l shr 8) and 0xFF).toByte()
            scratch[pos++] = (r and 0xFF).toByte()
            scratch[pos++] = ((r shr 8) and 0xFF).toByte()
        }

        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val frames = (byteCount / 4) / safeCh
                for (f in 0 until frames) {
                    val l = (buffer.float.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                    val r = if (safeCh >= 2) {
                        (buffer.float.coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767)
                    } else l
                    for (c in 2 until safeCh) buffer.float
                    emit(l, r)
                }
            }
            else -> {
                val frames = (byteCount / 2) / safeCh
                for (f in 0 until frames) {
                    val l = buffer.short.toInt()
                    val r = if (safeCh >= 2) buffer.short.toInt() else l
                    for (c in 2 until safeCh) buffer.short
                    emit(l, r)
                }
            }
        }
        if (pos > 0) out.write(scratch, 0, pos)
    }

    companion object {
        private const val IDLE_WAIT_US = 2_000L
    }
}
