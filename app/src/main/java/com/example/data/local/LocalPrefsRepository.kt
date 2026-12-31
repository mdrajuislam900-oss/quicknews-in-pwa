package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.LocalAnalyticsSnapshot
import com.example.data.model.NewsArticle
import com.example.data.model.NewsCategory
import com.example.data.model.StoryMetricLocal
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Context.quickNewsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "quicknews_prefs"
)

class LocalPrefsRepository(private val context: Context) {

    private val ds = context.applicationContext.quickNewsDataStore

    val isDarkTheme: Flow<Boolean> = ds.data.map { prefs ->
        prefs[KEY_DARK_THEME] ?: true
    }

    val installBannerDismissed: Flow<Boolean> = ds.data.map { prefs ->
        prefs[KEY_INSTALL_DISMISSED] ?: false
    }

    val adsConfig: Flow<Pair<Boolean, String>> = ds.data.map { prefs ->
        val enabled = prefs[KEY_ADS_ENABLED] ?: false
        val clientId = prefs[KEY_ADSENSE_CLIENT_ID] ?: ""
        enabled to clientId
    }

    val bookmarks: Flow<List<NewsArticle>> = ds.data.map { prefs ->
        decodeArticles(prefs[KEY_BOOKMARKS_JSON].orEmpty())
    }

    val updateSourceUrl: Flow<String> = ds.data.map { prefs ->
        prefs[KEY_UPDATE_SOURCE_URL].orEmpty()
    }

    val dismissedUpdateVersion: Flow<String> = ds.data.map { prefs ->
        prefs[KEY_DISMISSED_UPDATE_VERSION].orEmpty()
    }

    val localAnalytics: Flow<LocalAnalyticsSnapshot> = ds.data.map {
        LocalAnalyticsSnapshot(dateKey = currentDateKey())
    }

    suspend fun toggleTheme() {
        ds.edit { prefs ->
            val current = prefs[KEY_DARK_THEME] ?: true
            prefs[KEY_DARK_THEME] = !current
        }
    }

    suspend fun setInstallBannerDismissed(dismissed: Boolean) {
        ds.edit { prefs ->
            prefs[KEY_INSTALL_DISMISSED] = dismissed
        }
    }

    suspend fun cacheAdsConfig(enabled: Boolean, clientId: String) {
        ds.edit { prefs ->
            prefs[KEY_ADS_ENABLED] = enabled
            prefs[KEY_ADSENSE_CLIENT_ID] = clientId.trim().take(64)
        }
    }

    suspend fun setUpdateSourceUrl(url: String) {
        ds.edit { prefs ->
            prefs[KEY_UPDATE_SOURCE_URL] = url.trim().take(300)
        }
    }

    suspend fun setDismissedUpdateVersion(versionKey: String) {
        ds.edit { prefs ->
            prefs[KEY_DISMISSED_UPDATE_VERSION] = versionKey.trim().take(64)
        }
    }

    suspend fun toggleBookmark(article: NewsArticle): Boolean {
        var isNowSaved = false
        ds.edit { prefs ->
            val current = decodeArticles(prefs[KEY_BOOKMARKS_JSON].orEmpty()).toMutableList()
            val index = current.indexOfFirst { it.storyKey == article.storyKey }
            if (index >= 0) {
                current.removeAt(index)
                isNowSaved = false
            } else {
                current.add(0, article)
                isNowSaved = true
            }
            prefs[KEY_BOOKMARKS_JSON] = encodeArticles(current.take(60))
        }
        return isNowSaved
    }

    suspend fun removeBookmark(storyKey: String) {
        ds.edit { prefs ->
            val updated = decodeArticles(prefs[KEY_BOOKMARKS_JSON].orEmpty())
                .filterNot { it.storyKey == storyKey }
            prefs[KEY_BOOKMARKS_JSON] = encodeArticles(updated)
        }
    }

    suspend fun cacheFeed(category: NewsCategory, articles: List<NewsArticle>) {
        val key = categoryCacheKey(category)
        ds.edit { prefs ->
            prefs[key] = encodeArticles(articles.take(25))
        }
    }

    suspend fun getCachedFeed(category: NewsCategory): List<NewsArticle> {
        var result: List<NewsArticle> = emptyList()
        ds.edit { prefs ->
            result = decodeArticles(prefs[categoryCacheKey(category)].orEmpty())
        }
        return result
    }

    /**
     * Removes any previously stored local inflated counters so the Admin app
     * only ever shows real cloud analytics.
     */
    suspend fun clearLegacyLocalAnalytics() {
        ds.edit { prefs ->
            prefs.remove(KEY_ANALYTICS_DATE)
            prefs.remove(KEY_TOTAL_VIEWS)
            prefs.remove(KEY_TODAY_VISITS)
            prefs.remove(KEY_TOTAL_SHARES)
            prefs.remove(KEY_VIEWS_TOP)
            prefs.remove(KEY_VIEWS_WB)
            prefs.remove(KEY_VIEWS_JOBS)
            prefs.remove(KEY_VIEWS_INDIA)
            prefs.remove(KEY_VIEWS_GLOBAL)
            prefs.remove(KEY_STORY_STATS_JSON)
        }
    }

    private fun categoryCacheKey(category: NewsCategory) =
        stringPreferencesKey("cache_feed_${category.name.lowercase(Locale.ROOT)}")

    private fun encodeArticles(articles: List<NewsArticle>): String {
        val array = JSONArray()
        for (a in articles) {
            array.put(
                JSONObject().apply {
                    put("storyKey", a.storyKey)
                    put("title", a.title)
                    put("summary", a.summary)
                    put("source", a.source)
                    put("url", a.url)
                    put("category", a.category.name)
                    put("publishedLabel", a.publishedLabel)
                    put("publishedMillis", a.publishedMillis)
                    put("isLiveFeed", a.isLiveFeed)
                }
            )
        }
        return array.toString()
    }

    private fun decodeArticles(json: String): List<NewsArticle> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val cat = NewsCategory.fromRaw(obj.optString("category"))
                    add(
                        NewsArticle(
                            storyKey = obj.optString("storyKey"),
                            title = obj.optString("title"),
                            summary = obj.optString("summary"),
                            source = obj.optString("source", "QuickNews IN"),
                            url = obj.optString("url"),
                            category = cat,
                            publishedLabel = obj.optString("publishedLabel", "Recent"),
                            publishedMillis = obj.optLong("publishedMillis", 0L),
                            fallbackImageRes = cat.heroRes,
                            isLiveFeed = obj.optBoolean("isLiveFeed", true)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeStoryMetrics(list: List<StoryMetricLocal>): String {
        val array = JSONArray()
        for (m in list) {
            array.put(
                JSONObject().apply {
                    put("storyKey", m.storyKey)
                    put("title", m.title)
                    put("category", m.category.name)
                    put("source", m.source)
                    put("views", m.views)
                    put("shares", m.shares)
                }
            )
        }
        return array.toString()
    }

    private fun decodeStoryMetrics(json: String): List<StoryMetricLocal> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val key = obj.optString("storyKey")
                    if (key.isBlank()) continue
                    add(
                        StoryMetricLocal(
                            storyKey = key,
                            title = obj.optString("title"),
                            category = NewsCategory.fromRaw(obj.optString("category")),
                            source = obj.optString("source", "QuickNews IN"),
                            views = obj.optLong("views", 0L),
                            shares = obj.optLong("shares", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private val KEY_DARK_THEME = booleanPreferencesKey("is_dark_theme")
        private val KEY_INSTALL_DISMISSED = booleanPreferencesKey("install_banner_dismissed")
        private val KEY_ADS_ENABLED = booleanPreferencesKey("ads_enabled")
        private val KEY_ADSENSE_CLIENT_ID = stringPreferencesKey("adsense_client_id")
        private val KEY_BOOKMARKS_JSON = stringPreferencesKey("bookmarks_json")
        private val KEY_ANALYTICS_DATE = stringPreferencesKey("analytics_date")
        private val KEY_TOTAL_VIEWS = longPreferencesKey("analytics_total_views")
        private val KEY_TODAY_VISITS = longPreferencesKey("analytics_today_visits")
        private val KEY_TOTAL_SHARES = longPreferencesKey("analytics_total_shares")
        private val KEY_VIEWS_TOP = longPreferencesKey("analytics_views_top")
        private val KEY_VIEWS_WB = longPreferencesKey("analytics_views_wb")
        private val KEY_VIEWS_JOBS = longPreferencesKey("analytics_views_jobs")
        private val KEY_VIEWS_INDIA = longPreferencesKey("analytics_views_india")
        private val KEY_VIEWS_GLOBAL = longPreferencesKey("analytics_views_global")
        private val KEY_STORY_STATS_JSON = stringPreferencesKey("analytics_story_stats_json")
        private val KEY_UPDATE_SOURCE_URL = stringPreferencesKey("update_source_url")
        private val KEY_DISMISSED_UPDATE_VERSION = stringPreferencesKey("dismissed_update_version")

        fun currentDateKey(): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
}
