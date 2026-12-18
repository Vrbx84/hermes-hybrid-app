package com.alam.hermeshybrid.plugins

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Online web search plugin using DuckDuckGo Instant Answer + Wikipedia summary fallback.
 */
class WebSearchPlugin : Plugin {
    override val name = "web_search"
    override val description = "Search live internet information, news, and recent trends."
    override val requiresNetwork = true

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun execute(input: String): String = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(input.trim(), "UTF-8")
        val ddgUrl = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"

        val results = mutableListOf<String>()

        runCatching {
            val req = Request.Builder()
                .url(ddgUrl)
                .header("User-Agent", "HermesHybridApp/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful && body.isNotBlank()) {
                    val json = JSONObject(body)
                    val abstractText = json.optString("AbstractText")
                    if (abstractText.isNotBlank()) {
                        results.add("Summary: $abstractText")
                    }
                    val related = json.optJSONArray("RelatedTopics")
                    if (related != null) {
                        for (i in 0 until minOf(3, related.length())) {
                            val item = related.optJSONObject(i)
                            val text = item?.optString("Text").orEmpty()
                            if (text.isNotBlank()) results.add("- $text")
                        }
                    }
                }
            }
        }

        if (results.isEmpty()) {
            // Fallback to Wikipedia REST summary for factual queries
            runCatching {
                val wikiTitle = URLEncoder.encode(input.trim().replace(" ", "_"), "UTF-8")
                val wikiReq = Request.Builder()
                    .url("https://en.wikipedia.org/api/rest_v1/page/summary/$wikiTitle")
                    .header("User-Agent", "HermesHybridApp/1.0")
                    .build()
                client.newCall(wikiReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful && body.isNotBlank()) {
                        val extract = JSONObject(body).optString("extract")
                        if (extract.isNotBlank()) results.add("Wikipedia: $extract")
                    }
                }
            }
        }

        if (results.isEmpty()) {
            "Online search completed for '$input', but no direct summary snippet was returned."
        } else {
            results.joinToString("\n")
        }
    }
}
