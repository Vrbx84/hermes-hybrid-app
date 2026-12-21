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
 * Wraps Google LiteRT-LM Engine for on-device Gemma 4 E4B (.litertlm) inference with live streaming & instant Stop.
 */
class LocalLlmEngine(private val context: Context) {
    private var engine: Engine? = null
    private var llamaCpp: LlamaCppEngine? = null
    private var isGgufActive: Boolean = false

    @Volatile
    private var activeConversation: Conversation? = null

    @Volatile
    private var stopRequested: Boolean = false

    var loadedModelPath: String? = null
        private set
    var activeBackendName: String = "CPU"
        private set

    @Volatile
    var userName: String = ""
    @Volatile
    var preferredLanguage: String = "Auto"

    private fun buildSystemPrompt(): String {
        val nameLine = if (userName.isNotBlank()) "The user's name is ${userName.trim()}. " else ""
        val langLine = when (preferredLanguage) {
            "English" -> "Reply concisely in clear English."
            "Hindi" -> "Reply concisely in clear Hindi (Devanagari script)."
            "Hinglish" -> "Reply concisely in natural Hinglish."
            else -> "Reply concisely in the same language the user uses (English, Hindi, or Hinglish)."
        }
        return "You are Hermes Hybrid, a direct, honest, and helpful AI assistant. $nameLine$langLine When Live Web Context is provided, list exact facts, trends, or headlines directly instead of giving generic advice."
    }

    fun defaultModelDir(): File = File(context.filesDir, "models").apply {
        if (!exists()) mkdirs()
    }

    fun listDownloadedModels(): List<File> {
        val supported = setOf("litertlm", "task", "bin", "tflite", "gguf")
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
                systemInstruction = Contents.of(buildSystemPrompt()),
                thinkingConfig = ThinkingConfig(enableThinking = false)
            )
        )
    }

    fun stopGeneration() {
        stopRequested = true
        if (isGgufActive) {
            llamaCpp?.stopGeneration()
        } else {
            runCatching { activeConversation?.cancelProcess() }
        }
    }

    suspend fun loadModel(modelPath: String, useGpu: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(modelPath)
            require(file.exists()) { "Model file not found: $modelPath" }

            close()

            if (file.extension.equals("gguf", ignoreCase = true)) {
                val gguf = LlamaCppEngine()
                gguf.loadModel(file.absolutePath, nCtx = 2048).getOrThrow()
                llamaCpp = gguf
                isGgufActive = true
                activeBackendName = "CPU (GGUF)"
                loadedModelPath = file.absolutePath
                return@runCatching
            }

            isGgufActive = false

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
            loadedModelPath = file.absolutePath
        }
    }

    suspend fun generateStream(
        prompt: String,
        onPartialUpdate: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        if (isGgufActive) {
            val gguf = llamaCpp
                ?: return@withContext "Offline GGUF model abhi load nahi hua hai."
            stopRequested = false
            return@withContext gguf.generateStream(prompt, maxTokens = 512, onPartialUpdate = onPartialUpdate)
        }

        val activeEngine = engine
            ?: return@withContext "Offline model abhi load nahi hua hai. Setup tab mein jaakar model Load ya Download karein."

        stopRequested = false
        val conv = createFreshConversation(activeEngine)
        activeConversation = conv
        try {
            streamOnce(conv, prompt, onPartialUpdate)
        } finally {
            if (activeConversation === conv) activeConversation = null
            runCatching { conv.close() }
        }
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
                        if (stopRequested) return
                        val chunk = message.toString()
                        if (chunk.isNotEmpty()) {
                            acc.append(chunk)
                            onPartialUpdate(acc.toString())
                        }
                    }

                    override fun onDone() {
                        if (cont.isActive) {
                            val partial = acc.toString().trim()
                            val finalText = when {
                                stopRequested && partial.isNotEmpty() -> "$partial\n\n*(Stopped)*"
                                stopRequested -> "*(Stopped)*"
                                partial.isNotEmpty() -> partial
                                else -> "Model ne koi output nahi diya. Dobara try karein."
                            }
                            cont.resume(finalText)
                        }
                    }

                    override fun onError(throwable: Throwable) {
                        if (cont.isActive) {
                            val partial = acc.toString().trim()
                            if (stopRequested) {
                                cont.resume(if (partial.isNotEmpty()) "$partial\n\n*(Stopped)*" else "*(Stopped)*")
                            } else if (partial.isNotEmpty()) {
                                cont.resume(partial)
                            } else {
                                cont.resume("Model error: ${throwable.message ?: "Unknown error"}")
                            }
                        }
                    }
                }

                cont.invokeOnCancellation {
                    stopRequested = true
                    runCatching { conv.cancelProcess() }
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
        stopGeneration()
        runCatching { llamaCpp?.close() }
        runCatching { activeConversation?.close() }
        runCatching { engine?.close() }
        llamaCpp = null
        isGgufActive = false
        activeConversation = null
        engine = null
        loadedModelPath = null
    }
}
