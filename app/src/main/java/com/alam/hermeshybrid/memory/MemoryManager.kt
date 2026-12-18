package com.alam.hermeshybrid.memory

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages persistent memory in both Room SQLite and append-only Markdown notes.
 */
class MemoryManager(private val context: Context) {
    private val dao = MemoryDatabase.getInstance(context).memoryDao()
    private val notesFile = File(context.filesDir, "memory_notes.md")

    suspend fun saveFact(key: String, content: String, tags: String = "fact"): String {
        dao.insert(MemoryEntity(key = key, content = content, tags = tags))
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        notesFile.appendText("\n- [$stamp] **$key** ($tags): $content")
        return "Saved memory: $key"
    }

    suspend fun recall(query: String, limit: Int = 5): List<MemoryEntity> {
        val matches = if (query.isBlank()) dao.getRecent(limit) else dao.search(query, limit)
        return matches.ifEmpty { dao.getRecent(limit) }
    }

    suspend fun getAllRecent(limit: Int = 50): List<MemoryEntity> = dao.getRecent(limit)

    suspend fun deleteMemory(id: Long) = dao.deleteById(id)

    suspend fun buildContextBlock(query: String): String {
        val items = recall(query, limit = 5)
        if (items.isEmpty()) return ""
        return buildString {
            appendLine("## Relevant Memory")
            items.forEach { appendLine("- ${it.key}: ${it.content}") }
        }
    }
}
