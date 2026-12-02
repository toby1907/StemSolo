package com.stemsolo.app

import com.stemsolo.app.audio.LibraryFilter
import com.stemsolo.app.audio.PcmFileIo
import com.stemsolo.app.audio.SeparatedStems
import com.stemsolo.app.audio.StemAudioCodec
import com.stemsolo.app.audio.StemType
import com.stemsolo.app.audio.TrackLibraryRepository
import com.stemsolo.app.audio.VocalFxPreset
import com.stemsolo.app.audio.VocalFxSettings
import com.stemsolo.app.audio.VocalTakeTrack
import com.stemsolo.app.audio.WavFileWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class TrackLibraryRepositoryTest {

    @Test
    fun saveListReloadAndDeleteRoundTripsCleanly() {
        val root = File(System.getProperty("java.io.tmpdir"), "stemsolo_lib_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val libDir = File(root, "library")
        try {
            val repo = TrackLibraryRepository(libDir)
            assertTrue(repo.listAll().isEmpty())

            val instPcm1 = floatArrayOf(0.1f, -0.1f, 0.4f, -0.4f, 0.8f, -0.8f)
            val voxPcm1 = floatArrayOf(0.2f, 0.2f, -0.3f, -0.3f, 0.5f, 0.5f)
            val fInst1 = File(cacheDir, "inst1.pcm").also { PcmFileIo.writeFloatArrayToFile(it, instPcm1) }
            val fVox1 = File(cacheDir, "vox1.pcm").also { PcmFileIo.writeFloatArrayToFile(it, voxPcm1) }

            val saved1 = repo.save(
                SeparatedStems(
                    title = "Carry Out (Timbaland) 🎵",
                    sampleRate = 44100,
                    frameCount = 3,
                    durationMs = 215_000L,
                    instrumentalFile = fInst1,
                    vocalsFile = fVox1,
                    waveformPeaks = listOf(0.2f, 0.6f, 0.9f),
                    engineName = "spleeter_2stems_fp16.tflite • XNNPACK",
                    isNeuralModel = true,
                    processingTimeMs = 4200L
                ),
                createdAtMs = 1000L
            )

            val fInst2 = File(cacheDir, "inst2.pcm").also { PcmFileIo.writeFloatArrayToFile(it, instPcm1) }
            val fVox2 = File(cacheDir, "vox2.pcm").also { PcmFileIo.writeFloatArrayToFile(it, voxPcm1) }
            val saved2 = repo.save(
                SeparatedStems(
                    title = "Second Track",
                    sampleRate = 48000,
                    frameCount = 3,
                    durationMs = 180_000L,
                    instrumentalFile = fInst2,
                    vocalsFile = fVox2,
                    waveformPeaks = listOf(0.5f, 0.5f),
                    engineName = "Spectral DSP (Built-in)",
                    isNeuralModel = false,
                    processingTimeMs = 900L
                ),
                createdAtMs = 2000L
            )

            val listed = repo.listAll()
            assertEquals(2, listed.size)
            assertEquals(saved2.id, listed[0].id)
            assertEquals(saved1.id, listed[1].id)
            assertFalse(listed[1].isCompressed)
            assertEquals("Carry Out (Timbaland) 🎵", listed[1].title)

            val reloaded = repo.prepareForPlayback(listed[1], File(root, "playback"))
            val decodedInst = PcmFileIo.readFileToFloatArray(reloaded.instrumentalFile)
            assertEquals(instPcm1.size, decodedInst.size)
            for (i in instPcm1.indices) {
                assertEquals(instPcm1[i], decodedInst[i], 1e-3f)
            }

            assertTrue(repo.delete(saved1.id))
            assertFalse(saved1.instrumentalFile.exists())
            assertEquals(1, repo.listAll().size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun compressedCodecSavesSmallerFilesAndDecodesOnDemand() {
        val root = File(System.getProperty("java.io.tmpdir"), "stemsolo_comp_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val playbackDir = File(root, "playback")
        val libDir = File(root, "library")

        val fakeCodec = object : StemAudioCodec {
            override val fileExtension: String = "gzpcm"
            override fun encodePcm16(
                pcm16File: File,
                sampleRate: Int,
                outputFile: File,
                onProgress: (Float) -> Unit
            ) {
                GZIPOutputStream(outputFile.outputStream()).use { gz ->
                    pcm16File.inputStream().use { it.copyTo(gz) }
                }
                onProgress(1f)
            }
            override fun decodeToPcm16(encodedFile: File, outputPcm16File: File) {
                GZIPInputStream(encodedFile.inputStream()).use { gz ->
                    outputPcm16File.outputStream().use { gz.copyTo(it) }
                }
            }
        }

        try {
            val repo = TrackLibraryRepository(libDir, stemCodec = fakeCodec)
            val instPcm = FloatArray(4096 * 2) { i -> if (i % 2 == 0) 0.25f else -0.25f }
            val voxPcm = FloatArray(4096 * 2) { 0.1f }
            val fInst = File(cacheDir, "inst.pcm").also { PcmFileIo.writeFloatArrayToFile(it, instPcm) }
            val fVox = File(cacheDir, "vox.pcm").also { PcmFileIo.writeFloatArrayToFile(it, voxPcm) }
            val rawTotalBytes = fInst.length() + fVox.length()

            val saved = repo.save(
                SeparatedStems(
                    title = "Compressed Song",
                    sampleRate = 44100,
                    frameCount = 4096,
                    durationMs = 93L,
                    instrumentalFile = fInst,
                    vocalsFile = fVox,
                    waveformPeaks = listOf(0.5f, 0.8f),
                    engineName = "spleeter_2stems_fp16.tflite • XNNPACK",
                    isNeuralModel = true,
                    processingTimeMs = 1200L
                )
            )

            assertTrue(saved.isCompressed)
            assertTrue(saved.instrumentalFile.name.endsWith(".gzpcm"))
            assertTrue("Compressed size (${saved.sizeBytes}) should be much smaller than raw ($rawTotalBytes)", saved.sizeBytes < rawTotalBytes / 4)

            val loadedFromDisk = repo.listAll().single()
            assertTrue(loadedFromDisk.isCompressed)

            val playable = repo.prepareForPlayback(loadedFromDisk, playbackDir)
            assertEquals(4096, playable.frameCount)
            val decoded = PcmFileIo.readFileToFloatArray(playable.instrumentalFile)
            assertEquals(0.25f, decoded[0], 1e-3f)
            assertEquals(-0.25f, decoded[1], 1e-3f)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun fourStemTrackPersistsReloadsAndExportsMixedWav() {
        val root = File(System.getProperty("java.io.tmpdir"), "stemsolo_4stem_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val libDir = File(root, "library")
        try {
            val repo = TrackLibraryRepository(libDir)
            val drums = floatArrayOf(0.2f, 0.2f, 0.2f, 0.2f)
            val bass = floatArrayOf(0.3f, 0.3f, 0.3f, 0.3f)
            val other = floatArrayOf(0.1f, 0.1f, 0.1f, 0.1f)
            val vocals = floatArrayOf(0.4f, 0.4f, 0.4f, 0.4f)

            val fDrums = File(cacheDir, "d.pcm").also { PcmFileIo.writeFloatArrayToFile(it, drums) }
            val fBass = File(cacheDir, "b.pcm").also { PcmFileIo.writeFloatArrayToFile(it, bass) }
            val fOther = File(cacheDir, "o.pcm").also { PcmFileIo.writeFloatArrayToFile(it, other) }
            val fVox = File(cacheDir, "v.pcm").also { PcmFileIo.writeFloatArrayToFile(it, vocals) }

            val saved = repo.save(
                SeparatedStems(
                    title = "Four Stem Song",
                    sampleRate = 44100,
                    frameCount = 2,
                    durationMs = 100L,
                    stemFiles = linkedMapOf(
                        StemType.DRUMS to fDrums,
                        StemType.BASS to fBass,
                        StemType.OTHER to fOther,
                        StemType.VOCALS to fVox
                    ),
                    waveformPeaks = listOf(0.5f, 0.7f),
                    engineName = "spleeter_4stems_fp16.tflite • XNNPACK (4-Stem)",
                    isNeuralModel = true,
                    processingTimeMs = 5000L
                )
            )

            assertTrue(saved.isFourStem)
            assertEquals(4, saved.stemFiles.size)

            val reloaded = repo.prepareForPlayback(repo.listAll().single(), File(root, "pb"))
            assertTrue(reloaded.isFourStem)

            // Mix Instruments Only (Drums + Bass + Other = 0.2 + 0.3 + 0.1 = 0.6, Vocals = 0.0)
            val wavOut = ByteArrayOutputStream()
            WavFileWriter.writeMixedPcm16Files(
                outputStream = wavOut,
                stemsWithGains = listOf(
                    reloaded.stemFiles[StemType.DRUMS]!! to 1f,
                    reloaded.stemFiles[StemType.BASS]!! to 1f,
                    reloaded.stemFiles[StemType.OTHER]!! to 1f,
                    reloaded.stemFiles[StemType.VOCALS]!! to 0f
                ),
                frameCount = 2,
                sampleRate = 44100
            )
            val wav = WavFileWriter.read16Bit(ByteArrayInputStream(wavOut.toByteArray()))
            assertEquals(4, wav.pcm.size)
            assertEquals(0.6f, wav.pcm[0], 1e-2f)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun vocalTakePersistsUpdatesSettingsReloadsAndDeletesCleanly() {
        val root = File(System.getProperty("java.io.tmpdir"), "stemsolo_vtake_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val recCacheDir = File(root, "rec_cache").apply { mkdirs() }
        val libDir = File(root, "library")

        val fakeCodec = object : StemAudioCodec {
            override val fileExtension: String = "gzpcm"
            override fun encodePcm16(pcm16File: File, sampleRate: Int, outputFile: File, onProgress: (Float) -> Unit) {
                GZIPOutputStream(outputFile.outputStream()).use { gz -> pcm16File.inputStream().use { it.copyTo(gz) } }
                onProgress(1f)
            }
            override fun decodeToPcm16(encodedFile: File, outputPcm16File: File) {
                GZIPInputStream(encodedFile.inputStream()).use { gz -> outputPcm16File.outputStream().use { gz.copyTo(it) } }
            }
        }

        try {
            val repo = TrackLibraryRepository(libDir, stemCodec = fakeCodec)
            val instFile = File(cacheDir, "inst.pcm").also { PcmFileIo.writeFloatArrayToFile(it, FloatArray(1024 * 2) { 0.2f }) }
            val voxFile = File(cacheDir, "vox.pcm").also { PcmFileIo.writeFloatArrayToFile(it, FloatArray(1024 * 2) { 0.1f }) }
            val saved = repo.save(
                SeparatedStems(
                    title = "Sing Along Song",
                    sampleRate = 44100,
                    frameCount = 1024,
                    durationMs = 23_000L,
                    instrumentalFile = instFile,
                    vocalsFile = voxFile,
                    waveformPeaks = listOf(0.4f, 0.7f),
                    engineName = "Test Engine",
                    isNeuralModel = true,
                    processingTimeMs = 1000L
                )
            )
            assertFalse(repo.listAll().single().hasVocalTake)

            // Save vocal take with Warm R&B FX
            val takeFloats = FloatArray(512 * 2) { 0.35f }
            val takeFile = File(cacheDir, "my_take.pcm").also { PcmFileIo.writeFloatArrayToFile(it, takeFloats) }
            val take = VocalTakeTrack(pcmFile = takeFile, startFrame = 256, frameCount = 512, sampleRate = 44100)
            val fx = VocalFxSettings.fromPreset(VocalFxPreset.WARM_RNB).copy(reverbMix = 0.42f, clarity = 0.85f)

            assertTrue(repo.saveVocalTake(saved.id, take, gain = 1.2f, offsetMs = -60, fxSettings = fx))
            assertTrue(repo.listAll().single().hasVocalTake)

            // Update settings without re-encoding
            val updatedFx = VocalFxSettings.fromPreset(VocalFxPreset.ARENA_LIVE).copy(mixGlueEnabled = false)
            assertTrue(repo.updateVocalTakeSettings(saved.id, gain = 0.9f, offsetMs = -40, fxSettings = updatedFx))

            // Reload and verify audio + updated metadata
            val reloaded = repo.loadVocalTakeForPlayback(saved.id, recCacheDir)
            assertNotNull(reloaded)
            assertEquals(256, reloaded!!.take.startFrame)
            assertEquals(512, reloaded.take.frameCount)
            assertEquals(0.9f, reloaded.gain, 1e-3f)
            assertEquals(-40, reloaded.offsetMs)
            assertEquals(VocalFxPreset.ARENA_LIVE, reloaded.fxSettings.preset)
            assertFalse(reloaded.fxSettings.mixGlueEnabled)
            val pcm = PcmFileIo.readFileToFloatArray(reloaded.take.pcmFile)
            assertEquals(0.35f, pcm[0], 1e-3f)

            // Delete vocal take and confirm COVER flag clears
            repo.deleteVocalTake(saved.id)
            assertFalse(repo.listAll().single().hasVocalTake)
            assertNull(repo.loadVocalTakeForPlayback(saved.id, recCacheDir))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun renameAndLibraryFiltersWorkAsExpected() {
        val root = File(System.getProperty("java.io.tmpdir"), "stemsolo_rename_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val libDir = File(root, "library")
        try {
            val repo = TrackLibraryRepository(libDir)
            val pcm = File(cacheDir, "a.pcm").also { PcmFileIo.writeFloatArrayToFile(it, floatArrayOf(0.1f, 0.1f)) }
            val saved = repo.save(
                SeparatedStems(
                    title = "messy_mp3_download_128k",
                    sampleRate = 44100,
                    frameCount = 1,
                    durationMs = 1000L,
                    instrumentalFile = pcm,
                    vocalsFile = pcm,
                    waveformPeaks = listOf(0.5f),
                    engineName = "Test",
                    isNeuralModel = false,
                    processingTimeMs = 10L
                )
            )

            // Blank rename rejected
            assertNull(repo.rename(saved.id, "   "))
            // Clean rename persists to disk
            assertEquals("Midnight Groove", repo.rename(saved.id, "  Midnight Groove  "))
            val reloaded = repo.listAll().single()
            assertEquals("Midnight Groove", reloaded.title)

            assertTrue(LibraryFilter.ALL.matches(reloaded))
            assertFalse(LibraryFilter.FOUR_STEM.matches(reloaded))
            assertFalse(LibraryFilter.COVERS.matches(reloaded))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun multiTakeSlotsPersistSwitchAndDeleteIndependently() {
        val root = File(System.getProperty("java.io.tmpdir"), "stemsolo_multitake_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val recCacheDir = File(root, "rec_cache").apply { mkdirs() }
        val libDir = File(root, "library")
        try {
            val repo = TrackLibraryRepository(libDir)
            val pcm = File(cacheDir, "stem.pcm").also { PcmFileIo.writeFloatArrayToFile(it, FloatArray(256 * 2) { 0.1f }) }
            val saved = repo.save(
                SeparatedStems(
                    title = "Multi-Take Track",
                    sampleRate = 44100,
                    frameCount = 256,
                    durationMs = 6000L,
                    instrumentalFile = pcm,
                    vocalsFile = pcm,
                    waveformPeaks = listOf(0.5f),
                    engineName = "Test",
                    isNeuralModel = true,
                    processingTimeMs = 100L
                )
            )

            val f1 = File(cacheDir, "t1.pcm").also { PcmFileIo.writeFloatArrayToFile(it, FloatArray(128 * 2) { 0.25f }) }
            val f2 = File(cacheDir, "t2.pcm").also { PcmFileIo.writeFloatArrayToFile(it, FloatArray(128 * 2) { 0.60f }) }
            val take1 = VocalTakeTrack(f1, startFrame = 0, frameCount = 128, sampleRate = 44100, id = "t1", label = "Take 1")
            val take2 = VocalTakeTrack(f2, startFrame = 64, frameCount = 128, sampleRate = 44100, id = "t2", label = "Take 2")
            val fx = VocalFxSettings.fromPreset(VocalFxPreset.STUDIO_POP).copy(deEsser = 0.72f, doubler = 0.48f)

            assertTrue(repo.saveVocalTakeSlot(saved.id, take1, gain = 1.1f, offsetMs = -70, fxSettings = fx))
            assertTrue(repo.saveVocalTakeSlot(saved.id, take2, gain = 1.1f, offsetMs = -70, fxSettings = fx))
            assertTrue(repo.listAll().single().hasVocalTake)

            // Switch active take back to Take 1 and reload
            assertTrue(repo.setActiveVocalTake(saved.id, "t1"))
            val loaded = repo.loadVocalTakesForPlayback(saved.id, recCacheDir)
            assertNotNull(loaded)
            assertEquals(2, loaded!!.takes.size)
            assertEquals("t1", loaded.activeTakeId)
            assertEquals(0.72f, loaded.fxSettings.deEsser, 1e-3f)
            assertEquals(0.48f, loaded.fxSettings.doubler, 1e-3f)

            // Delete Take 2 -> Take 1 remains intact
            val remainingActive = repo.deleteVocalTakeSlot(saved.id, "t2")
            assertEquals("t1", remainingActive)
            val afterDelete = repo.loadVocalTakesForPlayback(saved.id, recCacheDir)
            assertNotNull(afterDelete)
            assertEquals(1, afterDelete!!.takes.size)
            assertEquals("Take 1", afterDelete.takes.single().label)

            // Delete last take -> COVER badge clears
            assertNull(repo.deleteVocalTakeSlot(saved.id, "t1"))
            assertFalse(repo.listAll().single().hasVocalTake)
        } finally {
            root.deleteRecursively()
        }
    }
}
