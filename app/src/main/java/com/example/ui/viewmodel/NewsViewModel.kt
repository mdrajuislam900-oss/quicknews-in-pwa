package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.LocalPrefsRepository
import com.example.data.model.LocalAnalyticsSnapshot
import com.example.data.model.NewsArticle
import com.example.data.model.NewsCategory
import com.example.data.model.UiState
import com.example.data.remote.RssNewsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReaderFeedback(
    val message: String,
    val id: Long = System.currentTimeMillis()
)

class NewsViewModel(
    private val prefsRepo: LocalPrefsRepository,
    private val rssRepo: RssNewsRepository
) : ViewModel() {

    val isDarkTheme: StateFlow<Boolean> = prefsRepo.isDarkTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)

    val installBannerDismissed: StateFlow<Boolean> = prefsRepo.installBannerDismissed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    val bookmarks: StateFlow<List<NewsArticle>> = prefsRepo.bookmarks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val adsConfig: StateFlow<Pair<Boolean, String>> = prefsRepo.adsConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false to "")

    val localAnalytics: StateFlow<LocalAnalyticsSnapshot> = prefsRepo.localAnalytics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), LocalAnalyticsSnapshot())

    private val _selectedCategory = MutableStateFlow(NewsCategory.TOP_NEWS)
    val selectedCategory: StateFlow<NewsCategory> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _showingOfflineCache = MutableStateFlow(false)
    val showingOfflineCache: StateFlow<Boolean> = _showingOfflineCache.asStateFlow()

    private val _articlesByCategory = MutableStateFlow<Map<NewsCategory, UiState<List<NewsArticle>>>>(
        emptyMap()
    )
    val articlesByCategory: StateFlow<Map<NewsCategory, UiState<List<NewsArticle>>>> =
        _articlesByCategory.asStateFlow()

    private val _feedback = MutableStateFlow<ReaderFeedback?>(null)
    val feedback: StateFlow<ReaderFeedback?> = _feedback.asStateFlow()

    init {
        viewModelScope.launch {
            prefsRepo.recordAppVisit()
            prefsRepo.recordCategoryView(NewsCategory.TOP_NEWS)
        }
        loadCategory(NewsCategory.TOP_NEWS, forceRefresh = false)
    }

    fun selectCategory(category: NewsCategory) {
        if (_selectedCategory.value != category) {
            _selectedCategory.value = category
            viewModelScope.launch { prefsRepo.recordCategoryView(category) }
        }
        val currentState = _articlesByCategory.value[category]
        if (currentState !is UiState.Success) {
            loadCategory(category, forceRefresh = false)
        } else {
            _showingOfflineCache.value = currentState.data.any { !it.isLiveFeed }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun refreshCurrentCategory() {
        loadCategory(_selectedCategory.value, forceRefresh = true)
    }

    private fun loadCategory(category: NewsCategory, forceRefresh: Boolean) {
        viewModelScope.launch {
            if (forceRefresh) {
                _isRefreshing.value = true
            } else {
                _articlesByCategory.update { it + (category to UiState.Loading) }
            }

            val cached = prefsRepo.getCachedFeed(category)
            if (cached.isNotEmpty() && !forceRefresh) {
                _articlesByCategory.update { it + (category to UiState.Success(cached)) }
            }

            val result = rssRepo.fetchCategoryFeed(category)
            result.onSuccess { liveItems ->
                if (liveItems.isNotEmpty()) {
                    _showingOfflineCache.value = false
                    _articlesByCategory.update { it + (category to UiState.Success(liveItems)) }
                    prefsRepo.cacheFeed(category, liveItems)
                } else if (cached.isNotEmpty()) {
                    _showingOfflineCache.value = true
                    _articlesByCategory.update {
                        it + (category to UiState.Success(cached.map { a -> a.copy(isLiveFeed = false) }))
                    }
                } else {
                    _articlesByCategory.update {
                        it + (category to UiState.Error("No live stories available right now for ${category.displayLabel}."))
                    }
                }
            }.onFailure { err ->
                if (cached.isNotEmpty()) {
                    _showingOfflineCache.value = true
                    _articlesByCategory.update {
                        it + (category to UiState.Success(cached.map { a -> a.copy(isLiveFeed = false) }))
                    }
                    postFeedback("Offline — showing your last saved ${category.displayLabel} headlines.")
                } else {
                    _showingOfflineCache.value = false
                    _articlesByCategory.update {
                        it + (category to UiState.Error(
                            err.localizedMessage?.take(120)
                                ?: "Couldn't reach live news feed. Check your connection and retry."
                        ))
                    }
                }
            }
            _isRefreshing.value = false
        }
    }

    fun toggleTheme() {
        viewModelScope.launch { prefsRepo.toggleTheme() }
    }

    fun dismissInstallBanner() {
        viewModelScope.launch { prefsRepo.setInstallBannerDismissed(true) }
    }

    fun toggleBookmark(article: NewsArticle) {
        viewModelScope.launch {
            val saved = prefsRepo.toggleBookmark(article)
            postFeedback(if (saved) "Saved to Bookmarks" else "Removed from Bookmarks")
        }
    }

    fun removeBookmark(storyKey: String) {
        viewModelScope.launch {
            prefsRepo.removeBookmark(storyKey)
            postFeedback("Removed from Bookmarks")
        }
    }

    fun recordStoryRead(article: NewsArticle) {
        viewModelScope.launch { prefsRepo.recordStoryRead(article) }
    }

    fun recordStoryShare(article: NewsArticle) {
        viewModelScope.launch { prefsRepo.recordStoryShare(article) }
    }

    fun updateCachedAdsConfig(enabled: Boolean, clientId: String) {
        viewModelScope.launch { prefsRepo.cacheAdsConfig(enabled, clientId) }
    }

    fun postFeedback(message: String) {
        _feedback.value = ReaderFeedback(message)
    }

    fun clearFeedback() {
        _feedback.value = null
    }
}
