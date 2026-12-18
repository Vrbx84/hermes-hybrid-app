package com.alam.hermeshybrid.plugins

import com.alam.hermeshybrid.memory.MemoryManager

/**
 * Offline plugin to save and recall local facts/notes.
 */
class LocalNotesPlugin(private val memoryManager: MemoryManager) : Plugin {
    override val name = "notes"
    override val description = "Save or search local offline notes and memory."
    override val requiresNetwork = false

    override suspend fun execute(input: String): String {
        val trimmed = input.trim()
        return if (trimmed.startsWith("save:", ignoreCase = true)) {
            val content = trimmed.removePrefix("save:").trim()
            memoryManager.saveFact("note", content, "user_note")
        } else {
            val hits = memoryManager.recall(trimmed, limit = 5)
            if (hits.isEmpty()) "No matching offline notes found."
            else hits.joinToString("\n") { "- ${it.key}: ${it.content}" }
        }
    }
}
