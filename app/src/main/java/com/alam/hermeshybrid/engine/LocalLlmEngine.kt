package com.alam.hermeshybrid.engine

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Wraps MediaPipe / LiteRT LlmInference for on-device Gemma 4 E4B.
 */
class LocalLlmEngine(private val context: Context) {
    private var llmInference: LlmInference? = null
    var loadedModelPath: String? = null
        private set

    fun defaultModelDir(): File = File(context.filesDir, "models").apply {
        if (!exists()) mkdirs()
    }

    fun findAvailableModel(): File? {
        val supported = setOf("task", "litertlm", "bin", "tflite")
        return defaultModelDir().listFiles()?.firstOrNull { it.extension.lowercase() in supported }
    }

    suspend fun loadModel(modelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(modelPath)
            require(file.exists()) { "Model file not found: $modelPath" }

            llmInference?.close()
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file.absolutePath)
                .setMaxTokens(1024)
                .build()

            llmInference = LlmInference.createFromOptions(context, options)
            loadedModelPath = file.absolutePath
        }
    }

    suspend fun generate(prompt: String): String = withContext(Dispatchers.IO) {
        val engine = llmInference
            ?: return@withContext "Offline model (Gemma 4 E4B) abhi load nahi hua hai. Kripya `files/models/` mein `.task` ya `.litertlm` model rakhein."
        engine.generateResponse(prompt)
    }

    fun close() {
        llmInference?.close()
        llmInference = null
    }
}
