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
 * Routes requests between Live Online Search + Wiki + Local Gemma 4 E4B and Pure Offline Gemma 4 E4B + Wiki.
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

        val isNetworkAvailable = networkMonitor.isOnline()
        val shouldUseOnline = when (routingMode) {
            RoutingMode.FORCE_ONLINE -> isNetworkAvailable
            RoutingMode.FORCE_OFFLINE -> false
            RoutingMode.AUTO -> isNetworkAvailable && shouldSearchLiveInAuto(trimmed)
        }

        val memoryContext = memoryManager.buildContextBlock(trimmed).take(350)
        val skillsContext = skillManager.buildSkillsPrompt().take(250)
        val wikiContext = wikiManager.searchWiki(trimmed, maxChars = 650)

        val searchResult: LiveSearchResult? = if (shouldUseOnline) {
            onStatusUpdate("🌐 Searching live internet...")
            val searchPlugin = plugins.get("web_search") as? WebSearchPlugin
            searchPlugin?.searchLive(trimmed)
        } else {
            null
        }

        val todayStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())

        val finalPrompt = buildString {
            appendLine("Current date & time: $todayStr")
            if (skillsContext.isNotBlank()) appendLine(skillsContext)
            if (memoryContext.isNotBlank()) appendLine(memoryContext)
            if (wikiContext.isNotBlank()) appendLine(wikiContext)
            if (searchResult != null && searchResult.contextText.isNotBlank()) {
                appendLine("## Live Web Context")
                appendLine(searchResult.contextText.take(1200))
                appendLine()
                appendLine("INSTRUCTIONS: Answer Alam directly and naturally in Hinglish/Hindi using the live facts and wiki context above. Do NOT mention 'Live Web Search Results', do NOT paste raw URLs in your reply, and NEVER say you lack internet or real-time access.")
            } else if (wikiContext.isNotBlank()) {
                appendLine("INSTRUCTIONS: Answer Alam directly using the Local Wiki Context above if relevant.")
            }
            appendLine("## User Question (Alam)")
            appendLine(trimmed)
        }

        onStatusUpdate(if (shouldUseOnline) "🌐 Generating online reply..." else "📴 Generating offline reply...")

        val reply = if (localLlm.loadedModelPath != null) {
            localLlm.generateStream(
                prompt = finalPrompt,
                isolatedTurn = shouldUseOnline || wikiContext.isNotBlank(),
                onPartialUpdate = onPartialText
            )
        } else if (searchResult != null && searchResult.contextText.isNotBlank()) {
            searchResult.contextText.take(1500)
        } else if (wikiContext.isNotBlank()) {
            wikiContext
        } else {
            localLlm.generateStream(finalPrompt, isolatedTurn = false, onPartialUpdate = onPartialText)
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

    private fun shouldSearchLiveInAuto(query: String): Boolean {
        val lower = query.lowercase().trim()
        if (lower in casualGreetings) return false
        if (lower.startsWith("mera memory") || lower.startsWith("my memory")) return false
        if (lower.startsWith("wiki ") || lower.contains("mere wiki") || lower.contains("mera wiki")) return false
        return lower.length >= 4
    }
}
