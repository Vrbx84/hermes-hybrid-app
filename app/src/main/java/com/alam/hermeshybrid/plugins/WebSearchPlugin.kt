package com.alam.hermeshybrid.plugins

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class SourceLink(
    val title: String,
    val url: String
)

data class LiveSearchResult(
    val contextText: String,
    val sources: List<SourceLink>
)

/**
 * Live internet search plugin combining:
 * 1. Direct webpage reading via r.jina.ai (if URL is present or X/Twitter trends requested)
 * 2. DuckDuckGo HTML live web search (titles, snippets, real URLs)
 * 3. Google News RSS live headlines (India/Global)
 */
class WebSearchPlugin : Plugin {
    override val name = "web_search"
    override val description = "Live internet search (Web + Google News + X Trends + URL reader)."
    override val requiresNetwork = true

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    override suspend fun execute(input: String): String {
        return searchLive(input).contextText
    }

    suspend fun searchLive(query: String): LiveSearchResult = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val lower = trimmed.lowercase()
        val allSources = mutableListOf<SourceLink>()
        val contextBuilder = StringBuilder()

        // 1. If user pasted a URL, read it live via r.jina.ai
        val urlRegex = Regex("""https?://\S+""")
        val matchedUrl = urlRegex.find(trimmed)?.value
        if (matchedUrl != null) {
            val pageText = fetchText("https://r.jina.ai/$matchedUrl")
            if (pageText.isNotBlank()) {
                val snippet = pageText.take(2500)
                contextBuilder.appendLine("### Live Webpage Content ($matchedUrl)")
                contextBuilder.appendLine(snippet)
                allSources.add(SourceLink("Webpage: ${matchedUrl.take(45)}", matchedUrl))
            }
        }

        val asksTwitter = lower.contains("twitter") || lower.contains("x trend") ||
            Regex("""\bx\s+(par|pe|mein|me|trends?)\b""").containsMatchIn(lower) || lower.contains("tweet")
        val asksYoutube = lower.contains("youtube") || lower.contains("yt ")
        val asksInstagram = lower.contains("instagram") || lower.contains("insta") || lower.contains("reels")
        val asksReddit = lower.contains("reddit")
        val asksTrends = asksTwitter || lower.contains("trend") || lower.contains("ट्रेंड") ||
            lower.contains("viral") || lower.contains("वायरल") || lower.contains("social media") ||
            lower.contains("buzz") || lower.contains("hashtag") ||
            lower.contains("kya chal raha") || lower.contains("kya ho raha")

        // 2. Live Trends (X/Twitter Trends24 India + Google Trends India RSS)
        if (asksTrends) {
            if (asksTwitter || (!asksYoutube && !asksInstagram && !asksReddit)) {
                val trendsRaw = fetchText("https://r.jina.ai/https://trends24.in/india/")
                if (trendsRaw.isNotBlank()) {
                    val lines = trendsRaw.lines()
                        .filter { it.trim().matches(Regex("""^\d+\.\s+.*""")) }
                        .take(15)
                    if (lines.isNotEmpty()) {
                        contextBuilder.appendLine("### Live India X (Twitter) Trends Right Now")
                        lines.forEach { line ->
                            val cleaned = line
                                .replace(Regex("""\[([^\]]+)\]\([^)]+\)(\S*)""")) { m ->
                                    val topic = m.groupValues[1].trim()
                                    val vol = m.groupValues[2].trim()
                                    if (vol.isNotEmpty()) "$topic ($vol)" else topic
                                }
                                .replace(Regex("""\s+"""), " ")
                                .trim()
                            contextBuilder.appendLine(cleaned)
                        }
                        allSources.add(SourceLink("Trends24 India (Live X Trends)", "https://trends24.in/india/"))
                    }
                }
            }

            if (!asksTwitter) {
                val gTrends = searchGoogleTrendsRss()
                if (gTrends.isNotEmpty()) {
                    contextBuilder.appendLine("### Live Google Search Trends (India)")
                    gTrends.forEachIndexed { idx, item ->
                        val trafficPart = if (item.traffic.isNotBlank()) " [${item.traffic}]" else ""
                        val headlinePart = if (item.headline.isNotBlank()) " — ${item.headline}" else ""
                        contextBuilder.appendLine("${idx + 1}. ${item.title}$trafficPart$headlinePart")
                    }
                    allSources.add(SourceLink("Google Trends India (Live RSS)", "https://trends.google.com/trending/rss?geo=IN"))
                }
            }
        }

        // 3. Clean Hinglish fillers for Web Search & Google News
        val cleanedQuery = cleanQueryForWebSearch(trimmed)
        val platformSearchQuery = when {
            asksTrends && asksYoutube -> "trending on YouTube India today"
            asksTrends && asksInstagram -> "Instagram viral trends India today"
            asksTrends && asksReddit -> "trending on Reddit India today"
            else -> cleanedQuery
        }

        // Avoid noisy DDG homepage results when user only asked general trends/social media
        val shouldRunDdg = !asksTrends || asksYoutube || asksInstagram || asksReddit ||
            (cleanedQuery.split(Regex("""\s+""")).count { it.length >= 3 } >= 2 && !asksTwitter)

        if (shouldRunDdg && platformSearchQuery.isNotBlank()) {
            val ddgResults = searchDuckDuckGoHtml(platformSearchQuery)
            if (ddgResults.isNotEmpty()) {
                contextBuilder.appendLine("### Live Web Search Results")
                ddgResults.forEachIndexed { idx, item ->
                    contextBuilder.appendLine("${idx + 1}. ${item.title}")
                    if (item.snippet.isNotBlank()) contextBuilder.appendLine("   ${item.snippet}")
                    allSources.add(SourceLink(item.title, item.url))
                }
            }
        }

        // 4. Google News Live RSS (skip for pure X/Twitter trend lookups so trends24 stays clean & prominent)
        val shouldRunNews = !asksTwitter || lower.contains("news")
        if (shouldRunNews) {
            val newsQuery = if ((asksTrends || cleanedQuery.isBlank()) && !asksYoutube && !asksInstagram && !asksReddit && cleanedQuery.isBlank()) {
                "latest news"
            } else {
                platformSearchQuery.ifBlank { trimmed }
            }
            val newsResults = searchGoogleNewsRss(newsQuery)
            if (newsResults.isNotEmpty()) {
                contextBuilder.appendLine("### Live Google News Headlines (India)")
                newsResults.forEachIndexed { idx, item ->
                    contextBuilder.appendLine("${idx + 1}. ${item.title} (${item.pubDate})")
                    allSources.add(SourceLink(item.title, item.url))
                }
            }
        }

        val finalContext = if (contextBuilder.isBlank()) {
            "No live snippets returned for '$trimmed'."
        } else {
            contextBuilder.toString().trim()
        }

        LiveSearchResult(
            contextText = finalContext,
            sources = allSources.distinctBy { it.url }.take(6)
        )
    }

    private data class DdgItem(val title: String, val snippet: String, val url: String)
    private data class NewsItem(val title: String, val pubDate: String, val url: String)
    private data class TrendItem(val title: String, val traffic: String, val headline: String)

    private fun cleanQueryForWebSearch(raw: String): String {
        val stopWords = setOf(
            "par", "pe", "mein", "me", "se", "ko", "ka", "ki", "ke", "kya", "kyu", "kyon",
            "kaise", "kab", "kahan", "kaun", "ho", "raha", "rahi", "rahe", "hai", "hain",
            "tha", "the", "thi", "hoga", "batao", "bata", "dikhao", "do", "dena", "karo",
            "wala", "wali", "wale", "mujhe", "aap", "tum", "ye", "yeh", "woh", "wo",
            "abhi", "is", "us", "aaj", "chal", "trend", "trending", "viral", "social", "media"
        )
        val tokens = raw.lowercase()
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.isNotBlank() && it !in stopWords }
        return tokens.joinToString(" ").trim()
    }

    private fun searchGoogleTrendsRss(): List<TrendItem> {
        val xml = fetchText("https://trends.google.com/trending/rss?geo=IN")
        if (xml.isBlank()) return emptyList()

        return runCatching {
            val items = mutableListOf<TrendItem>()
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(StringReader(xml))

            var inItem = false
            var inNewsItem = false
            var title = ""
            var traffic = ""
            var headline = ""
            var currentTag = ""

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT && items.size < 8) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name
                        if (currentTag == "item") {
                            inItem = true
                            inNewsItem = false
                            title = ""
                            traffic = ""
                            headline = ""
                        } else if (inItem && currentTag == "ht:news_item") {
                            inNewsItem = true
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inItem) {
                            when {
                                currentTag == "title" && !inNewsItem -> title += parser.text
                                currentTag == "ht:approx_traffic" -> traffic += parser.text
                                currentTag == "ht:news_item_title" && headline.isBlank() -> headline += parser.text
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "ht:news_item") {
                            inNewsItem = false
                        } else if (parser.name == "item" && inItem) {
                            inItem = false
                            if (title.isNotBlank()) {
                                items.add(TrendItem(title.trim(), traffic.trim(), stripHtml(headline)))
                            }
                        }
                        currentTag = ""
                    }
                }
                eventType = parser.next()
            }
            items
        }.getOrDefault(emptyList())
    }

    private fun fetchText(url: String): String {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
        }.getOrDefault("")
    }

    private fun searchDuckDuckGoHtml(query: String): List<DdgItem> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val html = fetchText("https://html.duckduckgo.com/html/?q=$encoded")
        if (html.isBlank()) return emptyList()

        val titleHrefRegex = Regex(
            """<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )
        val snippetRegex = Regex(
            """<a[^>]*class="result__snippet"[^>]*>(.*?)</a>""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )

        val titles = titleHrefRegex.findAll(html).take(5).toList()
        val snippets = snippetRegex.findAll(html).take(5).toList()

        return titles.mapIndexedNotNull { idx, match ->
            val rawHref = match.groupValues[1]
            val title = stripHtml(match.groupValues[2])
            val snippet = snippets.getOrNull(idx)?.groupValues?.getOrNull(1)?.let { stripHtml(it) }.orEmpty()
            val resolvedUrl = decodeDdgUrl(rawHref)
            if (title.isBlank() || resolvedUrl.isBlank()) null
            else DdgItem(title, snippet, resolvedUrl)
        }
    }

    private fun searchGoogleNewsRss(query: String): List<NewsItem> {
        val lower = query.lowercase().trim()
        val isGeneralNews = lower in setOf(
            "news", "latest news", "today news", "latest ai news", "top news",
            "ताज़ा खबर", "india", "india news", "aaj ki news", "khabar"
        )
        val rssUrl = if (isGeneralNews && !lower.contains("ai")) {
            "https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en"
        } else {
            val encoded = URLEncoder.encode(query, "UTF-8")
            "https://news.google.com/rss/search?q=$encoded&hl=en-IN&gl=IN&ceid=IN:en"
        }
        val xml = fetchText(rssUrl)
        if (xml.isBlank()) return emptyList()

        return runCatching {
            val items = mutableListOf<NewsItem>()
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(StringReader(xml))

            var inItem = false
            var title = ""
            var link = ""
            var pubDate = ""
            var currentTag = ""

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT && items.size < 5) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        currentTag = parser.name
                        if (currentTag == "item") {
                            inItem = true
                            title = ""
                            link = ""
                            pubDate = ""
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inItem) {
                            when (currentTag) {
                                "title" -> title += parser.text
                                "link" -> link += parser.text
                                "pubDate" -> pubDate += parser.text
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name == "item" && inItem) {
                            inItem = false
                            if (title.isNotBlank() && link.isNotBlank()) {
                                items.add(NewsItem(title.trim(), pubDate.trim().take(16), link.trim()))
                            }
                        }
                        currentTag = ""
                    }
                }
                eventType = parser.next()
            }
            items
        }.getOrDefault(emptyList())
    }

    private fun decodeDdgUrl(rawHref: String): String {
        val uddgMatch = Regex("""uddg=([^&]+)""").find(rawHref)
        val encoded = uddgMatch?.groupValues?.getOrNull(1)
        return if (encoded != null) {
            runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(rawHref)
        } else if (rawHref.startsWith("http")) {
            rawHref
        } else {
            ""
        }
    }

    private fun stripHtml(raw: String): String {
        return raw
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
