package com.alam.hermeshybrid.engine

import com.alam.hermeshybrid.memory.MemoryManager
import com.alam.hermeshybrid.plugins.LiveSearchResult
import com.alam.hermeshybrid.plugins.PluginRegistry
import com.alam.hermeshybrid.plugins.SourceLink
import com.alam.hermeshybrid.plugins.WebSearchPlugin
import com.alam.hermeshybrid.skills.SkillManager
import com.alam.hermeshybrid.wiki.WikiManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RoutingMode {
    AUTO,
    FORCE_ONLINE,
    FORCE_OFFLINE
}

data class AgentResponse(
    val text: String,
    val usedOnlineSearch: Boolean,
    val modeLabel: String,
    val sources: List<SourceLink> = emptyList()
)

/**
 * Routes requests with rolling multi-turn conversation memory + Live Online Search + Local Wiki + Gemma 4 E4B.
 */
class HybridAgentRouter(
    private val networkMonitor: NetworkMonitor,
    private val localLlm: LocalLlmEngine,
    private val memoryManager: MemoryManager,
    private val skillManager: SkillManager,
    private val wikiManager: WikiManager,
    private val plugins: PluginRegistry
) {
    private enum class TurnIntent {
        MEMORY_RECALL,
        WIKI_LOOKUP,
        CASUAL_OR_META,
        EXPAND_FOLLOWUP,
        TOPIC_PIVOT,
        NEW_QUERY
    }

    private val casualGreetings = setOf(
        "hi", "hello", "hey", "hii", "namaste", "salam", "assalamualaikum",
        "ok", "okay", "thik hai", "theek hai", "hmm", "accha", "achha", "acha",
        "thanks", "thank you", "shukriya", "bye", "good morning", "good night",
        "kaun ho", "tum kaun ho", "who are you"
    )

    private val metaOrClarifyMarkers = listOf(
        "confuse", "confused", "galat", "bakwas", "samjha nahi", "samajh nahi",
        "kya matlab", "matlab", "aisa kyun", "aisa reply", "kyun bola",
        "hindi mein", "hinglish mein", "english mein", "short mein", "bullet",
        "seedha batao", "theek se", "thik se", "dobara batao", "sorry"
    )

    private val expandMarkers = listOf(
        "bas itna", "itna hi", "aur batao", "aur?", "aur kya", "more", "explain",
        "detail", "details", "vistar", "ispar", "uspar", "iske baare", "uske baare",
        "inme se", "top 10", "top 15", "number 1", "number 2", "1st", "2nd", "3rd",
        "pehla", "doosra", "teesra", "kaun kaun", "naam batao", "list do"
    )

    private val pivotSubjectKeywords = listOf(
        "twitter", "youtube", "instagram", "insta", "reddit", "facebook", "google",
        "cricket", "ipl", "ai", "tech", "politics", "bollywood", "sports",
        "stock", "crypto", "bitcoin", "weather", "news", "india", "up ", "delhi", "kuwait"
    )

    private val wikiKeywords = listOf(
        "wiki", "mere wiki", "mera wiki", "hermeswiki", "khatauni", "khasra", "gata", "khata",
        "voter list", "kansapatti", "bhivani", "raigarh", "family tree", "registry",
        "vaad", "handover", "mere notes", "imported folder", "folder read"
    )

    private val wikiContinuationMarkers = listOf(
        "everything", "sab", "all", "read", "padho", "poora", "poore", "summary", "summarize",
        "isi me", "isi mein", "usme", "usmein", "isme", "ismein", "ye nahi", "folder me",
        "folder mein", "village me", "village mein", "gaon", "search karo", "search karna",
        "dhundho", "dhoondho", "khojo", "dekho", "check karo", "name hai", "deep search",
        "inme", "inke", "pita", "voter", "number", "epic", "detail", "dikhao", "milega", "mil jayega"
    )

    // Rolling last 4 turns so follow-ups ("bas itna hi?", "aur batao") & topic pivots stay in context
    private val recentHistory = mutableListOf<Pair<String, String>>()
    private var lastSearchResult: LiveSearchResult? = null
    private var lastTopicQuery: String = ""
    private var lastWikiSearchTerms: String = ""
    private var lastTurnWasWiki: Boolean = false

    fun clearHistory() {
        recentHistory.clear()
        lastSearchResult = null
        lastTopicQuery = ""
        lastWikiSearchTerms = ""
        lastTurnWasWiki = false
    }

    fun restoreHistory(turns: List<Pair<String, String>>) {
        recentHistory.clear()
        recentHistory.addAll(turns.takeLast(6))
        lastSearchResult = null
        lastTopicQuery = turns.lastOrNull()?.first.orEmpty()
        lastWikiSearchTerms = ""
        lastTurnWasWiki = wikiKeywords.any { lastTopicQuery.lowercase().contains(it) }
    }

    suspend fun handleMessage(
        userMessage: String,
        routingMode: RoutingMode = RoutingMode.AUTO,
        onStatusUpdate: (String) -> Unit = {},
        onPartialText: (String) -> Unit = {}
    ): AgentResponse {
        val trimmed = userMessage.trim()
        val lower = trimmed.lowercase()

        if (trimmed.startsWith("/remember ", ignoreCase = true)) {
            val fact = trimmed.removePrefix("/remember ").trim()
            val res = memoryManager.saveFact("remember", fact, "user_fact")
            return AgentResponse(res, usedOnlineSearch = false, modeLabel = "Memory Saved")
        }

        val intent = classifyTurn(lower)
        val isNetworkAvailable = networkMonitor.isOnline()
        val explicitOnline = lower.contains("online") || lower.contains("internet") || lower.contains("web search")

        val shouldUseOnline = when (routingMode) {
            RoutingMode.FORCE_ONLINE -> isNetworkAvailable && intent != TurnIntent.MEMORY_RECALL
            RoutingMode.FORCE_OFFLINE -> false
            RoutingMode.AUTO -> isNetworkAvailable && when (intent) {
                TurnIntent.MEMORY_RECALL, TurnIntent.CASUAL_OR_META -> explicitOnline
                TurnIntent.WIKI_LOOKUP -> explicitOnline
                TurnIntent.EXPAND_FOLLOWUP -> lastSearchResult != null || explicitOnline
                TurnIntent.TOPIC_PIVOT -> lower.isNotEmpty()
                TurnIntent.NEW_QUERY -> lower.length >= 3
            }
        }

        val memoryContext = if (intent == TurnIntent.MEMORY_RECALL) {
            val allMem = memoryManager.getAllRecent(10)
            if (allMem.isEmpty()) "Abhi koi saved memory nahi hai."
            else buildString {
                appendLine("## Saved Memories")
                allMem.forEach { appendLine("- ${it.key}: ${it.content}") }
            }
        } else {
            memoryManager.buildContextBlock(trimmed).take(250)
        }

        val skillsContext = skillManager.buildSkillsPrompt().take(200)
        val wikiQuery = if (intent == TurnIntent.WIKI_LOOKUP) {
            val specificPart = extractWikiSearchSubject(trimmed)
            if (specificPart.isNotBlank()) {
                // Only merge if it's a single-word location/filter (e.g. "kansapatti"), NEVER merge two different person names!
                val merged = if (lastWikiSearchTerms.isNotBlank() && specificPart.split(" ").size == 1 &&
                    !specificPart.contains(lastWikiSearchTerms, ignoreCase = true) &&
                    !lastTurnWasPureOverview(specificPart)
                ) {
                    "$lastWikiSearchTerms $specificPart"
                } else {
                    specificPart
                }
                if (specificPart.split(" ").size >= 2 || specificPart.any { it in '\u0900'..'\u097F' } || lastWikiSearchTerms.isBlank()) {
                    lastWikiSearchTerms = specificPart
                }
                merged
            } else if (lastWikiSearchTerms.isNotBlank()) {
                lastWikiSearchTerms
            } else {
                trimmed
            }
        } else if (intent == TurnIntent.EXPAND_FOLLOWUP && lastTopicQuery.isNotBlank()) {
            "$lastTopicQuery $trimmed"
        } else {
            trimmed
        }

        if (intent == TurnIntent.WIKI_LOOKUP && !shouldUseOnline) {
            if (wikiManager.cachedFileCount() == 0) {
                val noWikiReply = "No Wiki folder or notes are synced yet. Go to the Setup tab and tap 'Connect Phone Wiki Folder' to get started."
                recentHistory.add(trimmed to noWikiReply)
                if (recentHistory.size > 6) recentHistory.removeAt(0)
                lastTurnWasWiki = true
                return AgentResponse(
                    text = noWikiReply,
                    usedOnlineSearch = false,
                    modeLabel = "📖 Wiki Empty"
                )
            }

            // Instant zero-LLM exact grep search for specific names/records/gata/voter queries!
            if (!wikiManager.isGeneralOverviewQuery(wikiQuery)) {
                onStatusUpdate("🔍 Searching ${wikiManager.getLocalFolderName()}...")
                val expandCtx = lower.contains("deep") || lower.contains("detail") ||
                    lower.contains("pita") || lower.contains("voter") ||
                    lower.contains("aur") || lower.contains("sab")
                val directResult = wikiManager.searchExactRecords(wikiQuery, expandContext = expandCtx)
                onPartialText(directResult)
                recentHistory.add(trimmed to directResult)
                if (recentHistory.size > 6) recentHistory.removeAt(0)
                lastTurnWasWiki = true
                return AgentResponse(
                    text = directResult,
                    usedOnlineSearch = false,
                    modeLabel = "📖 Wiki Search (Instant)"
                )
            }
        }

        val wikiMaxChars = if (intent == TurnIntent.WIKI_LOOKUP) 2200 else 450
        val wikiContext = wikiManager.searchWiki(wikiQuery, maxChars = wikiMaxChars)

        val searchResult: LiveSearchResult? = if (shouldUseOnline) {
            if (intent == TurnIntent.EXPAND_FOLLOWUP && lastSearchResult != null && lastSearchResult!!.contextText.isNotBlank()) {
                // Reuse the rich live context ONLY for true drill-down follow-ups ("aur batao", "bas itna hi?")
                lastSearchResult
            } else {
                onStatusUpdate("🌐 Searching live internet...")
                val searchPlugin = plugins.get("web_search") as? WebSearchPlugin
                val searchQuery = if (intent == TurnIntent.TOPIC_PIVOT && lastTopicQuery.isNotBlank()) {
                    buildPivotSearchQuery(lastTopicQuery, trimmed)
                } else {
                    trimmed
                }
                searchPlugin?.searchLive(searchQuery)?.also {
                    lastSearchResult = it
                    lastTopicQuery = searchQuery
                }
            }
        } else {
            if (intent == TurnIntent.NEW_QUERY || intent == TurnIntent.WIKI_LOOKUP) {
                lastTopicQuery = trimmed
            }
            null
        }

        val todayStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        val webContextBudget = if (intent == TurnIntent.EXPAND_FOLLOWUP) 1900 else 1650
        val prefLang = localLlm.preferredLanguage
        val langInstruction = when (prefLang) {
            "English" -> "in clear English"
            "Hindi" -> "in clear Hindi (Devanagari)"
            "Hinglish" -> "in natural Hinglish"
            else -> "in the same language they used (English, Hindi, or Hinglish)"
        }
        val userNameLabel = localLlm.userName.trim().ifBlank { "User" }

        val finalPrompt = buildString {
            appendLine("Current date & time: $todayStr")
            if (skillsContext.isNotBlank()) appendLine(skillsContext)
            if (memoryContext.isNotBlank()) appendLine(memoryContext)
            if (wikiContext.isNotBlank()) appendLine(wikiContext)

            if (recentHistory.isNotEmpty()) {
                appendLine("## Recent Conversation")
                recentHistory.takeLast(4).forEach { (u, a) ->
                    appendLine("$userNameLabel: ${u.take(140)}")
                    appendLine("Hermes: ${a.take(320)}")
                }
                appendLine()
            }

            if (searchResult != null && searchResult.contextText.isNotBlank()) {
                appendLine("## Live Web Context")
                appendLine(searchResult.contextText.take(webContextBudget))
                appendLine()
                appendLine(
                    "RULES: Answer $userNameLabel directly $langInstruction using ONLY the concrete trends, hashtags, headlines, and facts in Live Web Context above. " +
                        "List the actual topics/hashtags as short bullet points or numbered items. " +
                        "NEVER give generic advice like 'check Google Trends or Aaj Tak', NEVER say 'main check kar raha hoon', NEVER paste raw URLs, and NEVER invent trends."
                )
            } else if (intent == TurnIntent.WIKI_LOOKUP) {
                appendLine(
                    "RULES: The user's Wiki folder (${wikiManager.getLocalFolderName()}) IS CONNECTED and matching records are loaded in Local Wiki Matches / Overview above. " +
                        "Extract and present ALL matching entries directly (names, details, numbers, and filename). " +
                        "NEVER ask the user for another file if matching lines are already shown above, and NEVER pretend the folder is missing."
                )
            } else if (intent == TurnIntent.CASUAL_OR_META) {
                appendLine(
                    "RULES: The user is giving feedback, greeting, or asking to clarify/reformat. Reply directly, honestly, and briefly based on Recent Conversation."
                )
            } else {
                appendLine(
                    "RULES: Answer $userNameLabel directly $langInstruction using Relevant Memory, Local Wiki Context, and Recent Conversation above. Do not invent facts."
                )
            }

            appendLine("## Current Message ($userNameLabel)")
            appendLine(trimmed)
        }

        onStatusUpdate(if (shouldUseOnline) "🌐 Generating online reply..." else "📴 Generating offline reply...")

        val reply = if (localLlm.loadedModelPath != null) {
            localLlm.generateStream(
                prompt = finalPrompt,
                onPartialUpdate = onPartialText
            )
        } else if (searchResult != null && searchResult.contextText.isNotBlank()) {
            searchResult.contextText.take(1500)
        } else if (wikiContext.isNotBlank()) {
            wikiContext
        } else {
            localLlm.generateStream(finalPrompt, onPartialUpdate = onPartialText)
        }

        // Save turn to rolling history (skip empty error stubs)
        if (reply.isNotBlank() && !reply.startsWith("Model error:") && !reply.startsWith("Offline model abhi load")) {
            recentHistory.add(trimmed to reply)
            if (recentHistory.size > 6) {
                recentHistory.removeAt(0)
            }
        }
        lastTurnWasWiki = (intent == TurnIntent.WIKI_LOOKUP) ||
            (intent == TurnIntent.EXPAND_FOLLOWUP && lastTurnWasWiki)

        val sources = searchResult?.sources.orEmpty()
        val label = if (shouldUseOnline) "🌐 Online" else if (wikiContext.isNotBlank()) "📖 Offline + Wiki" else "📴 Offline"

        return AgentResponse(
            text = reply,
            usedOnlineSearch = shouldUseOnline,
            modeLabel = label,
            sources = sources
        )
    }

    private fun classifyTurn(lower: String): TurnIntent {
        if (lower.startsWith("mera memory") || lower.startsWith("my memory") ||
            lower.contains("kya yaad hai") || lower.contains("memory dikhao") ||
            lower.contains("saved memory")
        ) {
            return TurnIntent.MEMORY_RECALL
        }
        if (wikiKeywords.any { lower.contains(it) } ||
            (lastTurnWasWiki && wikiContinuationMarkers.any { lower.contains(it) })
        ) {
            return TurnIntent.WIKI_LOOKUP
        }
        val cleanNoPunct = lower.replace(Regex("""[?!.,]+"""), "").trim()
        if (cleanNoPunct in casualGreetings || metaOrClarifyMarkers.any { lower.contains(it) }) {
            return TurnIntent.CASUAL_OR_META
        }
        if (recentHistory.isNotEmpty()) {
            val hasPivotSubject = pivotSubjectKeywords.any { lower.contains(it) }
            val words = lower.replace(Regex("""[?!.,]+"""), "").split(Regex("""\s+""")).filter { it.isNotBlank() }
            if (!hasPivotSubject && expandMarkers.any { lower.contains(it) }) {
                return TurnIntent.EXPAND_FOLLOWUP
            }
            val hasPivotConnector = words.any { it in setOf("par", "pe", "mein", "me", "ka", "ki", "ke", "wala", "wali") }
            if (words.size == 1 || (words.size <= 4 && hasPivotConnector)) {
                return TurnIntent.TOPIC_PIVOT
            }
        }
        return TurnIntent.NEW_QUERY
    }

    private fun buildPivotSearchQuery(previousQuery: String, pivot: String): String {
        val prevLower = previousQuery.lowercase()
        val pivotLower = pivot.lowercase()
        return when {
            (prevLower.contains("trend") || prevLower.contains("viral") || prevLower.contains("social media")) &&
                !pivotLower.contains("trend") -> "$pivot trend"
            prevLower.contains("news") && !pivotLower.contains("news") -> "$pivot news"
            else -> "$previousQuery $pivot"
        }
    }

    private fun lastTurnWasPureOverview(part: String): Boolean {
        val l = part.lowercase()
        return l in setOf("everything", "sab", "overview", "summary")
    }

    private fun extractWikiSearchSubject(raw: String): String {
        val fillers = setOf(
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
        return raw.lowercase()
            .replace(Regex("""[^\p{L}\p{M}\p{N}\s_-]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 && it !in fillers }
            .joinToString(" ")
            .trim()
    }
}
