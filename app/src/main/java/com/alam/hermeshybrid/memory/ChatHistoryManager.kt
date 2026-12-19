package com.alam.hermeshybrid.memory

import android.content.Context
import com.alam.hermeshybrid.plugins.SourceLink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class StoredChatMessage(
    val sender: String,
    val text: String,
    val badge: String? = null,
    val sources: List<SourceLink> = emptyList()
)

data class ChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val updatedAt: Long = System.currentTimeMillis(),
    val messages: List<StoredChatMessage> = emptyList()
)

/**
 * Persists multi-turn chat sessions & messages in filesDir/chat_history.json so chats survive restarts & updates.
 */
class ChatHistoryManager(context: Context) {
    private val historyFile = File(context.filesDir, "chat_history.json")
    private val lock = Any()

    fun listSessions(): List<ChatSession> = synchronized(lock) {
        if (!historyFile.exists()) return@synchronized emptyList()
        runCatching {
            val raw = historyFile.readText()
            if (raw.isBlank()) return@synchronized emptyList()
            val arr = JSONArray(raw)
            val list = mutableListOf<ChatSession>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                val title = obj.optString("title").ifBlank { "New Chat" }
                val updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                val msgArr = obj.optJSONArray("messages") ?: JSONArray()
                val msgs = mutableListOf<StoredChatMessage>()
                for (j in 0 until msgArr.length()) {
                    val mObj = msgArr.optJSONObject(j) ?: continue
                    val srcArr = mObj.optJSONArray("sources") ?: JSONArray()
                    val sources = mutableListOf<SourceLink>()
                    for (k in 0 until srcArr.length()) {
                        val sObj = srcArr.optJSONObject(k) ?: continue
                        val sTitle = sObj.optString("title")
                        val sUrl = sObj.optString("url")
                        if (sUrl.isNotBlank()) sources.add(SourceLink(sTitle, sUrl))
                    }
                    msgs.add(
                        StoredChatMessage(
                            sender = mObj.optString("sender", "Hermes"),
                            text = mObj.optString("text", ""),
                            badge = mObj.optString("badge").takeIf { it.isNotBlank() },
                            sources = sources
                        )
                    )
                }
                if (msgs.isNotEmpty()) {
                    list.add(ChatSession(id = id, title = title, updatedAt = updatedAt, messages = msgs))
                }
            }
            list.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    fun saveSession(session: ChatSession) = synchronized(lock) {
        val current = listSessions().toMutableList()
        current.removeAll { it.id == session.id }
        current.add(0, session)
        writeAll(current.sortedByDescending { it.updatedAt }.take(30))
    }

    fun deleteSession(sessionId: String) = synchronized(lock) {
        val updated = listSessions().filterNot { it.id == sessionId }
        writeAll(updated)
    }

    fun makeTitle(messages: List<StoredChatMessage>): String {
        val firstUser = messages.firstOrNull { (it.sender == "You" || it.sender == "Alam") && it.text.isNotBlank() }?.text
            ?: return "New Chat"
        val clean = firstUser.replace("\n", " ").trim()
        return if (clean.length <= 42) clean else clean.take(40).trimEnd() + "…"
    }

    private fun writeAll(sessions: List<ChatSession>) {
        val arr = JSONArray()
        for (s in sessions) {
            val sObj = JSONObject().apply {
                put("id", s.id)
                put("title", s.title)
                put("updatedAt", s.updatedAt)
                val msgArr = JSONArray()
                for (m in s.messages) {
                    val mObj = JSONObject().apply {
                        put("sender", m.sender)
                        put("text", m.text)
                        put("badge", m.badge ?: "")
                        val srcArr = JSONArray()
                        for (src in m.sources) {
                            srcArr.put(JSONObject().apply {
                                put("title", src.title)
                                put("url", src.url)
                            })
                        }
                        put("sources", srcArr)
                    }
                    msgArr.put(mObj)
                }
                put("messages", msgArr)
            }
            arr.put(sObj)
        }
        historyFile.writeText(arr.toString())
    }
}
