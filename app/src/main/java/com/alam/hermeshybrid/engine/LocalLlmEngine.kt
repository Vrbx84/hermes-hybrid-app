package com.alam.hermeshybrid.engine

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Wraps Google LiteRT-LM Engine for on-device Gemma 4 E4B (.litertlm) inference.
 */
class LocalLlmEngine(private val context: Context) {
    private var engine: Engine? = null
    private var conversation: Conversation? = null

    var loadedModelPath: String? = null
        private set
    var activeBackendName: String = "CPU"
        private set

    fun defaultModelDir(): File = File(context.filesDir, "models").apply {
        if (!exists()) mkdirs()
    }

    fun listDownloadedModels(): List<File> {
        val supported = setOf("litertlm", "task", "bin", "tflite")
        return defaultModelDir().listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in supported && it.length() > 1024L }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun findAvailableModel(): File? {
        val models = listDownloadedModels()
        return models.firstOrNull { it.extension.equals("litertlm", ignoreCase = true) }
            ?: models.firstOrNull()
    }

    suspend fun loadModel(modelPath: String, useGpu: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(modelPath)
            require(file.exists()) { "Model file not found: $modelPath" }

            close()

            val preferredBackend = if (useGpu) Backend.GPU() else Backend.CPU()
            val config = EngineConfig(
                modelPath = file.absolutePath,
                backend = preferredBackend,
                maxNumTokens = 2048,
                cacheDir = context.cacheDir.absolutePath
            )

            val newEngine = try {
                Engine(config).also {
                    it.initialize()
                    activeBackendName = if (useGpu) "GPU" else "CPU"
                }
            } catch (gpuError: Throwable) {
                if (useGpu) {
                    // Fallback to CPU if GPU backend fails on this device
                    val cpuConfig = EngineConfig(
                        modelPath = file.absolutePath,
                        backend = Backend.CPU(),
                        maxNumTokens = 2048,
                        cacheDir = context.cacheDir.absolutePath
                    )
                    Engine(cpuConfig).also {
                        it.initialize()
                        activeBackendName = "CPU (Fallback)"
                    }
                } else {
                    throw gpuError
                }
            }

            engine = newEngine
            conversation = newEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are Hermes Hybrid, a helpful offline/online AI assistant for Alam. Reply clearly and concisely in Hindi/Hinglish or English as asked."
                    )
                )
            )
            loadedModelPath = file.absolutePath
        }
    }

    suspend fun generate(prompt: String): String = withContext(Dispatchers.IO) {
        val conv = conversation
            ?: return@withContext "Offline model abhi load nahi hua hai. Setup tab mein jaakar model Load ya Download karein."
        runCatching {
            conv.sendMessage(Contents.of(prompt)).toString().trim()
        }.getOrElse { err ->
            "Model inference error: ${err.message ?: "Unknown error"}"
        }
    }

    fun close() {
        runCatching { conversation?.close() }
        runCatching { engine?.close() }
        conversation = null
        engine = null
        loadedModelPath = null
    }
}
