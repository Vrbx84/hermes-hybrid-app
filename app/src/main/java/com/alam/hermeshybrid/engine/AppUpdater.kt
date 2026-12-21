package com.alam.hermeshybrid.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val latestVersion: String,
    val downloadUrl: String,
    val releaseNotes: String
)

data class AppUpdateState(
    val checking: Boolean = false,
    val availableUpdate: AppUpdateInfo? = null,
    val downloading: Boolean = false,
    val progressPercent: Int = 0,
    val statusText: String = "",
    val error: String? = null
)

/**
 * Checks GitHub Releases for newer Hermes Hybrid APKs and installs them via FileProvider.
 */
class AppUpdater(private val context: Context) {
    private val _state = MutableStateFlow(AppUpdateState())
    val state: StateFlow<AppUpdateState> = _state

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun currentVersionName(): String {
        return runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
    }

    suspend fun checkForUpdate(): AppUpdateInfo? = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(checking = true, error = null, statusText = "Checking GitHub Releases...")
        val current = currentVersionName()

        val result = runCatching {
            val latestTag = fetchLatestTagViaWebRedirect()
            if (latestTag.isNotBlank()) {
                if (isNewerVersion(latestTag, current)) {
                    buildUpdateInfoFromTag(latestTag)
                } else {
                    null // Already up-to-date; do NOT hit rate-limited GitHub REST API
                }
            } else {
                fetchViaGitHubApi(current)
            }
        }

        result.fold(
            onSuccess = { info ->
                _state.value = _state.value.copy(
                    checking = false,
                    availableUpdate = info,
                    statusText = if (info != null) "Update v${info.latestVersion} available!" else "App up-to-date (v$current)"
                )
                info
            },
            onFailure = { err ->
                _state.value = _state.value.copy(
                    checking = false,
                    error = err.message ?: "Update check failed"
                )
                null
            }
        )
    }

    suspend fun downloadAndInstall(info: AppUpdateInfo) = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply {
            if (!exists()) mkdirs()
        }
        val tempApk = File(updatesDir, "HermesHybrid-update.apk.part")
        val finalApk = File(updatesDir, "HermesHybrid-update.apk")

        _state.value = _state.value.copy(
            downloading = true,
            progressPercent = 0,
            error = null,
            statusText = "Downloading v${info.latestVersion}..."
        )

        val result = runCatching {
            val req = Request.Builder()
                .url(info.downloadUrl)
                .header("User-Agent", "HermesHybridApp/1.0")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed HTTP ${resp.code}")
                val body = resp.body ?: error("Empty APK response")
                val totalBytes = body.contentLength()

                body.byteStream().use { input ->
                    tempApk.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var downloaded = 0L
                        var lastUi = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastUi > 200) {
                                lastUi = now
                                val pct = if (totalBytes > 0) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                                _state.value = _state.value.copy(
                                    progressPercent = pct,
                                    statusText = "Downloading update: $pct%"
                                )
                            }
                        }
                    }
                }
            }

            if (finalApk.exists()) finalApk.delete()
            if (!tempApk.renameTo(finalApk)) {
                tempApk.copyTo(finalApk, overwrite = true)
                tempApk.delete()
            }
            finalApk
        }

        result.fold(
            onSuccess = { apkFile ->
                withContext(Dispatchers.Main) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                        _state.value = _state.value.copy(
                            downloading = false,
                            progressPercent = 100,
                            statusText = "Settings mein 'Install unknown apps' ON karein, phir dobara Update tap karein."
                        )
                        val permIntent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}")
                        ).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(permIntent)
                        return@withContext
                    }

                    _state.value = _state.value.copy(
                        downloading = false,
                        progressPercent = 100,
                        statusText = "Installer khul raha hai (v${info.latestVersion})..."
                    )
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        apkFile
                    )
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(intent)
                }
            },
            onFailure = { err ->
                tempApk.delete()
                _state.value = _state.value.copy(
                    downloading = false,
                    error = err.message ?: "APK download failed"
                )
            }
        )
    }

    private fun fetchLatestTagViaWebRedirect(): String {
        // Public web redirect avoids GitHub REST API 403 rate limits on shared mobile IPs.
        val noRedirectClient = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        return runCatching {
            val req = Request.Builder()
                .url("https://github.com/Vrbx84/hermes-hybrid-app/releases/latest")
                .head()
                .header("User-Agent", "HermesHybridApp/1.0")
                .build()
            noRedirectClient.newCall(req).execute().use { resp ->
                val location = resp.header("Location").orEmpty()
                if (location.contains("/releases/tag/")) {
                    location.substringAfterLast("/releases/tag/").removePrefix("v").trim()
                } else {
                    ""
                }
            }
        }.getOrDefault("")
    }

    private fun buildUpdateInfoFromTag(tag: String): AppUpdateInfo {
        val apkName = runCatching {
            val req = Request.Builder()
                .url("https://github.com/Vrbx84/hermes-hybrid-app/releases/expanded_assets/v$tag")
                .header("User-Agent", "HermesHybridApp/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val html = resp.body?.string().orEmpty()
                Regex("""HermesHybrid-v[0-9.]+(?:-debug)?\.apk""").find(html)?.value.orEmpty()
            }
        }.getOrDefault("").ifBlank { "HermesHybrid-v$tag.apk" }

        val apkUrl = "https://github.com/Vrbx84/hermes-hybrid-app/releases/download/v$tag/$apkName"
        return AppUpdateInfo(
            latestVersion = tag,
            downloadUrl = apkUrl,
            releaseNotes = "Latest signed release v$tag"
        )
    }

    private fun fetchViaGitHubApi(current: String): AppUpdateInfo? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/Vrbx84/hermes-hybrid-app/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "HermesHybridApp/1.0")
            .build()

        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("GitHub API HTTP ${resp.code}")
            val json = JSONObject(resp.body?.string().orEmpty())
            val tag = json.optString("tag_name").removePrefix("v").trim()
            val notes = json.optString("body").trim()
            val assets = json.optJSONArray("assets")
            var apkUrl = ""
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url")
                        break
                    }
                }
            }
            if (tag.isNotBlank() && apkUrl.isNotBlank() && isNewerVersion(tag, current)) {
                AppUpdateInfo(latestVersion = tag, downloadUrl = apkUrl, releaseNotes = notes)
            } else {
                null
            }
        }
    }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val lParts = local.split(".").map { it.toIntOrNull() ?: 0 }
        val len = maxOf(rParts.size, lParts.size)
        for (i in 0 until len) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }
}
