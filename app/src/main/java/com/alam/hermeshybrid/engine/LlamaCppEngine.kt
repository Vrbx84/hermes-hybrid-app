package com.alam.hermeshybrid.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * JNI wrapper around llama.cpp for on-device GGUF inference (Dolphin, Qwen, Llama, etc.).
 */
class LlamaCppEngine {
    interface TokenCallback {
        fun onToken(piece: String)
    }

    private var nativeHandle: Long = 0L

    companion object {
        init {
            System.loadLibrary("hermes_llama")
        }
    }

    private external fun nativeLoadModel(path: String, nCtx: Int, nThreads: Int): Long
    private external fun nativeGenerateStream(handle: Long, prompt: String, maxTokens: Int, callback: TokenCallback): String
    private external fun nativeCancel(handle: Long)
    private external fun nativeFreeModel(handle: Long)

    suspend fun loadModel(path: String, nCtx: Int = 2048): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            close()
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
            val handle = nativeLoadModel(path, nCtx, threads)
            require(handle != 0L) { "Failed to load GGUF model: $path" }
            nativeHandle = handle
        }
    }

    suspend fun generateStream(
        prompt: String,
        maxTokens: Int = 512,
        onPartialUpdate: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val handle = nativeHandle
        if (handle == 0L) return@withContext "Model error: GGUF model not loaded."
        val acc = StringBuilder()
        val wrappedPrompt = "<|im_start|>user\n$prompt<|im_end|>\n<|im_start|>assistant\n"
        val res = nativeGenerateStream(
            handle = handle,
            prompt = wrappedPrompt,
            maxTokens = maxTokens,
            callback = object : TokenCallback {
                override fun onToken(piece: String) {
                    acc.append(piece)
                    onPartialUpdate(acc.toString())
                }
            }
        )
        res.trim().ifBlank { acc.toString().trim() }
    }

    fun stopGeneration() {
        val handle = nativeHandle
        if (handle != 0L) nativeCancel(handle)
    }

    fun close() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeFreeModel(handle)
            nativeHandle = 0L
        }
    }
}
