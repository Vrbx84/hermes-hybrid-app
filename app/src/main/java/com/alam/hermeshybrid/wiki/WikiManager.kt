package com.alam.hermeshybrid.wiki

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Connects Hermes Hybrid to either:
 * 1. A local Android Wiki folder (SAF OpenDocumentTree), OR
 * 2. A public or private GitHub repository (e.g. owner/repo) synced into offline cache.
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
        "family_trees", "voter_lists", "vaad", "app creator", "sops", "reports", "setup", "proposals", "watchers"
    )

    private val ignoredFolders = setOf(
        "gemini-scribe", "_metadata", "metadata", "_templates", "instantusername-clone"
    )

    fun getLocalFolderUri(): String? = prefs.getString("local_folder_uri", null)
    fun getLocalFolderName(): String = prefs.getString("local_folder_name", "Wiki") ?: "Wiki"

    fun saveLocalFolderUri(uri: Uri) {
        prefs.edit().putString("local_folder_uri", uri.toString()).apply()
    }

    fun getGitHubRepo(): String = prefs.getString("gh_repo", "") ?: ""

    fun getGitHubToken(): String {
        val encrypted = prefs.getString("gh_token_enc", null)
        if (!encrypted.isNullOrBlank()) {
            return decryptToken(encrypted)
        }
        // Seamless one-time migration from legacy plain-text gh_token
        val legacyPlain = prefs.getString("gh_token", "") ?: ""
        if (legacyPlain.isNotBlank()) {
            val enc = encryptToken(legacyPlain)
            if (enc != null) {
                prefs.edit()
                    .putString("gh_token_enc", enc)
                    .remove("gh_token")
                    .apply()
            }
        }
        return legacyPlain
    }

    fun saveGitHubConfig(repo: String, token: String) {
        val trimmedToken = token.trim()
        val editor = prefs.edit()
            .putString("gh_repo", repo.trim())
            .remove("gh_token")
        if (trimmedToken.isBlank()) {
            editor.remove("gh_token_enc")
        } else {
            val enc = encryptToken(trimmedToken)
            if (enc != null) {
                editor.putString("gh_token_enc", enc)
            } else {
                editor.putString("gh_token", trimmedToken)
            }
        }
        editor.apply()
    }

    private fun getOrCreateTokenKey(): SecretKey {
        val alias = "hermes_github_token_key"
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encryptToken(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateTokenKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptToken(encoded: String): String = runCatching {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size <= 12) return@runCatching ""
        val iv = combined.copyOfRange(0, 12)
        val ciphertext = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateTokenKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrDefault("")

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
                // Process smaller/summary subfolders before massive 'gata' folder
                val sortedDirs = children.filter { it.isDirectory && !(it.name ?: "").startsWith(".") }
                    .sortedBy { if ((it.name ?: "").equals("gata", ignoreCase = true)) 1 else 0 }
                for (child in sortedDirs) {
                    if (count >= maxTotal) break
                    val name = child.name ?: continue
                    if (name.lowercase() in ignoredFolders) continue
                    scanSubDir(child, "$relPrefix$name/", depth + 1, maxTotal)
                }
            }

            // Pass 1: Copy ALL root .md files first (handover.md, index.md, hot_cache.md, village_directory.md, etc.)
            for (child in rootChildren) {
                val name = child.name ?: continue
                if (name.startsWith(".")) continue
                if (child.isFile && name.endsWith(".md", ignoreCase = true)) {
                    if (copyDocFile(child, name)) count++
                }
            }

            // Pass 2: Copy priority folders (family_trees/, voter_lists/, vaad/, App Creator/, sops/, etc.)
            for (child in rootChildren) {
                val name = child.name ?: continue
                if (child.isDirectory && name.lowercase() in corePriorityFolders) {
                    scanSubDir(child, "$name/", 1, maxTotal = 500)
                }
            }

            // Pass 3: Copy land_records/ (top files & batches before gata/) + remaining folders up to 1200 files
            val remainingDirs = rootChildren.filter {
                val name = (it.name ?: "").lowercase()
                it.isDirectory && !name.startsWith(".") && name !in corePriorityFolders && name !in ignoredFolders
            }.sortedBy { if ((it.name ?: "").equals("land_records", ignoreCase = true)) 0 else 1 }

            for (child in remainingDirs) {
                if (count >= 1200) break
                val name = child.name ?: continue
                scanSubDir(child, "$name/", 1, maxTotal = 1200)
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
            require(cleanRepo.contains("/")) { "Repo format: owner/repo (e.g. username/my-notes)" }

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

                if (path in setOf("index.md", "hot_cache.md", "handover.md", "user_facts.md", "projects.md", "SOUL.md", "USER.md", "village_directory.md", "erollgen-draft-roll-hin-54-wi.md") ||
                    path.startsWith("App Creator/", ignoreCase = true) ||
                    path.startsWith("family_trees/", ignoreCase = true) ||
                    path.startsWith("voter_lists/", ignoreCase = true) ||
                    path.startsWith("vaad/", ignoreCase = true) ||
                    path.startsWith("land_records/batches/", ignoreCase = true) ||
                    (path.startsWith("land_records/", ignoreCase = true) && !path.startsWith("land_records/gata/", ignoreCase = true))
                ) {
                    priorityPaths.add(path)
                } else {
                    otherMdPaths.add(path)
                }
            }

            // Sync priority files + up to 50 additional markdown notes
            val toDownload = (priorityPaths.take(200) + otherMdPaths.take(50)).distinct()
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

    private val metaLogFiles = setOf(
        "handover.md", "log.md", "index.md", "hot_cache.md", "agents.md",
        "gemini.md", "soul.md", "user.md", "memory.md", "session_checkpoints.md",
        "processed_manifest.md", "skills-archive-status.md", "hermes-skills-installed.md"
    )

    fun isGeneralOverviewQuery(query: String): Boolean {
        val lower = query.lowercase()
        val rawTerms = extractCleanTerms(lower)
        return rawTerms.isEmpty() || lower.contains("everything") || lower.contains("sab read") ||
            lower.contains("wiki read") || lower.contains("read wiki") || lower.contains("hermeswiki")
    }

    private fun extractCleanTerms(lower: String): List<String> {
        val stopWords = setOf(
            "wiki", "read", "karo", "kar", "lo", "folder", "name", "naam", "ka", "ki", "ke",
            "hai", "hain", "usi", "ko", "sab", "everything", "all", "mera", "mere",
            "file", "note", "notes", "imported", "import", "kiya", "hu", "hoon", "batao",
            "dikhao", "padho", "summarize", "summary", "please", "is", "app", "me", "mein",
            "hermeswiki", "hermes", "and", "the", "for", "from", "search", "karna", "ye",
            "nahi", "isi", "usme", "isme", "dekho", "dhundho", "dhoondho", "khojo", "find",
            "check", "village", "gaon", "deep", "record", "records", "entry", "entries",
            "detail", "details", "bhi", "inme", "inke", "iske", "pita", "father", "voter",
            "number", "epic", "mil", "jayega", "milega", "de", "do", "chahiye"
        )
        return lower
            .replace(Regex("""[^\p{L}\p{M}\p{N}\s_-]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 && it !in stopWords }
    }

    /**
     * Instant zero-LLM grep-style exact search across synced Wiki data files
     * (skips handover/log/App Creator meta-chatter so real family_trees/voter_lists/land_records always surface).
     */
    suspend fun searchExactRecords(query: String, expandContext: Boolean = false): String = withContext(Dispatchers.IO) {
        val mdFiles = cacheDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            .toList()
        if (mdFiles.isEmpty()) {
            return@withContext "Abhi koi Wiki folder sync nahi hai. Setup tab mein 'Connect Phone Wiki Folder' tap karein."
        }

        val lower = query.lowercase()
        val rawTerms = extractCleanTerms(lower)
        if (rawTerms.isEmpty()) {
            return@withContext getWikiOverview(maxChars = 2000)
        }

        val wantsMeta = listOf("handover", "log", "index", "app creator", "hybrid", "proposal", "report", "sop")
            .any { lower.contains(it) }

        val candidateFiles = mdFiles.filter { file ->
            if (wantsMeta) true
            else {
                val rel = file.relativeTo(cacheDir).path.lowercase()
                val fname = file.name.lowercase()
                fname !in metaLogFiles && !rel.startsWith("app creator/") &&
                    !rel.startsWith("proposals/") && !rel.startsWith("reports/") && !rel.startsWith("setup/")
            }
        }

        val expandedTerms = expandBilingualTerms(rawTerms)
        val phraseCandidates = buildPhraseCandidates(rawTerms)
        val latinSkeletons = rawTerms
            .filter { it.any { ch -> ch in 'a'..'z' } }
            .map { romToSkeleton(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        val hasStrongLatin = latinSkeletons.any { it.length >= 2 }

        data class HitLine(val lineIdx: Int, val score: Int, val text: String)
        data class FileHits(val totalScore: Int, val relPath: String, val hits: List<HitLine>)

        val allFileHits = mutableListOf<FileHits>()
        val firstCharsForSkel = latinSkeletons.map { it.first() }.toSet()

        for (file in candidateFiles) {
            val text = runCatching { file.readText() }.getOrDefault("")
            if (text.isBlank()) continue
            val lowerText = text.lowercase()
            val relPath = file.relativeTo(cacheDir).path
            val relLower = relPath.lowercase()

            val phraseHit = phraseCandidates.any { it.length >= 4 && lowerText.contains(it) }
            val termHits = expandedTerms.count { lowerText.contains(it) }
            val pathHits = expandedTerms.count { relLower.contains(it) }
            val needSkeletonScan = hasStrongLatin && text.length < 2_500_000

            if (!phraseHit && termHits == 0 && pathHits == 0 && !needSkeletonScan) continue

            val lines = text.lines()
            val hitLines = mutableListOf<HitLine>()

            for (i in lines.indices) {
                val line = lines[i].trim()
                if (line.isBlank() || line.startsWith("|---") || line == "---") continue
                val lLower = line.lowercase()

                var lScore = 0
                if (phraseCandidates.any { it.length >= 4 && lLower.contains(it) }) {
                    lScore += 30
                } else {
                    val matchedRawCount = rawTerms.count { term ->
                        val alts = expandBilingualTerms(listOf(term))
                        alts.any { lLower.contains(it) }
                    }
                    if (matchedRawCount >= minOf(2, rawTerms.size)) {
                        lScore += matchedRawCount * 8
                    }
                }

                if (needSkeletonScan && line.any { it in '\u0900'..'\u097F' } &&
                    line.any { ch -> mappedFirstChar(ch) in firstCharsForSkel }
                ) {
                    val devWords = line.split(Regex("""[^\p{L}\p{M}]+""")).filter { it.length >= 2 }
                    val devSkeletons = devWords.map { devToSkeleton(it) }
                    val skelMatches = latinSkeletons.count { target -> devSkeletons.any { it == target } }
                    if (skelMatches >= latinSkeletons.size && (latinSkeletons.size >= 2 || latinSkeletons[0].length >= 3)) {
                        lScore += skelMatches * 10
                    }
                }

                if (lScore >= 10 || (rawTerms.size == 1 && lLower.contains(rawTerms[0]))) {
                    val snippet = if (expandContext) {
                        val prevLine = lines.getOrNull(i - 1)?.trim()?.takeIf {
                            it.isNotBlank() && !it.startsWith("|---") && it != "---"
                        }
                        val nextLine = lines.getOrNull(i + 1)?.trim()?.takeIf {
                            it.isNotBlank() && !it.startsWith("|---") && it != "---"
                        }
                        listOfNotNull(prevLine, line, nextLine).joinToString("\n   ")
                    } else {
                        line
                    }
                    hitLines.add(HitLine(i, lScore, snippet.take(380)))
                }
            }

            if (hitLines.isNotEmpty()) {
                val dataFolderBoost = when {
                    relLower.startsWith("family_trees/") -> 15
                    relLower.startsWith("voter_lists/") || relLower.startsWith("erollgen") -> 12
                    relLower.startsWith("village_directory") || relLower.startsWith("land_records/") -> 8
                    else -> 0
                }
                val topScore = hitLines.maxOf { it.score } + minOf(hitLines.size, 10) + dataFolderBoost + pathHits * 4
                val deduped = hitLines
                    .sortedByDescending { it.score }
                    .distinctBy { it.text.take(80) }
                    .take(if (expandContext) 8 else 6)
                allFileHits.add(FileHits(topScore, relPath, deduped))
            }
        }

        if (allFileHits.isEmpty()) {
            return@withContext "No matching record found for **${rawTerms.joinToString(" ")}** in `${getLocalFolderName()}` (${mdFiles.size} notes).\n• Try a different spelling or keyword."
        }

        val sb = StringBuilder()
        val totalMatchedFiles = allFileHits.size
        val totalLines = allFileHits.sumOf { it.hits.size }
        sb.appendLine("🔍 **Wiki Direct Search: `${rawTerms.joinToString(" ")}`** ($totalMatchedFiles files, $totalLines+ matches)")
        sb.appendLine()

        var shownFiles = 0
        for (fh in allFileHits.sortedByDescending { it.totalScore }.take(5)) {
            shownFiles++
            sb.appendLine("**$shownFiles. `${fh.relPath}`**")
            for (h in fh.hits) {
                sb.appendLine("• ${h.text}")
            }
            sb.appendLine()
            if (sb.length >= 2800) break
        }
        sb.toString().trim()
    }
    /**
     * Searches synced offline wiki_cache/ for relevant snippets matching the user's query,
     * preserving Hindi Devanagari matras (\p{M}) and matching both Roman & Devanagari names.
     */
    suspend fun searchWiki(query: String, maxChars: Int = 700): String = withContext(Dispatchers.IO) {
        val mdFiles = cacheDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("md", ignoreCase = true) }
            .toList()
        if (mdFiles.isEmpty()) return@withContext ""

        val lower = query.lowercase()
        val stopWords = setOf(
            "wiki", "read", "karo", "kar", "lo", "folder", "name", "naam", "ka", "ki", "ke",
            "hai", "hain", "usi", "ko", "sab", "everything", "all", "mera", "mere",
            "file", "note", "notes", "imported", "import", "kiya", "hu", "hoon", "batao",
            "dikhao", "padho", "summarize", "summary", "please", "is", "app", "me", "mein",
            "hermeswiki", "hermes", "and", "the", "for", "from", "search", "karna", "ye",
            "nahi", "isi", "usme", "isme", "dekho", "dhundho", "dhoondho", "khojo", "find",
            "check", "village", "gaon", "deep", "record", "records", "entry", "entries"
        )

        // Preserve \p{M} so Hindi matras (ा, ि, ी, ु, ू, े, ै, ो, ौ, ं, ्) are NOT stripped!
        val rawTerms = lower
            .replace(Regex("""[^\p{L}\p{M}\p{N}\s_-]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 && it !in stopWords }

        // If the user asked to read/summarize the wiki/folder in general, return the rich overview!
        if (rawTerms.isEmpty() || lower.contains("everything") || lower.contains("sab read") ||
            lower.contains("wiki read") || lower.contains("read wiki") || lower.contains("hermeswiki")
        ) {
            return@withContext getWikiOverview(maxChars = maxOf(maxChars, 1750))
        }

        val expandedTerms = expandBilingualTerms(rawTerms)
        val phraseCandidates = buildPhraseCandidates(rawTerms)
        val latinSkeletons = rawTerms
            .filter { it.any { ch -> ch in 'a'..'z' } }
            .mapNotNull { term ->
                val skel = romToSkeleton(term)
                if (term.length >= 4 || skel.length >= 3 || term == "ali") skel else null
            }
            .distinct()

        data class FileMatch(val score: Int, val relPath: String, val snippets: List<String>)
        val matches = mutableListOf<FileMatch>()

        for (file in mdFiles) {
            val text = runCatching { file.readText() }.getOrDefault("")
            if (text.isBlank()) continue
            val lowerText = text.lowercase()
            val relPath = file.relativeTo(cacheDir).path
            val relLower = relPath.lowercase()

            val phraseHit = phraseCandidates.any { it.length >= 4 && lowerText.contains(it) }
            val termHits = expandedTerms.count { lowerText.contains(it) }
            val pathHits = expandedTerms.count { relLower.contains(it) }

            var skeletonLineHits = 0
            val lines = text.lines()
            val lineScores = mutableListOf<Pair<Int, Int>>() // (lineIndex, score)

            val needSkeletonScan = latinSkeletons.isNotEmpty() && text.length < 2_500_000 && !phraseHit
            val firstCharsForSkel = if (needSkeletonScan) {
                latinSkeletons.map { it.first() }.toSet()
            } else emptySet()

            if (phraseHit || termHits > 0 || needSkeletonScan) {
                for (i in lines.indices) {
                    val line = lines[i]
                    if (line.isBlank()) continue
                    val lLower = line.lowercase()
                    var lScore = 0
                    if (phraseCandidates.any { it.length >= 4 && lLower.contains(it) }) lScore += 18
                    lScore += expandedTerms.count { lLower.contains(it) } * 3

                    if (needSkeletonScan && line.any { it in '\u0900'..'\u097F' } &&
                        line.any { ch -> mappedFirstChar(ch) in firstCharsForSkel }
                    ) {
                        val devWords = line.split(Regex("""[^\p{L}\p{M}]+""")).filter { it.length >= 2 }
                        val devSkeletons = devWords.map { devToSkeleton(it) }
                        val skelMatches = latinSkeletons.count { target -> devSkeletons.any { it == target } }
                        val minRequired = if (latinSkeletons.size >= 2) 2 else 1
                        if (skelMatches >= minRequired) {
                            lScore += skelMatches * 7
                            skeletonLineHits++
                        }
                    }
                    if (lScore > 0) {
                        lineScores.add(i to lScore)
                    }
                }
            }

            val totalScore = (if (phraseHit) 25 else 0) +
                termHits * 3 +
                pathHits * 4 +
                skeletonLineHits * 6 +
                (if (file.name in corePriorityFileNames || relPath.startsWith("family_trees/") || relPath.startsWith("voter_lists/") || relPath.startsWith("App Creator/")) 2 else 0)

            if (totalScore > 0 && lineScores.isNotEmpty()) {
                val topLines = lineScores.sortedByDescending { it.second }
                val chosenWindows = mutableListOf<String>()
                val usedCenters = mutableListOf<Int>()
                for ((centerIdx, _) in topLines) {
                    if (chosenWindows.size >= 3) break
                    if (usedCenters.any { kotlin.math.abs(it - centerIdx) <= 6 }) continue
                    usedCenters.add(centerIdx)
                    val from = (centerIdx - 2).coerceAtLeast(0)
                    val to = (centerIdx + 4).coerceAtMost(lines.lastIndex)
                    val block = lines.subList(from, to + 1).joinToString(" | ").replace(Regex("\\s+"), " ").trim()
                    if (block.isNotBlank()) chosenWindows.add(block.take(460))
                }
                if (chosenWindows.isNotEmpty()) {
                    matches.add(FileMatch(totalScore, relPath, chosenWindows))
                }
            } else if (pathHits > 0) {
                val excerpt = text.replace(Regex("\\s+"), " ").trim().take(320)
                matches.add(FileMatch(totalScore, relPath, listOf(excerpt)))
            }
        }

        if (matches.isEmpty()) {
            return@withContext getWikiOverview(maxChars = maxOf(maxChars, 1400))
        }

        val sb = StringBuilder()
        sb.appendLine("## Local Wiki Matches (${matches.size} files)")
        for (m in matches.sortedByDescending { it.score }.take(4)) {
            for (snip in m.snippets) {
                val entry = "- [${m.relPath}]: $snip"
                if (sb.length + entry.length > maxChars) break
                sb.appendLine(entry)
            }
        }
        sb.toString().trim()
    }

    private fun expandBilingualTerms(terms: List<String>): List<String> {
        val aliases = mapOf(
            "kansapatti" to listOf("कंसापट्टी", "कंसा पट्टी"),
            "bhivani" to listOf("भिवनी"),
            "raigarh" to listOf("रायगढ़"),
            "bhaidpur" to listOf("भैदपुर"),
            "pratapgarh" to listOf("प्रतापगढ़"),
            "patti" to listOf("पट्टी"),
            "voter" to listOf("मतदाता", "वोटर", "erollgen"),
            "voters" to listOf("मतदाता", "वोटर"),
            "list" to listOf("सूची", "नामावली"),
            "khatauni" to listOf("खतौनी"),
            "khasra" to listOf("खसरा"),
            "gata" to listOf("गाटा"),
            "khata" to listOf("खाता"),
            "family" to listOf("परिवार"),
            "tree" to listOf("पेड़"),
            "asgar" to listOf("असगर", "असग़र"),
            "arsad" to listOf("अरसद", "अरशद", "अर्शद"),
            "arshad" to listOf("अरशद", "अरसद", "अर्शद"),
            "mo" to listOf("मो", "मो.", "मो०", "मो0", "मोहम्मद"),
            "mohd" to listOf("मोहम्मद", "मो", "मो.", "मो०", "मो0"),
            "moosa" to listOf("मूसा"),
            "musa" to listOf("मूसा"),
            "ali" to listOf("अली"),
            "असगर" to listOf("asgar"),
            "अरसद" to listOf("arsad", "arshad"),
            "अरशद" to listOf("arshad", "arsad"),
            "मूसा" to listOf("moosa", "musa"),
            "अली" to listOf("ali"),
            "कंसापट्टी" to listOf("kansapatti"),
            "भिवनी" to listOf("bhivani"),
            "रायगढ़" to listOf("raigarh"),
            "खतौनी" to listOf("khatauni"),
            "गाटा" to listOf("gata")
        )
        val out = LinkedHashSet<String>()
        for (t in terms) {
            out.add(t)
            aliases[t]?.let { out.addAll(it) }
        }
        return out.toList()
    }

    private fun buildPhraseCandidates(terms: List<String>): List<String> {
        val out = mutableListOf<String>()
        if (terms.size >= 2) {
            out.add(terms.joinToString(" "))
            val expanded = expandBilingualTerms(terms)
            for (i in 0 until terms.size - 1) {
                val aList = listOf(terms[i]) + (expandBilingualTerms(listOf(terms[i])))
                val bList = listOf(terms[i + 1]) + (expandBilingualTerms(listOf(terms[i + 1])))
                for (a in aList.distinct()) {
                    for (b in bList.distinct()) {
                        if (a != b) out.add("$a $b")
                    }
                }
            }
            if (expanded.isEmpty()) out.clear()
        }
        return out.distinct()
    }

    private fun mappedFirstChar(ch: Char): Char {
        return when (ch) {
            'अ', 'आ' -> 'a'
            'इ', 'ई' -> 'i'
            'उ', 'ऊ' -> 'u'
            'ए', 'ऐ' -> 'e'
            'ओ', 'औ' -> 'o'
            'क', 'ख' -> 'k'
            'ग', 'घ' -> 'g'
            'च', 'छ' -> 'c'
            'ज', 'झ', '\u095B' -> 'j'
            'ट', 'ठ', 'त', 'थ' -> 't'
            'ड', 'ढ', 'द', 'ध' -> 'd'
            'ण', 'न' -> 'n'
            'प' -> 'p'
            'फ', '\u095E' -> 'f'
            'ब', 'भ' -> 'b'
            'म' -> 'm'
            'य' -> 'y'
            'र', '\u095C', '\u095D' -> 'r'
            'ल' -> 'l'
            'व' -> 'v'
            'श', 'ष', 'स' -> 's'
            'ह' -> 'h'
            else -> '\u0000'
        }
    }

    private fun devToSkeleton(word: String): String {
        val map = mapOf(
            'अ' to 'a', 'आ' to 'a', 'इ' to 'i', 'ई' to 'i', 'उ' to 'u', 'ऊ' to 'u', 'ए' to 'e', 'ऐ' to 'e', 'ओ' to 'o', 'औ' to 'o',
            'क' to 'k', 'ख' to 'k', 'ग' to 'g', 'घ' to 'g', 'च' to 'c', 'छ' to 'c', 'ज' to 'j', 'झ' to 'j',
            'ट' to 't', 'ठ' to 't', 'ड' to 'd', 'ढ' to 'd', 'ण' to 'n', 'त' to 't', 'थ' to 't', 'द' to 'd', 'ध' to 'd', 'न' to 'n',
            'प' to 'p', 'फ' to 'f', 'ब' to 'b', 'भ' to 'b', 'म' to 'm', 'य' to 'y', 'र' to 'r', 'ल' to 'l', 'व' to 'v',
            'श' to 's', 'ष' to 's', 'स' to 's', 'ह' to 'h', '\u095C' to 'r', '\u095D' to 'r', '\u095B' to 'j', '\u095E' to 'f'
        )
        val vowels = setOf('a', 'i', 'u', 'e', 'o')
        val sb = StringBuilder()
        var last = '\u0000'
        for ((idx, ch) in word.withIndex()) {
            val mapped = map[ch] ?: continue
            if (idx == 0 || mapped !in vowels) {
                if (mapped != last) {
                    sb.append(mapped)
                    last = mapped
                }
            }
        }
        return sb.toString()
    }

    private fun romToSkeleton(word: String): String {
        var w = word.lowercase()
        val pairs = listOf(
            "kh" to "k", "gh" to "g", "ch" to "c", "jh" to "j", "th" to "t", "dh" to "d",
            "ph" to "f", "bh" to "b", "sh" to "s", "aa" to "a", "ee" to "i", "oo" to "u",
            "q" to "k", "w" to "v", "z" to "j"
        )
        for ((a, b) in pairs) w = w.replace(a, b)
        val sb = StringBuilder()
        var last = '\u0000'
        for ((idx, ch) in w.withIndex()) {
            val keep = (idx == 0 && ch in "aeiou") || (ch in 'b'..'z' && ch !in "aeiou")
            if (keep && ch != last) {
                sb.append(ch)
                last = ch
            }
        }
        return sb.toString()
    }
}
