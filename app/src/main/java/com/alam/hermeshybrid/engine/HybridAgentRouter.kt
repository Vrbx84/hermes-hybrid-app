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
    private val casualGreetings = setOf(
        "hi", "hello", "hey", "hii", "namaste", "salam", "ok", "okay", "thanks", "thank you", "bye"
    )

    private val followUpMarkers = listOf(
        "bas itna", "itna hi", "aur batao", "aur?", "detail", "more", "explain", "next",
        "isk", "uske", "ispar", "uspar", "kyu", "kyon", "kaise", "kiska", "kiski", "kaun"
    )

    // Rolling last 4 turns so follow-ups ("bas itna hi?", "aur batao") always stay in context
    private val recentHistory = mutableListOf<Pair<String, String>>()
    private var lastSearchResult: LiveSearchResult? = null
    private var lastTopicQuery: String = ""

    fun clearHistory() {
        recentHistory.clear()
        lastSearchResult = null
        lastTopicQuery = ""
    }

    suspend fun handleMessage(
        userMessage: String,
        routingMode: RoutingMode = RoutingMode.AUTO,
        onStatusUpdate: (String) -> Unit = {},
        onPartialText: (String) -> Unit = {}
    ): AgentResponse {
        val trimmed = userMessage.trim()

        if (trimmed.startsWith("/remember ", ignoreCase = true)) {
            val fact = trimmed.removePrefix("/remember ").trim()
            val res = memoryManager.saveFact("remember", fact, "user_fact")
            return AgentResponse(res, usedOnlineSearch = false, modeLabel = "Memory Saved")
        }

        val isFollowUp = isFollowUpMessage(trimmed)
        val isNetworkAvailable = networkMonitor.isOnline()
        val shouldUseOnline = when (routingMode) {
            RoutingMode.FORCE_ONLINE -> isNetworkAvailable
            RoutingMode.FORCE_OFFLINE -> false
            RoutingMode.AUTO -> isNetworkAvailable && shouldSearchLiveInAuto(trimmed, isFollowUp)
        }

        val memoryContext = memoryManager.buildContextBlock(trimmed).take(250)
        val skillsContext = skillManager.buildSkillsPrompt().take(200)
        val wikiQuery = if (isFollowUp && lastTopicQuery.isNotBlank()) "$lastTopicQuery $trimmed" else trimmed
        val wikiContext = wikiManager.searchWiki(wikiQuery, maxChars = 500)

        val searchResult: LiveSearchResult? = if (shouldUseOnline) {
            if (isFollowUp && lastSearchResult != null && lastSearchResult!!.contextText.isNotBlank()) {
                // Reuse the rich live context from the ongoing topic so "bas itna hi?" expands directly on the full list
                lastSearchResult
            } else {
                onStatusUpdate("🌐 Searching live internet...")
                val searchPlugin = plugins.get("web_search") as? WebSearchPlugin
                val searchQuery = if (isFollowUp && lastTopicQuery.isNotBlank()) {
                    "$lastTopicQuery $trimmed"
                } else {
                    trimmed
                }
                searchPlugin?.searchLive(searchQuery)?.also {
                    lastSearchResult = it
                    lastTopicQuery = searchQuery
                }
            }
        } else {
            if (!isFollowUp) lastTopicQuery = trimmed
            null
        }

        if (!isFollowUp && lastTopicQuery.isBlank()) {
            lastTopicQuery = trimmed
        }

        val todayStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())

        val finalPrompt = buildString {
            appendLine("Current date & time: $todayStr")
            if (skillsContext.isNotBlank()) appendLine(skillsContext)
            if (memoryContext.isNotBlank()) appendLine(memoryContext)
            if (wikiContext.isNotBlank()) appendLine(wikiContext)

            if (recentHistory.isNotEmpty()) {
                appendLine("## Recent Conversation (Continue from this context)")
                recentHistory.takeLast(4).forEach { (u, a) ->
                    appendLine("Alam: ${u.take(140)}")
                    appendLine("Hermes: ${a.take(260)}")
                }
                appendLine()
            }

            if (searchResult != null && searchResult.contextText.isNotBlank()) {
                appendLine("## Live Web Context")
                appendLine(searchResult.contextText.take(1100))
                appendLine()
                appendLine("INSTRUCTIONS: Continue the conversation naturally in Hinglish/Hindi. If Alam asks a follow-up (like 'bas itna hi?' or 'aur batao'), expand with MORE details/items from the Live Web Context and Recent Conversation above. Do NOT mention 'Live Web Search Results', do NOT paste raw URLs, and NEVER say you lack internet access.")
            } else {
                appendLine("INSTRUCTIONS: Continue the conversation naturally in Hinglish/Hindi using Recent Conversation and Local Wiki Context above.")
            }

            appendLine("## Current Question (Alam)")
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

        val sources = searchResult?.sources.orEmpty()
        val label = if (shouldUseOnline) "🌐 Online" else if (wikiContext.isNotBlank()) "📖 Offline + Wiki" else "📴 Offline"

        return AgentResponse(
            text = reply,
            usedOnlineSearch = shouldUseOnline,
            modeLabel = label,
            sources = sources
        )
    }

    private fun isFollowUpMessage(query: String): Boolean {
        val lower = query.lowercase().trim()
        if (recentHistory.isEmpty()) return false
        val wordCount = lower.split(Regex("""\s+""")).size
        return wordCount <= 4 || followUpMarkers.any { lower.contains(it) }
    }

    private fun shouldSearchLiveInAuto(query: String, isFollowUp: Boolean): Boolean {
        val lower = query.lowercase().trim()
        if (lower in casualGreetings) return false
        if (lower.startsWith("mera memory") || lower.startsWith("my memory")) return false
        if (lower.startsWith("wiki ") || lower.contains("mere wiki") || lower.contains("mera wiki")) return false
        if (isFollowUp && lastSearchResult == null) return false
        return lower.length >= 4
    }
}
