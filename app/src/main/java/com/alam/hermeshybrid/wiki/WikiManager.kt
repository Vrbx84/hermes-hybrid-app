package com.alam.hermeshybrid.wiki

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Connects Hermes Hybrid to either:
 * 1. A local Android Wiki folder (SAF OpenDocumentTree), OR
 * 2. A private GitHub repository (e.g. Vrbx84/Hermes-prvt) synced into offline cache.
 */
class WikiManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("hermes_wiki_prefs", Context.MODE_PRIVATE)
    private val cacheDir = File(context.filesDir, "wiki_cache").apply {
        if (!exists()) mkdirs()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    fun getLocalFolderUri(): String? = prefs.getString("local_folder_uri", null)

    fun saveLocalFolderUri(uri: Uri) {
        prefs.edit().putString("local_folder_uri", uri.toString()).apply()
    }

    fun getGitHubRepo(): String = prefs.getString("gh_repo", "Vrbx84/Hermes-prvt") ?: "Vrbx84/Hermes-prvt"
    fun getGitHubToken(): String = prefs.getString("gh_token", "") ?: ""

    fun saveGitHubConfig(repo: String, token: String) {
        prefs.edit()
            .putString("gh_repo", repo.trim())
            .putString("gh_token", token.trim())
            .apply()
    }

    fun cachedFileCount(): Int {
        return cacheDir.walkTopDown().count { it.isFile && it.extension == "md" }
    }

    /**
     * Imports core .md files from the user-picked Android SAF folder into offline wiki_cache/.
     */
    suspend fun syncFromLocalFolder(treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val root = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("Cannot access selected folder")
            var count = 0
            fun scanDir(dir: DocumentFile, relPrefix: String, depth: Int) {
                if (depth > 2 || count >= 80) return
                for (child in dir.listFiles()) {
                    if (count >= 80) break
                    val name = child.name ?: continue
                    if (name.startsWith(".")) continue
                    if (child.isDirectory) {
                        scanDir(child, "$relPrefix$name/", depth + 1)
                    } else if (child.isFile && name.endsWith(".md", ignoreCase = true)) {
                        val dest = File(cacheDir, "$relPrefix$name")
                        dest.parentFile?.mkdirs()
                        context.contentResolver.openInputStream(child.uri)?.use { input ->
                            dest.outputStream().use { output -> input.copyTo(output) }
                        }
                        count++
                    }
                }
            }
            scanDir(root, "", 0)
            count
        }
    }

    /**
     * Syncs key wiki files (index.md, hot_cache.md, handover.md, user_facts.md, projects.md, App Creator/)
     * from a public or private GitHub repo into offline wiki_cache/.
     */
    suspend fun syncFromGitHub(repo: String, token: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanRepo = repo.trim().removePrefix("https://github.com/").trim('/')
            require(cleanRepo.contains("/")) { "Repo format: owner/repo (e.g. Vrbx84/Hermes-prvt)" }

            val treeUrl = "https://api.github.com/repos/$cleanRepo/git/trees/main?recursive=1"
            val treeReq = Request.Builder()
                .url(treeUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "HermesHybridApp/1.0")
                .apply {
                    if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}")
                }
                .build()

            val treeJson = client.newCall(treeReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("GitHub error HTTP ${resp.code}: Check repo name or PAT token.")
                }
                JSONObject(resp.body?.string().orEmpty())
            }

            val tree = treeJson.optJSONArray("tree") ?: JSONArray()
            val priorityPaths = mutableListOf<String>()
            val otherMdPaths = mutableListOf<String>()

            for (i in 0 until tree.length()) {
                val item = tree.optJSONObject(i) ?: continue
                if (item.optString("type") != "blob") continue
                val path = item.optString("path")
                if (!path.endsWith(".md", ignoreCase = true)) continue
                if (path.startsWith(".")) continue

                if (path in setOf("index.md", "hot_cache.md", "handover.md", "user_facts.md", "projects.md", "SOUL.md", "USER.md") ||
                    path.startsWith("App Creator/", ignoreCase = true)
                ) {
                    priorityPaths.add(path)
                } else {
                    otherMdPaths.add(path)
                }
            }

            // Sync priority files + up to 25 additional markdown notes to stay fast on mobile
            val toDownload = (priorityPaths + otherMdPaths.take(25)).distinct()
            var count = 0
            for (path in toDownload) {
                val rawUrl = "https://api.github.com/repos/$cleanRepo/contents/$path"
                val fileReq = Request.Builder()
                    .url(rawUrl)
                    .header("Accept", "application/vnd.github.raw")
                    .header("User-Agent", "HermesHybridApp/1.0")
                    .apply {
                        if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}")
                    }
                    .build()

                client.newCall(fileReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val content = resp.body?.string().orEmpty()
                        val dest = File(cacheDir, path)
                        dest.parentFile?.mkdirs()
                        dest.writeText(content)
                        count++
                    }
                }
            }
            count
        }
    }

    /**
     * Searches synced offline wiki_cache/ for relevant snippets matching the user's query.
     */
    suspend fun searchWiki(query: String, maxChars: Int = 700): String = withContext(Dispatchers.IO) {
        val mdFiles = cacheDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            .toList()
        if (mdFiles.isEmpty()) return@withContext ""

        val terms = query.lowercase()
            .split(Regex("""\s+"""))
            .filter { it.length >= 3 }

        if (terms.isEmpty()) return@withContext ""

        val matches = mutableListOf<Pair<Int, String>>()
        for (file in mdFiles) {
            val text = runCatching { file.readText() }.getOrDefault("")
            if (text.isBlank()) continue
            val lowerText = text.lowercase()
            val score = terms.count { lowerText.contains(it) } +
                terms.count { file.name.lowercase().contains(it) } * 2
            if (score > 0) {
                val relPath = file.relativeTo(cacheDir).path
                val firstHitIdx = terms.mapNotNull { t ->
                    val idx = lowerText.indexOf(t)
                    if (idx >= 0) idx else null
                }.minOrNull() ?: 0
                val start = (firstHitIdx - 80).coerceAtLeast(0)
                val end = (start + 320).coerceAtMost(text.length)
                val excerpt = text.substring(start, end).replace("\n", " ").trim()
                matches.add(score to "[$relPath]: $excerpt")
            }
        }

        if (matches.isEmpty()) return@withContext ""
        val sb = StringBuilder()
        sb.appendLine("## Local Wiki Context")
        for ((_, line) in matches.sortedByDescending { it.first }.take(3)) {
            if (sb.length + line.length > maxChars) break
            sb.appendLine("- $line")
        }
        sb.toString().trim()
    }
}
