package com.stemsolo.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class RecordingAlignmentTest {

    @Test
    fun offsetMsToFrames_clampsAndConvertsAccurately() {
        assertEquals(0, RecordingAlignment.offsetMsToFrames(0, 44100))
        assertEquals(-4410, RecordingAlignment.offsetMsToFrames(-100, 44100))
        assertEquals(2400, RecordingAlignment.offsetMsToFrames(50, 48000))
        // Clamps beyond +/-250 ms
        assertEquals(-11025, RecordingAlignment.offsetMsToFrames(-999, 44100))
        assertEquals(11025, RecordingAlignment.offsetMsToFrames(999, 44100))
    }

    @Test
    fun computeChunkOverlap_handlesPunchInAndNegativeLatencyOffset() {
        // Recording started at frame 1000, latency offset -100 frames => take starts at song frame 900, length 500 => [900, 1400)
        assertNull(
            RecordingAlignment.computeChunkOverlap(
                chunkStartSongFrame = 0,
                chunkFrameCount = 500,
                recordingStartFrame = 1000,
                latencyOffsetFrames = -100,
                takeTotalFrames = 500
            )
        )

        // Chunk [800, 1100) overlaps [900, 1100): localOffset = 100, takeFileStart = 0, overlapFrames = 200
        val overlap1 = RecordingAlignment.computeChunkOverlap(
            chunkStartSongFrame = 800,
            chunkFrameCount = 300,
            recordingStartFrame = 1000,
            latencyOffsetFrames = -100,
            takeTotalFrames = 500
        )
        assertEquals(Triple(100, 0, 200), overlap1)

        // Chunk [1200, 1600) overlaps [1200, 1400): localOffset = 0, takeFileStart = 300, overlapFrames = 200
        val overlap2 = RecordingAlignment.computeChunkOverlap(
            chunkStartSongFrame = 1200,
            chunkFrameCount = 400,
            recordingStartFrame = 1000,
            latencyOffsetFrames = -100,
            takeTotalFrames = 500
        )
        assertEquals(Triple(0, 300, 200), overlap2)
    }

    @Test
    fun monoShortsToStereoBytesAndLevel_duplicatesChannelsAndMeters() {
        val mono = shortArrayOf(16384, -16384, 0, 8192)
        val stereoOut = ByteArray(mono.size * PcmFileIo.BYTES_PER_FRAME)
        val level = RecordingAlignment.monoShortsToStereoBytesAndLevel(mono, mono.size, stereoOut)

        assertTrue("Expected positive meter level, got $level", level > 0.3f && level <= 1.0f)

        // Verify frame 0 L == R == 16384
        val l0 = (stereoOut[1].toInt() shl 8) or (stereoOut[0].toInt() and 0xFF)
        val r0 = (stereoOut[3].toInt() shl 8) or (stereoOut[2].toInt() and 0xFF)
        assertEquals(16384, l0)
        assertEquals(16384, r0)

        // Verify frame 1 L == R == -16384
        val l1 = (stereoOut[5].toInt() shl 8) or (stereoOut[4].toInt() and 0xFF)
        val r1 = (stereoOut[7].toInt() shl 8) or (stereoOut[6].toInt() and 0xFF)
        assertEquals(-16384, l1)
        assertEquals(-16384, r1)
    }

    @Test
    fun mixToPcm16AndWav_alignsVocalOverdubAtPunchInWithLatencyOffset() {
        val tempDir = Files.createTempDirectory("stemsolo_overdub_test").toFile()
        try {
            val totalFrames = 1000
            val backingFile = File(tempDir, "backing.pcm")
            val vocalFile = File(tempDir, "vocal.pcm")
            val outPcmFile = File(tempDir, "cover.pcm")

            // Backing stem: constant +0.25 on L/R
            val backingFloats = FloatArray(totalFrames * 2) { 0.25f }
            PcmFileIo.writeFloatArrayToFile(backingFile, backingFloats)

            // Vocal take: 200 frames of constant +0.50 on L/R
            val vocalFloats = FloatArray(200 * 2) { 0.50f }
            PcmFileIo.writeFloatArrayToFile(vocalFile, vocalFloats)

            // Punch-in at frame 400, latency offset -50 => vocal lands on [350, 550)
            val overdub = VocalOverdubInput(
                pcmFile = vocalFile,
                startFrame = 400,
                latencyOffsetFrames = -50,
                gain = 1.0f
            )

            val written = AudioExporter.mixToPcm16File(
                stemsWithGains = listOf(backingFile to 1.0f),
                frameCount = totalFrames,
                outputPcmFile = outPcmFile,
                vocalOverdub = overdub
            )
            assertEquals(totalFrames, written)

            val mixed = PcmFileIo.readFileToFloatArray(outPcmFile)
            // Before overdub (frame 100): backing only (~0.25)
            assertEquals(0.25f, mixed[100 * 2], 0.01f)
            // Inside overdub (frame 350 and 549): backing + vocal (~0.75)
            assertEquals(0.75f, mixed[350 * 2], 0.01f)
            assertEquals(0.75f, mixed[549 * 2], 0.01f)
            // After overdub (frame 550): backing only (~0.25)
            assertEquals(0.25f, mixed[550 * 2], 0.01f)

            // Also verify WavFileWriter produces the same aligned cover mix
            val wavOut = ByteArrayOutputStream()
            WavFileWriter.writeMixedPcm16Files(
                outputStream = wavOut,
                stemsWithGains = listOf(backingFile to 1.0f),
                frameCount = totalFrames,
                sampleRate = 44100,
                vocalOverdub = overdub
            )
            val decodedWav = WavFileWriter.read16Bit(ByteArrayInputStream(wavOut.toByteArray()))
            assertNotNull(decodedWav)
            assertEquals(44100, decodedWav.sampleRate)
            assertEquals(0.25f, decodedWav.pcm[100 * 2], 0.01f)
            assertEquals(0.75f, decodedWav.pcm[400 * 2], 0.01f)
            assertEquals(0.25f, decodedWav.pcm[600 * 2], 0.01f)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
