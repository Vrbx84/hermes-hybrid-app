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

    private val systemPrompt =
        "You are Hermes Hybrid, Alam's helpful AI assistant. Reply concisely and naturally in Hinglish/Hindi or English as asked."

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

    private fun createFreshConversation(targetEngine: Engine): Conversation {
        return targetEngine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(systemPrompt)
            )
        )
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
                maxNumTokens = 4096,
                cacheDir = context.cacheDir.absolutePath
            )

            val newEngine = try {
                Engine(config).also {
                    it.initialize()
                    activeBackendName = if (useGpu) "GPU" else "CPU"
                }
            } catch (gpuError: Throwable) {
                if (useGpu) {
                    val cpuConfig = EngineConfig(
                        modelPath = file.absolutePath,
                        backend = Backend.CPU(),
                        maxNumTokens = 4096,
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
            conversation = createFreshConversation(newEngine)
            loadedModelPath = file.absolutePath
        }
    }

    suspend fun generate(prompt: String, isolatedTurn: Boolean = false): String = withContext(Dispatchers.IO) {
        val activeEngine = engine
            ?: return@withContext "Offline model abhi load nahi hua hai. Setup tab mein jaakar model Load ya Download karein."

        // For heavy web-search turns, use a fresh short-lived conversation so search context never overflows KV cache
        if (isolatedTurn) {
            return@withContext runCatching {
                createFreshConversation(activeEngine).use { tempConv ->
                    tempConv.sendMessage(Contents.of(prompt)).toString().trim()
                }
            }.getOrElse { err ->
                "Model inference error: ${err.message ?: "Unknown error"}"
            }
        }

        val conv = conversation ?: createFreshConversation(activeEngine).also { conversation = it }
        return@withContext try {
            conv.sendMessage(Contents.of(prompt)).toString().trim()
        } catch (err: Throwable) {
            val msg = err.message.orEmpty()
            if (msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
                msg.contains("ContextLimitReached", ignoreCase = true)
            ) {
                // Reset conversation and retry cleanly once
                runCatching { conv.close() }
                val fresh = createFreshConversation(activeEngine).also { conversation = it }
                runCatching {
                    fresh.sendMessage(Contents.of(prompt)).toString().trim()
                }.getOrElse { retryErr ->
                    "Model context reset error: ${retryErr.message ?: "Unknown error"}"
                }
            } else {
                "Model inference error: ${msg.ifBlank { "Unknown error" }}"
            }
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
