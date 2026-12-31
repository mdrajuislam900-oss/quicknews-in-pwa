package com.example.data.remote

import android.util.Log
import com.example.data.model.DailyAnalyticsDoc
import com.example.data.model.NewsCategory
import com.example.data.model.StoryStatDoc
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RtdbAnalyticsPayload(
    val daily: DailyAnalyticsDoc?,
    val topStories: List<StoryStatDoc>,
    val sourceLabel: String = "Realtime DB"
)

/**
 * Strictly read-only Firebase Realtime Database reader using the project's
 * firebase_url from google-services.json and the signed-in user's ID token.
 * Never writes or increments any counter.
 */
class RtdbAnalyticsReader(
    private val auth: FirebaseAuth = Firebase.auth,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()
) {
    suspend fun readRealAnalytics(
        databaseUrl: String?,
        dateKey: String
    ): RtdbAnalyticsPayload? = withContext(Dispatchers.IO) {
        val baseUrl = databaseUrl?.trim()?.trimEnd('/').orEmpty()
        if (!baseUrl.startsWith("https://", ignoreCase = true)) return@withContext null

        val user = auth.currentUser ?: return@withContext null
        val idToken = try {
            user.getIdToken(false).await().token
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Unable to fetch Firebase ID token for RTDB read: ${e.message}")
            null
        }

        val dailyJson = fetchJsonObject("$baseUrl/analytics_daily/$dateKey.json", idToken)
        val dailyDoc = dailyJson?.let { parseDailyDoc(it, dateKey) }

        val newsStatsJson = fetchJsonObject("$baseUrl/news_stats.json", idToken)
        val stories = newsStatsJson?.let { parseNewsStats(it) }.orEmpty()

        if (dailyDoc == null && stories.isEmpty()) {
            null
        } else {
            RtdbAnalyticsPayload(
                daily = dailyDoc,
                topStories = stories
            )
        }
    }

    private fun fetchJsonObject(url: String, idToken: String?): JSONObject? {
        val fullUrl = if (!idToken.isNullOrBlank()) "$url?auth=$idToken" else url
        val request = Request.Builder()
            .url(fullUrl)
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.d(TAG, "RTDB read $url returned HTTP ${response.code}")
                    return null
                }
                val raw = response.body?.string()?.trim().orEmpty()
                if (raw.isBlank() || raw == "null" || !raw.startsWith("{")) {
                    null
                } else {
                    JSONObject(raw)
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "RTDB read skipped for $url: ${e.message}")
            null
        }
    }

    private fun parseDailyDoc(json: JSONObject, dateKey: String): DailyAnalyticsDoc {
        return DailyAnalyticsDoc(
            id = dateKey,
            dateKey = json.optString("dateKey", dateKey).ifBlank { dateKey },
            totalViews = json.optLong("totalViews", json.optLong("total_views", 0L)).coerceAtLeast(0L),
            todayVisits = json.optLong("todayVisits", json.optLong("today_visits", 0L)).coerceAtLeast(0L),
            topNewsViews = json.optLong("topNewsViews", json.optLong("top_news", 0L)).coerceAtLeast(0L),
            wbViews = json.optLong("wbViews", json.optLong("wb", 0L)).coerceAtLeast(0L),
            jobsViews = json.optLong("jobsViews", json.optLong("jobs", 0L)).coerceAtLeast(0L),
            indiaViews = json.optLong("indiaViews", json.optLong("india", 0L)).coerceAtLeast(0L),
            globalViews = json.optLong("globalViews", json.optLong("global", 0L)).coerceAtLeast(0L)
        )
    }

    private fun parseNewsStats(root: JSONObject): List<StoryStatDoc> {
        val result = mutableListOf<StoryStatDoc>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val articleId = keys.next()
            val entry = root.optJSONObject(articleId)
            if (entry != null) {
                val views = entry.optLong("views", entry.optLong("clicks", 0L)).coerceAtLeast(0L)
                val shares = entry.optLong("shares", 0L).coerceAtLeast(0L)
                if (views <= 0L && shares <= 0L) continue
                val title = entry.optString("title").ifBlank { articleId }
                val cat = NewsCategory.fromRaw(entry.optString("category")).name
                val source = entry.optString("source").ifBlank { "QuickNews IN" }
                result.add(
                    StoryStatDoc(
                        id = articleId,
                        storyKey = articleId,
                        title = title,
                        category = cat,
                        source = source,
                        views = views,
                        shares = shares
                    )
                )
            } else {
                val numericViews = root.optLong(articleId, 0L).coerceAtLeast(0L)
                if (numericViews > 0L) {
                    result.add(
                        StoryStatDoc(
                            id = articleId,
                            storyKey = articleId,
                            title = articleId,
                            category = NewsCategory.TOP_NEWS.name,
                            source = "QuickNews IN",
                            views = numericViews,
                            shares = 0L
                        )
                    )
                }
            }
        }
        return result.sortedByDescending { it.views * 10L + it.shares }.take(15)
    }

    private companion object {
        const val TAG = "RtdbAnalyticsReader"
    }
}
