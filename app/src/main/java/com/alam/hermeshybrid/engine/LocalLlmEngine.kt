package com.alam.hermeshybrid.engine

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Wraps Google LiteRT-LM Engine for on-device Gemma 4 E4B (.litertlm) inference with live streaming.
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
                systemInstruction = Contents.of(systemPrompt),
                thinkingConfig = ThinkingConfig(enableThinking = false)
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
            conversation = createFreshConversation(newEngine)
            loadedModelPath = file.absolutePath
        }
    }

    suspend fun generateStream(
        prompt: String,
        isolatedTurn: Boolean = false,
        onPartialUpdate: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        val activeEngine = engine
            ?: return@withContext "Offline model abhi load nahi hua hai. Setup tab mein jaakar model Load ya Download karein."

        if (isolatedTurn) {
            val tempConv = createFreshConversation(activeEngine)
            return@withContext try {
                streamOnce(tempConv, prompt, onPartialUpdate)
            } finally {
                runCatching { tempConv.close() }
            }
        }

        val conv = conversation ?: createFreshConversation(activeEngine).also { conversation = it }
        val firstAttempt = streamOnce(conv, prompt, onPartialUpdate)
        if (firstAttempt.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
            firstAttempt.contains("ContextLimitReached", ignoreCase = true)
        ) {
            runCatching { conv.close() }
            val fresh = createFreshConversation(activeEngine).also { conversation = it }
            return@withContext streamOnce(fresh, prompt, onPartialUpdate)
        }
        firstAttempt
    }

    private suspend fun streamOnce(
        conv: Conversation,
        prompt: String,
        onPartialUpdate: (String) -> Unit
    ): String {
        val result = withTimeoutOrNull(90_000L) {
            suspendCancellableCoroutine<String> { cont ->
                val acc = StringBuilder()
                val callback = object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val chunk = message.toString()
                        if (chunk.isNotEmpty()) {
                            acc.append(chunk)
                            onPartialUpdate(acc.toString())
                        }
                    }

                    override fun onDone() {
                        if (cont.isActive) {
                            val finalText = acc.toString().trim()
                            cont.resume(finalText.ifBlank { "Model ne koi output nahi diya. Dobara try karein." })
                        }
                    }

                    override fun onError(throwable: Throwable) {
                        if (cont.isActive) {
                            val partial = acc.toString().trim()
                            if (partial.isNotEmpty()) {
                                cont.resume(partial)
                            } else {
                                cont.resume("Model error: ${throwable.message ?: "Unknown error"}")
                            }
                        }
                    }
                }

                try {
                    conv.sendMessageStream(
                        contents = Contents.of(prompt),
                        callback = callback,
                        maxOutputToken = 512,
                        thinkingConfig = ThinkingConfig(enableThinking = false)
                    )
                } catch (err: Throwable) {
                    if (cont.isActive) {
                        cont.resume("Model error: ${err.message ?: "Unknown error"}")
                    }
                }
            }
        }
        return result ?: "Response timeout (90s) — CPU slow chal raha hai, Setup mein GPU try karein ya chhota sawal poochein."
    }

    fun close() {
        runCatching { conversation?.close() }
        runCatching { engine?.close() }
        conversation = null
        engine = null
        loadedModelPath = null
    }
}
