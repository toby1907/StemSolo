package com.stemsolo.app.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Writes and reads standard 16-bit PCM stereo RIFF/WAVE streams.
 */
object WavFileWriter {

    private const val CHANNELS = 2
    private const val BITS_PER_SAMPLE = 16
    private const val BYTES_PER_SAMPLE = BITS_PER_SAMPLE / 8

    /**
     * Streams a disk-backed 16-bit stereo PCM file directly into a WAV [outputStream]
     * using a tiny 64 KB buffer (zero large heap allocations).
     */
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

    private fun buildHeader(dataSize: Int, sampleRate: Int): ByteArray {
        val byteRate = sampleRate * CHANNELS * BYTES_PER_SAMPLE
        val blockAlign = CHANNELS * BYTES_PER_SAMPLE
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(chunkSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM fmt subchunk size
        header.putShort(1) // AudioFormat = 1 (PCM)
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
        buf.int // chunk size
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
                    buf.short // format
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
