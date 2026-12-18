package com.alam.hermeshybrid.engine

import com.alam.hermeshybrid.memory.MemoryManager
import com.alam.hermeshybrid.plugins.PluginRegistry
import com.alam.hermeshybrid.skills.SkillManager

enum class RoutingMode {
    AUTO,
    FORCE_ONLINE,
    FORCE_OFFLINE
}

data class AgentResponse(
    val text: String,
    val usedOnlineSearch: Boolean,
    val modeLabel: String
)

/**
 * Routes requests between Online Search + Local Model (Hybrid) and Pure Offline Gemma 4 E4B.
 */
class HybridAgentRouter(
    private val networkMonitor: NetworkMonitor,
    private val localLlm: LocalLlmEngine,
    private val memoryManager: MemoryManager,
    private val skillManager: SkillManager,
    private val plugins: PluginRegistry
) {
    private val onlineTriggerKeywords = listOf(
        "latest", "news", "trend", "today", "price", "weather",
        "search", "online", "ताज़ा", "खबर", "ट्रेंड", "आज", "कीमत", "सर्च"
    )

    suspend fun handleMessage(
        userMessage: String,
        routingMode: RoutingMode = RoutingMode.AUTO
    ): AgentResponse {
        val trimmed = userMessage.trim()

        // Direct slash commands for quick memory/notes/skills
        if (trimmed.startsWith("/remember ", ignoreCase = true)) {
            val fact = trimmed.removePrefix("/remember ").trim()
            val res = memoryManager.saveFact("remember", fact, "user_fact")
            return AgentResponse(res, usedOnlineSearch = false, modeLabel = "Memory Saved")
        }

        val isNetworkAvailable = networkMonitor.isOnline()
        val shouldUseOnline = when (routingMode) {
            RoutingMode.FORCE_ONLINE -> isNetworkAvailable
            RoutingMode.FORCE_OFFLINE -> false
            RoutingMode.AUTO -> isNetworkAvailable && needsOnlineContext(trimmed)
        }

        val memoryContext = memoryManager.buildContextBlock(trimmed)
        val skillsContext = skillManager.buildSkillsPrompt()

        val webContext = if (shouldUseOnline) {
            val searchPlugin = plugins.get("web_search")
            searchPlugin?.execute(trimmed).orEmpty()
        } else {
            ""
        }

        val finalPrompt = buildString {
            if (skillsContext.isNotBlank()) appendLine(skillsContext)
            if (memoryContext.isNotBlank()) appendLine(memoryContext)
            if (webContext.isNotBlank()) {
                appendLine("## Live Online Search Results")
                appendLine(webContext)
            }
            appendLine("## User Request (Alam)")
            appendLine(trimmed)
        }

        val reply = if (localLlm.loadedModelPath != null) {
            localLlm.generate(finalPrompt)
        } else if (shouldUseOnline && webContext.isNotBlank()) {
            "🌐 **Online Search Result:**\n$webContext\n\n*(Offline Gemma 4 E4B model load karne ke liye Setup tab se `.task` ya `.litertlm` file import karein.)*"
        } else {
            localLlm.generate(finalPrompt)
        }
        val label = if (shouldUseOnline) "Hybrid (Online + Local)" else "Offline (Gemma 4 E4B)"
        return AgentResponse(text = reply, usedOnlineSearch = shouldUseOnline, modeLabel = label)
    }

    private fun needsOnlineContext(query: String): Boolean {
        val lower = query.lowercase()
        return query.length > 120 || onlineTriggerKeywords.any { lower.contains(it) }
    }
}
