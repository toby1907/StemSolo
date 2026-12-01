package com.stemsolo.app.ml

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.stemsolo.app.audio.EnginePreference
import java.io.File

/**
 * Discovers all bundled `.tflite` stem models in `assets/` and user-imported models in
 * `filesDir/models/`, lets the user choose between them (preferring 4-stem models by default),
 * and constructs the appropriate on-device [StemSeparatorEngine].
 */
class ModelRepository(private val context: Context) {

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    /**
     * Lists all available `.tflite` models (imported models first, then bundled assets with
     * 4-stem models prioritized ahead of 2-stem models).
     */
    fun listAvailableModels(): List<TFLiteModelSource> {
        val result = mutableListOf<TFLiteModelSource>()

        val imported = modelsDir.listFiles { file ->
            file.isFile && file.name.endsWith(".tflite", ignoreCase = true)
        }?.sortedByDescending { it.lastModified() }.orEmpty()
        imported.forEach { result.add(TFLiteModelSource.LocalFile(it)) }

        val assets = try {
            context.assets.list("")?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val bundled = assets
            .filter { it.endsWith(".tflite", ignoreCase = true) }
            .sortedByDescending { name ->
                when {
                    name.contains("4stem", ignoreCase = true) -> 2
                    name.contains("5stem", ignoreCase = true) -> 3
                    name.contains("2stem", ignoreCase = true) -> 1
                    else -> 0
                }
            }
        bundled.forEach { result.add(TFLiteModelSource.Asset(it)) }

        return result
    }

    fun findAvailableModel(preferredName: String? = null): TFLiteModelSource? {
        val all = listAvailableModels()
        if (all.isEmpty()) return null
        if (!preferredName.isNullOrBlank()) {
            all.firstOrNull { it.displayName == preferredName }?.let { return it }
        }
        return all.first()
    }

    fun importModel(uri: Uri): TFLiteModelSource.LocalFile {
        val rawName = resolveFileName(uri)
        val safeName = if (rawName.endsWith(".tflite", ignoreCase = true)) rawName else "$rawName.tflite"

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

    fun resolveEngine(
        preference: EnginePreference,
        selectedModelName: String? = null
    ): StemSeparatorEngine {
        val model = findAvailableModel(selectedModelName)
        return when (preference) {
            EnginePreference.SPECTRAL_DSP -> SpectralVocalCancellerEngine()
            EnginePreference.TFLITE_MODEL,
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
