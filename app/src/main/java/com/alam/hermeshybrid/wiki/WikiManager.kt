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

    private val corePriorityFileNames = listOf(
        "handover.md", "user_facts.md", "USER.md", "SOUL.md", "projects.md",
        "hot_cache.md", "index.md", "AGENTS.md", "GEMINI.md", "MEMORY.md",
        "mere_notes.md", "research_notes.md"
    )

    private val corePriorityFolders = setOf(
        "app creator", "sops", "reports", "setup", "proposals", "watchers"
    )

    fun getLocalFolderUri(): String? = prefs.getString("local_folder_uri", null)
    fun getLocalFolderName(): String = prefs.getString("local_folder_name", "Wiki") ?: "Wiki"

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
     * Imports .md files from the user-picked Android SAF folder into offline wiki_cache/,
     * prioritizing root core files & App Creator/ first so large sub-folders never crowd them out.
     */
    suspend fun syncFromLocalFolder(treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val root = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("Cannot access selected folder")
            val folderName = root.name?.takeIf { it.isNotBlank() } ?: "Wiki"
            prefs.edit().putString("local_folder_name", folderName).apply()

            val rootChildren = root.listFiles()
            if (rootChildren.isNotEmpty()) {
                cacheDir.deleteRecursively()
                cacheDir.mkdirs()
            }

            var count = 0
            fun copyDocFile(doc: DocumentFile, relPath: String): Boolean {
                val dest = File(cacheDir, relPath)
                dest.parentFile?.mkdirs()
                return runCatching {
                    context.contentResolver.openInputStream(doc.uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    true
                }.getOrDefault(false)
            }

            fun scanSubDir(dir: DocumentFile, relPrefix: String, depth: Int, maxTotal: Int) {
                if (depth > 3 || count >= maxTotal) return
                val children = dir.listFiles()
                for (child in children) {
                    if (count >= maxTotal) break
                    val name = child.name ?: continue
                    if (name.startsWith(".")) continue
                    if (child.isFile && name.endsWith(".md", ignoreCase = true)) {
                        if (copyDocFile(child, "$relPrefix$name")) count++
                    }
                }
                for (child in children) {
                    if (count >= maxTotal) break
                    val name = child.name ?: continue
                    if (name.startsWith(".")) continue
                    if (child.isDirectory) {
                        scanSubDir(child, "$relPrefix$name/", depth + 1, maxTotal)
                    }
                }
            }

            // Pass 1: Copy ALL root .md files first (handover.md, index.md, hot_cache.md, USER.md, etc.)
            for (child in rootChildren) {
                val name = child.name ?: continue
                if (name.startsWith(".")) continue
                if (child.isFile && name.endsWith(".md", ignoreCase = true)) {
                    if (copyDocFile(child, name)) count++
                }
            }

            // Pass 2: Copy priority folders (App Creator/, sops/, reports/, setup/, etc.)
            for (child in rootChildren) {
                val name = child.name ?: continue
                if (child.isDirectory && name.lowercase() in corePriorityFolders) {
                    scanSubDir(child, "$name/", 1, maxTotal = 160)
                }
            }

            // Pass 3: Copy remaining folders up to 240 files total
            for (child in rootChildren) {
                if (count >= 240) break
                val name = child.name ?: continue
                if (name.startsWith(".")) continue
                if (child.isDirectory && name.lowercase() !in corePriorityFolders) {
                    scanSubDir(child, "$name/", 1, maxTotal = 240)
                }
            }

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
     * Builds a rich overview from synced core Wiki files (handover, user_facts, projects, App Creator, index)
     * when the user asks "wiki read karo" or "HermesWIKI folder read karo".
     */
    suspend fun getWikiOverview(maxChars: Int = 1850): String = withContext(Dispatchers.IO) {
        val mdFiles = cacheDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            .toList()
        if (mdFiles.isEmpty()) return@withContext ""

        val folderName = getLocalFolderName()
        val folders = mdFiles.mapNotNull {
            val rel = it.relativeTo(cacheDir).path
            if (rel.contains('/')) rel.substringBefore('/') else null
        }.distinct().sorted().take(12)

        val sb = StringBuilder()
        sb.appendLine("## Connected Wiki Overview (Folder: $folderName, ${mdFiles.size} notes synced)")
        if (folders.isNotEmpty()) {
            sb.appendLine("Folders: ${folders.joinToString(", ")}")
        }

        val overviewOrder = listOf(
            "handover.md",
            "App Creator/HermesHybridApp/hermes_hybrid_app.md",
            "App Creator/README.md",
            "projects.md",
            "user_facts.md",
            "USER.md",
            "hot_cache.md",
            "index.md"
        )

        for (relPath in overviewOrder) {
            if (sb.length >= maxChars - 120) break
            val file = File(cacheDir, relPath)
            if (!file.exists()) continue
            val text = runCatching { file.readText() }.getOrDefault("").trim()
            if (text.isBlank()) continue

            val compact = text.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() && it != "---" }
                .take(12)
                .joinToString(" | ")
            val budget = (maxChars - sb.length - 30).coerceAtMost(420)
            if (budget > 80) {
                sb.appendLine("### $relPath")
                sb.appendLine(compact.take(budget))
            }
        }

        // Fallback if none of the standard filenames existed
        if (sb.lines().size <= 3) {
            for (file in mdFiles.take(5)) {
                if (sb.length >= maxChars - 100) break
                val rel = file.relativeTo(cacheDir).path
                val excerpt = runCatching { file.readText() }.getOrDefault("")
                    .replace(Regex("\\s+"), " ").trim().take(280)
                if (excerpt.isNotBlank()) sb.appendLine("- [$rel]: $excerpt")
            }
        }

        sb.toString().trim()
    }

    /**
     * Searches synced offline wiki_cache/ for relevant snippets matching the user's query.
     */
    suspend fun searchWiki(query: String, maxChars: Int = 700): String = withContext(Dispatchers.IO) {
        val mdFiles = cacheDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            .toList()
        if (mdFiles.isEmpty()) return@withContext ""

        val lower = query.lowercase()
        val stopWords = setOf(
            "wiki", "read", "karo", "kar", "lo", "folder", "name", "ka", "ki", "ke",
            "hai", "hain", "usi", "ko", "sab", "everything", "all", "mera", "mere",
            "file", "note", "notes", "imported", "import", "kiya", "hu", "hoon", "batao",
            "dikhao", "padho", "summarize", "summary", "please", "is", "app", "me", "mein",
            "hermeswiki", "hermes", "and", "the", "for", "from"
        )

        val terms = lower
            .replace(Regex("""[^\p{L}\p{N}\s_-]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 && it !in stopWords }

        // If the user asked to read/summarize the wiki/folder in general, return the rich overview!
        if (terms.isEmpty() || lower.contains("everything") || lower.contains("sab read") ||
            lower.contains("wiki read") || lower.contains("read wiki") || lower.contains("hermeswiki")
        ) {
            return@withContext getWikiOverview(maxChars = maxOf(maxChars, 1750))
        }

        val matches = mutableListOf<Pair<Int, String>>()
        for (file in mdFiles) {
            val text = runCatching { file.readText() }.getOrDefault("")
            if (text.isBlank()) continue
            val lowerText = text.lowercase()
            val relPath = file.relativeTo(cacheDir).path
            val coreBoost = if (file.name in corePriorityFileNames || relPath.startsWith("App Creator/")) 2 else 0
            val hitScore = terms.count { lowerText.contains(it) } +
                terms.count { relPath.lowercase().contains(it) } * 3
            if (hitScore > 0) {
                val firstHitIdx = terms.mapNotNull { t ->
                    val idx = lowerText.indexOf(t)
                    if (idx >= 0) idx else null
                }.minOrNull() ?: 0
                val start = (firstHitIdx - 80).coerceAtLeast(0)
                val end = (start + 360).coerceAtMost(text.length)
                val excerpt = text.substring(start, end).replace("\n", " ").trim()
                matches.add((hitScore + coreBoost) to "[$relPath]: $excerpt")
            }
        }

        if (matches.isEmpty()) {
            return@withContext getWikiOverview(maxChars = maxOf(maxChars, 1400))
        }
        val sb = StringBuilder()
        sb.appendLine("## Local Wiki Context")
        for ((_, line) in matches.sortedByDescending { it.first }.take(4)) {
            if (sb.length + line.length > maxChars) break
            sb.appendLine("- $line")
        }
        sb.toString().trim()
    }
}
