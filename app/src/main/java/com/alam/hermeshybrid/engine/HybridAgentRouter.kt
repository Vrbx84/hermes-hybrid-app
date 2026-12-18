package com.alam.hermeshybrid.engine

import com.alam.hermeshybrid.memory.MemoryManager
import com.alam.hermeshybrid.plugins.LiveSearchResult
import com.alam.hermeshybrid.plugins.PluginRegistry
import com.alam.hermeshybrid.plugins.SourceLink
import com.alam.hermeshybrid.plugins.WebSearchPlugin
import com.alam.hermeshybrid.skills.SkillManager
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
 * Routes requests between Live Online Search + Local Gemma 4 E4B (Hybrid) and Pure Offline Gemma 4 E4B.
 */
class HybridAgentRouter(
    private val networkMonitor: NetworkMonitor,
    private val localLlm: LocalLlmEngine,
    private val memoryManager: MemoryManager,
    private val skillManager: SkillManager,
    private val plugins: PluginRegistry
) {
    private val casualGreetings = setOf(
        "hi", "hello", "hey", "hii", "namaste", "salam", "ok", "okay", "thanks", "thank you", "bye"
    )

    suspend fun handleMessage(
        userMessage: String,
        routingMode: RoutingMode = RoutingMode.AUTO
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

        val memoryContext = memoryManager.buildContextBlock(trimmed)
        val skillsContext = skillManager.buildSkillsPrompt()

        val searchResult: LiveSearchResult? = if (shouldUseOnline) {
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
            if (searchResult != null && searchResult.contextText.isNotBlank()) {
                appendLine("## REAL-TIME INTERNET SEARCH RESULTS (Fetched right now)")
                appendLine(searchResult.contextText)
                appendLine()
                appendLine("IMPORTANT INSTRUCTION: You ARE connected to the live internet through the real-time search results above. Answer Alam directly and accurately using these live results. NEVER say 'I do not have real-time/internet access' or ask Alam to check Google/Twitter himself.")
            }
            appendLine("## User Request (Alam)")
            appendLine(trimmed)
        }

        val reply = if (localLlm.loadedModelPath != null) {
            localLlm.generate(finalPrompt)
        } else if (searchResult != null && searchResult.contextText.isNotBlank()) {
            "🌐 **Live Web Search Result:**\n${searchResult.contextText.take(1500)}"
        } else {
            localLlm.generate(finalPrompt)
        }

        val sources = searchResult?.sources.orEmpty()
        val label = if (shouldUseOnline) {
            "Live Hybrid (${sources.size} sources + Gemma)"
        } else {
            "Offline (Gemma 4 E4B)"
        }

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
        return lower.length >= 4
    }
}
