package com.stemsolo.app.ml

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.stemsolo.app.audio.EnginePreference
import java.io.File

/**
 * Discovers bundled `.tflite` stem models in `assets/` or user-imported models in `filesDir/models/`,
 * and constructs the appropriate on-device [StemSeparatorEngine].
 */
class ModelRepository(private val context: Context) {

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    fun findAvailableModel(): TFLiteModelSource? {
        // 1. Prefer user-imported model in internal storage
        val imported = modelsDir.listFiles { file ->
            file.isFile && file.name.endsWith(".tflite", ignoreCase = true)
        }?.maxByOrNull { it.lastModified() }
        if (imported != null) {
            return TFLiteModelSource.LocalFile(imported)
        }

        // 2. Check bundled assets folder
        val assets = try {
            context.assets.list("")?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val bundled = assets.firstOrNull { it.endsWith(".tflite", ignoreCase = true) }
        return bundled?.let { TFLiteModelSource.Asset(it) }
    }

    fun importModel(uri: Uri): TFLiteModelSource.LocalFile {
        val rawName = resolveFileName(uri)
        val safeName = if (rawName.endsWith(".tflite", ignoreCase = true)) rawName else "$rawName.tflite"

        // Replace previous imported models to avoid wasting storage
        modelsDir.listFiles()?.forEach { it.delete() }
        val destination = File(modelsDir, safeName)

        context.contentResolver.openInputStream(uri)?.use { input ->
            destination.outputStream().use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        } ?: throw IllegalStateException("Could not read selected model file.")

        if (destination.length() < 64L) {
            destination.delete()
            throw IllegalArgumentException("Selected file does not appear to be a valid .tflite model.")
        }
        return TFLiteModelSource.LocalFile(destination)
    }

    fun clearImportedModel() {
        modelsDir.listFiles()?.forEach { it.delete() }
    }

    fun resolveEngine(preference: EnginePreference): StemSeparatorEngine {
        val model = findAvailableModel()
        return when (preference) {
            EnginePreference.SPECTRAL_DSP -> SpectralVocalCancellerEngine()
            EnginePreference.TFLITE_MODEL -> {
                if (model != null) {
                    TFLiteStemSeparatorEngine(context, model)
                } else {
                    SpectralVocalCancellerEngine()
                }
            }
            EnginePreference.AUTO -> {
                if (model != null) {
                    TFLiteStemSeparatorEngine(context, model)
                } else {
                    SpectralVocalCancellerEngine()
                }
            }
        }
    }

    private fun resolveFileName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = c.getString(idx)
                    if (!name.isNullOrBlank()) return name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                }
            }
        }
        return "stem_separator.tflite"
    }
}
