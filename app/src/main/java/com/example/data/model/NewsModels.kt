package com.example.data.model

import androidx.annotation.DrawableRes
import androidx.annotation.Keep
import androidx.compose.ui.graphics.Color
import com.example.R
import com.example.ui.theme.CategoryGlobalColor
import com.example.ui.theme.CategoryIndiaColor
import com.example.ui.theme.CategoryJobsColor
import com.example.ui.theme.CategoryTopColor
import com.example.ui.theme.CategoryWbColor
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.security.MessageDigest

enum class NewsCategory(
    val displayLabel: String,
    val rssUrl: String,
    val accentColor: Color,
    @DrawableRes val heroRes: Int,
    val shortBadge: String
) {
    TOP_NEWS(
        displayLabel = "Top News",
        rssUrl = "https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en",
        accentColor = CategoryTopColor,
        heroRes = R.drawable.img_news_india,
        shortBadge = "TOP"
    ),
    WB(
        displayLabel = "WB",
        rssUrl = "https://news.google.com/rss/search?q=West+Bengal+OR+Kolkata&hl=en-IN&gl=IN&ceid=IN:en",
        accentColor = CategoryWbColor,
        heroRes = R.drawable.img_news_wb,
        shortBadge = "WB"
    ),
    JOBS(
        displayLabel = "Jobs",
        rssUrl = "https://news.google.com/rss/search?q=India+government+jobs+recruitment+exam&hl=en-IN&gl=IN&ceid=IN:en",
        accentColor = CategoryJobsColor,
        heroRes = R.drawable.img_news_jobs,
        shortBadge = "JOBS"
    ),
    INDIA(
        displayLabel = "India",
        rssUrl = "https://news.google.com/rss/headlines/section/topic/NATION?hl=en-IN&gl=IN&ceid=IN:en",
        accentColor = CategoryIndiaColor,
        heroRes = R.drawable.img_news_india,
        shortBadge = "IN"
    ),
    GLOBAL(
        displayLabel = "Global",
        rssUrl = "https://news.google.com/rss/headlines/section/topic/WORLD?hl=en-IN&gl=IN&ceid=IN:en",
        accentColor = CategoryGlobalColor,
        heroRes = R.drawable.img_news_global,
        shortBadge = "WORLD"
    );

    companion object {
        fun fromRaw(raw: String?): NewsCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TOP_NEWS
    }
}

data class NewsArticle(
    val storyKey: String,
    val title: String,
    val summary: String,
    val source: String,
    val url: String,
    val category: NewsCategory,
    val publishedLabel: String,
    val publishedMillis: Long,
    @DrawableRes val fallbackImageRes: Int = category.heroRes,
    val isLiveFeed: Boolean = true
)

fun buildStoryKey(url: String, title: String): String {
    val seed = url.ifBlank { title }
    val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
    val hex = digest.take(10).joinToString("") { "%02x".format(it) }
    return "st_$hex"
}

enum class CompliancePage(val title: String, val footerLabel: String) {
    ABOUT("About Us", "About Us"),
    CONTACT("Contact Us", "Contact"),
    PRIVACY("Privacy Policy", "Privacy Policy"),
    TERMS("Terms of Service", "Terms"),
    DISCLAIMER("Disclaimer", "Disclaimer")
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class StoryMetricLocal(
    val storyKey: String,
    val title: String,
    val category: NewsCategory,
    val source: String,
    val views: Long,
    val shares: Long
)

data class LocalAnalyticsSnapshot(
    val dateKey: String = "",
    val totalViews: Long = 0L,
    val todayVisits: Long = 0L,
    val topNewsViews: Long = 0L,
    val wbViews: Long = 0L,
    val jobsViews: Long = 0L,
    val indiaViews: Long = 0L,
    val globalViews: Long = 0L,
    val totalShares: Long = 0L,
    val topStories: List<StoryMetricLocal> = emptyList()
) {
    fun categoryViews(category: NewsCategory): Long = when (category) {
        NewsCategory.TOP_NEWS -> topNewsViews
        NewsCategory.WB -> wbViews
        NewsCategory.JOBS -> jobsViews
        NewsCategory.INDIA -> indiaViews
        NewsCategory.GLOBAL -> globalViews
    }
}

// --- Firestore Domain Models (1:1 parity with firestore.rules) ---

@Keep
@IgnoreExtraProperties
data class SiteConfigDoc(
    @DocumentId val id: String = "",
    val adsEnabled: Boolean = false,
    val adsenseClientId: String = "",
    val updatedBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DailyAnalyticsDoc(
    @DocumentId val id: String = "",
    val dateKey: String = "",
    val totalViews: Long = 0L,
    val todayVisits: Long = 0L,
    val topNewsViews: Long = 0L,
    val wbViews: Long = 0L,
    val jobsViews: Long = 0L,
    val indiaViews: Long = 0L,
    val globalViews: Long = 0L,
    val updatedBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StoryStatDoc(
    @DocumentId val id: String = "",
    val storyKey: String = "",
    val title: String = "",
    val category: String = NewsCategory.TOP_NEWS.name,
    val source: String = "",
    val views: Long = 0L,
    val shares: Long = 0L,
    val updatedBy: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UserBookmarkDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val storyKey: String = "",
    val title: String = "",
    val category: String = NewsCategory.TOP_NEWS.name,
    val url: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
