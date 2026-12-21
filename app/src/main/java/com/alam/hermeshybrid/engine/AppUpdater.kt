package com.alam.hermeshybrid.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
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
 * Checks GitHub Releases for newer Hermes Hybrid APKs and opens the release page in the browser.
 * In-app APK installation (REQUEST_INSTALL_PACKAGES) is intentionally removed to reduce Play Protect warnings;
 * external updates install in-place cleanly as long as the package ID and release keystore stay the same.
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

    suspend fun downloadAndInstall(info: AppUpdateInfo) = withContext(Dispatchers.Main) {
        val releaseUrl = "https://github.com/Vrbx84/hermes-hybrid-app/releases/tag/v${info.latestVersion}"
        val targetUrl = info.downloadUrl.ifBlank { releaseUrl }

        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onSuccess {
            _state.value = _state.value.copy(
                downloading = false,
                progressPercent = 100,
                error = null,
                statusText = "Browser mein v${info.latestVersion} open ho gaya hai. Download karke in-place update karein."
            )
        }.onFailure { err ->
            _state.value = _state.value.copy(
                downloading = false,
                error = err.message ?: "Browser open nahi ho saka"
            )
        }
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
