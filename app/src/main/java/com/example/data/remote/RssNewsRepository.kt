package com.example.data.remote

import android.text.Html
import android.util.Xml
import com.example.data.model.NewsArticle
import com.example.data.model.NewsCategory
import com.example.data.model.buildStoryKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class RssNewsRepository(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    suspend fun fetchCategoryFeed(category: NewsCategory): Result<List<NewsArticle>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(category.rssUrl)
                    .header("User-Agent", "QuickNewsIN/1.0 (Android)")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("News feed returned HTTP ${response.code}")
                    }
                    val xml = response.body?.string().orEmpty()
                    if (xml.isBlank()) {
                        error("Empty news feed response")
                    }
                    parseRss(xml, category)
                }
            }
        }

    private fun parseRss(xml: String, category: NewsCategory): List<NewsArticle> {
        val articles = mutableListOf<NewsArticle>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        var eventType = parser.eventType
        var insideItem = false
        var title = ""
        var link = ""
        var description = ""
        var pubDate = ""
        var source = ""

        while (eventType != XmlPullParser.END_DOCUMENT && articles.size < 20) {
            when (eventType) {
                XmlPullParser.START_TAG -> when (parser.name.lowercase(Locale.ROOT)) {
                    "item" -> {
                        insideItem = true
                        title = ""
                        link = ""
                        description = ""
                        pubDate = ""
                        source = ""
                    }
                    "title" -> if (insideItem) title = parser.nextTextSafe()
                    "link" -> if (insideItem) link = parser.nextTextSafe()
                    "description" -> if (insideItem) description = parser.nextTextSafe()
                    "pubdate" -> if (insideItem) pubDate = parser.nextTextSafe()
                    "source" -> if (insideItem) source = parser.nextTextSafe()
                }
                XmlPullParser.END_TAG -> if (parser.name.equals("item", ignoreCase = true) && insideItem) {
                    insideItem = false
                    val (cleanTitle, inferredSource) = splitHeadlineAndSource(title)
                    val finalSource = source.ifBlank { inferredSource.ifBlank { "India News Desk" } }
                    val cleanSummary = stripHtml(description)
                        .replace(cleanTitle, "", ignoreCase = true)
                        .replace(finalSource, "", ignoreCase = true)
                        .trim()
                        .trim('-', '—', '|', ' ')
                        .ifBlank {
                            "Published via $finalSource. Tap 'Read Full Story' to open the original report or share directly on WhatsApp."
                        }
                    val millis = parsePubDateMillis(pubDate)
                    if (cleanTitle.isNotBlank()) {
                        articles.add(
                            NewsArticle(
                                storyKey = buildStoryKey(link, cleanTitle),
                                title = cleanTitle,
                                summary = cleanSummary.take(420),
                                source = finalSource.take(80),
                                url = link.trim(),
                                category = category,
                                publishedLabel = formatRelativeTime(millis),
                                publishedMillis = millis,
                                fallbackImageRes = category.heroRes,
                                isLiveFeed = true
                            )
                        )
                    }
                }
            }
            eventType = parser.next()
        }
        return articles
    }

    private fun XmlPullParser.nextTextSafe(): String =
        runCatching { nextText().trim() }.getOrDefault("")

    private fun splitHeadlineAndSource(raw: String): Pair<String, String> {
        val cleaned = stripHtml(raw).trim()
        val idx = cleaned.lastIndexOf(" - ")
        return if (idx > 12 && idx < cleaned.length - 3) {
            cleaned.substring(0, idx).trim() to cleaned.substring(idx + 3).trim()
        } else {
            cleaned to ""
        }
    }

    private fun stripHtml(raw: String): String {
        if (raw.isBlank()) return ""
        return Html.fromHtml(raw, Html.FROM_HTML_MODE_COMPACT)
            .toString()
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun parsePubDateMillis(raw: String): Long {
        if (raw.isBlank()) return System.currentTimeMillis()
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z"
        )
        for (pattern in formats) {
            val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val parsed = runCatching { sdf.parse(raw) }.getOrNull()
            if (parsed != null) return parsed.time
        }
        return System.currentTimeMillis()
    }

    private fun formatRelativeTime(millis: Long): String {
        val diff = (System.currentTimeMillis() - millis).coerceAtLeast(0L)
        val minutes = diff / 60_000L
        return when {
            minutes < 1 -> "Just now"
            minutes < 60 -> "${minutes}m ago"
            minutes < 1_440 -> "${minutes / 60}h ago"
            minutes < 10_080 -> "${minutes / 1_440}d ago"
            else -> SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(millis))
        }
    }
}
