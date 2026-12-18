package com.alam.hermeshybrid.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class DownloadState(
    val isDownloading: Boolean = false,
    val progressPercent: Int = 0,
    val downloadedMb: Long = 0,
    val totalMb: Long = 0,
    val statusText: String = "",
    val error: String? = null
)

/**
 * Streams large LiteRT / Gemma model files directly into files/models/ with live progress.
 */
class ModelDownloader {
    private val _state = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = _state

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Volatile
    private var cancelRequested = false

    fun cancel() {
        cancelRequested = true
    }

    suspend fun downloadModel(
        url: String,
        destDir: File,
        fileName: String,
        bearerToken: String? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelRequested = false
        if (!destDir.exists()) destDir.mkdirs()

        val tempFile = File(destDir, "$fileName.part")
        val finalFile = File(destDir, fileName)

        _state.value = DownloadState(
            isDownloading = true,
            statusText = "Connecting to server..."
        )

        runCatching {
            val reqBuilder = Request.Builder()
                .url(url.trim())
                .header("User-Agent", "HermesHybridApp/1.0")
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer ${bearerToken.trim()}")
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    val code = response.code
                    val msg = if (code == 401 || code == 403) {
                        "Auth required (HTTP $code). HuggingFace token daalein."
                    } else {
                        "Download failed (HTTP $code)"
                    }
                    error(msg)
                }

                val body = response.body ?: error("Empty response body")
                val totalBytes = body.contentLength()
                val totalMb = if (totalBytes > 0) totalBytes / (1024L * 1024L) else 0L

                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var downloadedBytes = 0L
                        var lastUiUpdate = 0L

                        while (isActive && !cancelRequested) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read

                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate > 250) {
                                lastUiUpdate = now
                                val dlMb = downloadedBytes / (1024L * 1024L)
                                val pct = if (totalBytes > 0) {
                                    ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else 0
                                _state.value = DownloadState(
                                    isDownloading = true,
                                    progressPercent = pct,
                                    downloadedMb = dlMb,
                                    totalMb = totalMb,
                                    statusText = if (totalMb > 0) "Downloading $dlMb / $totalMb MB ($pct%)" else "Downloaded $dlMb MB..."
                                )
                            }
                        }
                    }
                }

                if (cancelRequested) {
                    tempFile.delete()
                    error("Download cancelled")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }

                _state.value = DownloadState(
                    isDownloading = false,
                    progressPercent = 100,
                    statusText = "Downloaded ${finalFile.name}"
                )
                finalFile
            }
        }.onFailure { err ->
            tempFile.delete()
            _state.value = DownloadState(
                isDownloading = false,
                error = err.message ?: "Download error"
            )
        }
    }
}
