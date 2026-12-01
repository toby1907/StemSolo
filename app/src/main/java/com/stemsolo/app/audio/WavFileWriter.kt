package com.stemsolo.app.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Writes and reads standard 16-bit PCM stereo RIFF/WAVE streams, including streaming multi-stem mixdown.
 */
object WavFileWriter {

    private const val CHANNELS = 2
    private const val BITS_PER_SAMPLE = 16
    private const val BYTES_PER_SAMPLE = BITS_PER_SAMPLE / 8

    fun writeFromPcm16File(
        outputStream: OutputStream,
        pcm16File: File,
        sampleRate: Int
    ) {
        val dataSize = pcm16File.length().toInt()
        val buffered = BufferedOutputStream(outputStream, 64 * 1024)
        buffered.write(buildHeader(dataSize, sampleRate))
        BufferedInputStream(FileInputStream(pcm16File), 64 * 1024).use { input ->
            input.copyTo(buffered, bufferSize = 64 * 1024)
        }
        buffered.flush()
    }

    /**
     * Streams and mixes multiple disk-backed 16-bit stereo PCM stem files with per-stem gains
     * directly into a 16-bit stereo WAV [outputStream] using < 256 KB of RAM.
     */
    fun writeMixedPcm16Files(
        outputStream: OutputStream,
        stemsWithGains: List<Pair<File, Float>>,
        frameCount: Int,
        sampleRate: Int
    ) {
        val active = stemsWithGains.filter { it.second > 0.001f && it.first.isFile }
        val safeFrames = if (active.isEmpty()) {
            frameCount.coerceAtLeast(0)
        } else {
            min(
                frameCount.coerceAtLeast(0),
                active.minOf { (it.first.length() / PcmFileIo.BYTES_PER_FRAME).toInt() }
            )
        }
        val dataSize = safeFrames * PcmFileIo.BYTES_PER_FRAME
        val buffered = BufferedOutputStream(outputStream, 64 * 1024)
        buffered.write(buildHeader(dataSize, sampleRate))

        if (active.size == 1 && active[0].second in 0.999f..1.001f) {
            // Fast path: single stem at 100% gain
            val file = active[0].first
            val buf = ByteArray(64 * 1024)
            var remaining = dataSize
            BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
                while (remaining > 0) {
                    val r = input.read(buf, 0, min(buf.size, remaining))
                    if (r <= 0) break
                    buffered.write(buf, 0, r)
                    remaining -= r
                }
            }
            buffered.flush()
            return
        }

        val chunkFrames = 4096
        val chunkBytes = chunkFrames * PcmFileIo.BYTES_PER_FRAME
        val outBuf = ByteArray(chunkBytes)
        val streams = active.map { BufferedInputStream(FileInputStream(it.first), 32 * 1024) }
        val inBufs = Array(active.size) { ByteArray(chunkBytes) }
        val gains = FloatArray(active.size) { active[it].second }

        try {
            var remainingFrames = safeFrames
            while (remainingFrames > 0) {
                val thisChunkFrames = min(chunkFrames, remainingFrames)
                val thisChunkBytes = thisChunkFrames * PcmFileIo.BYTES_PER_FRAME

                for (s in streams.indices) {
                    readFully(streams[s], inBufs[s], thisChunkBytes)
                }

                for (f in 0 until thisChunkFrames) {
                    val bi = f * 4
                    var sumL = 0f
                    var sumR = 0f
                    for (s in streams.indices) {
                        val b = inBufs[s]
                        val g = gains[s]
                        val l = (b[bi + 1].toInt() shl 8) or (b[bi].toInt() and 0xFF)
                        val r = (b[bi + 3].toInt() shl 8) or (b[bi + 2].toInt() and 0xFF)
                        sumL += l * g
                        sumR += r * g
                    }
                    val outL = sumL.roundToInt().coerceIn(-32768, 32767)
                    val outR = sumR.roundToInt().coerceIn(-32768, 32767)
                    outBuf[bi] = (outL and 0xFF).toByte()
                    outBuf[bi + 1] = ((outL shr 8) and 0xFF).toByte()
                    outBuf[bi + 2] = (outR and 0xFF).toByte()
                    outBuf[bi + 3] = ((outR shr 8) and 0xFF).toByte()
                }

                buffered.write(outBuf, 0, thisChunkBytes)
                remainingFrames -= thisChunkFrames
            }
            buffered.flush()
        } finally {
            streams.forEach { try { it.close() } catch (_: Exception) {} }
        }
    }

    fun writeStereo16Bit(
        outputStream: OutputStream,
        stereoPcm: FloatArray,
        sampleRate: Int
    ) {
        val buffered = BufferedOutputStream(outputStream, 64 * 1024)
        val dataSize = stereoPcm.size * BYTES_PER_SAMPLE
        buffered.write(buildHeader(dataSize, sampleRate))

        val chunkBytes = ByteArray(16384)
        var offset = 0
        while (offset < stereoPcm.size) {
            var bytePos = 0
            while (offset < stereoPcm.size && bytePos + 1 < chunkBytes.size) {
                val clamped = stereoPcm[offset++].coerceIn(-1f, 1f)
                val pcm16 = (clamped * 32767f).roundToInt().coerceIn(-32768, 32767)
                chunkBytes[bytePos++] = (pcm16 and 0xFF).toByte()
                chunkBytes[bytePos++] = ((pcm16 shr 8) and 0xFF).toByte()
            }
            buffered.write(chunkBytes, 0, bytePos)
        }
        buffered.flush()
    }

    private fun readFully(input: InputStream, dst: ByteArray, length: Int) {
        var total = 0
        while (total < length) {
            val r = input.read(dst, total, length - total)
            if (r <= 0) {
                dst.fill(0, total, length)
                break
            }
            total += r
        }
    }

    private fun buildHeader(dataSize: Int, sampleRate: Int): ByteArray {
        val byteRate = sampleRate * CHANNELS * BYTES_PER_SAMPLE
        val blockAlign = CHANNELS * BYTES_PER_SAMPLE
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(chunkSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(CHANNELS.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(BITS_PER_SAMPLE.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        return header.array()
    }

    data class WavData(val sampleRate: Int, val channels: Int, val pcm: FloatArray)

    fun read16Bit(inputStream: InputStream): WavData {
        val bytes = inputStream.readBytes()
        require(bytes.size >= 44) { "Invalid WAV stream: fewer than 44 bytes." }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riff = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
        require(riff == "RIFF") { "Invalid WAV header: expected RIFF." }
        buf.int
        val wave = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
        require(wave == "WAVE") { "Invalid WAV header: expected WAVE." }

        var sampleRate = 44100
        var channels = 2
        var dataOffset = -1
        var dataLength = 0

        while (buf.remaining() >= 8) {
            val id = ByteArray(4).also { buf.get(it) }.toString(Charsets.US_ASCII)
            val size = buf.int
            when (id) {
                "fmt " -> {
                    val start = buf.position()
                    buf.short
                    channels = buf.short.toInt()
                    sampleRate = buf.int
                    buf.position(start + size)
                }
                "data" -> {
                    dataOffset = buf.position()
                    dataLength = size.coerceAtMost(buf.remaining())
                    break
                }
                else -> {
                    val next = (buf.position() + size).coerceAtMost(bytes.size)
                    buf.position(next)
                }
            }
        }
        require(dataOffset >= 0) { "WAV stream missing data chunk." }

        val sampleCount = dataLength / 2
        val pcm = FloatArray(sampleCount)
        buf.position(dataOffset)
        for (i in 0 until sampleCount) {
            pcm[i] = buf.short / 32767f
        }
        return WavData(sampleRate = sampleRate, channels = channels, pcm = pcm)
    }
}
