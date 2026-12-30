package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.LocalPrefsRepository
import com.example.data.model.DailyAnalyticsDoc
import com.example.data.model.LocalAnalyticsSnapshot
import com.example.data.model.NewsArticle
import com.example.data.model.SiteConfigDoc
import com.example.data.model.StoryStatDoc
import com.example.data.model.UiState
import com.example.data.remote.AdminAnalyticsRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AdminViewModel(
    private val adminRepo: AdminAnalyticsRepository,
    private val prefsRepo: LocalPrefsRepository,
    private val currentUserId: String
) : ViewModel() {

    private val todayKey: String = LocalPrefsRepository.currentDateKey()

    private val _isAdminVerified = MutableStateFlow<Boolean?>(null)
    val isAdminVerified: StateFlow<Boolean?> = _isAdminVerified.asStateFlow()

    private val _adsConfigState = MutableStateFlow<UiState<SiteConfigDoc?>>(UiState.Loading)
    val adsConfigState: StateFlow<UiState<SiteConfigDoc?>> = _adsConfigState.asStateFlow()

    private val _dailyAnalyticsState = MutableStateFlow<UiState<DailyAnalyticsDoc?>>(UiState.Loading)
    val dailyAnalyticsState: StateFlow<UiState<DailyAnalyticsDoc?>> = _dailyAnalyticsState.asStateFlow()

    private val _topStoriesState = MutableStateFlow<UiState<List<StoryStatDoc>>>(UiState.Loading)
    val topStoriesState: StateFlow<UiState<List<StoryStatDoc>>> = _topStoriesState.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    val localAnalytics: StateFlow<LocalAnalyticsSnapshot> = prefsRepo.localAnalytics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), LocalAnalyticsSnapshot())

    init {
        viewModelScope.launch {
            val verified = adminRepo.checkAdminAccess()
            _isAdminVerified.value = verified
            if (verified) {
                observeAdminStreams()
            }
        }
    }

    private fun observeAdminStreams() {
        viewModelScope.launch {
            adminRepo.observeAdsConfig()
                .map<SiteConfigDoc?, UiState<SiteConfigDoc?>> { doc ->
                    if (doc != null) {
                        prefsRepo.cacheAdsConfig(doc.adsEnabled, doc.adsenseClientId)
                    }
                    UiState.Success(doc)
                }
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing ads config", root)
                    emit(UiState.Error(root.message ?: "Failed to load AdSense settings"))
                }
                .collect { _adsConfigState.value = it }
        }

        viewModelScope.launch {
            adminRepo.observeDailyAnalytics(todayKey)
                .map<DailyAnalyticsDoc?, UiState<DailyAnalyticsDoc?>> { UiState.Success(it) }
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing daily analytics", root)
                    emit(UiState.Error(root.message ?: "Failed to load traffic analytics"))
                }
                .collect { _dailyAnalyticsState.value = it }
        }

        viewModelScope.launch {
            adminRepo.observeTopStories()
                .map<List<StoryStatDoc>, UiState<List<StoryStatDoc>>> { UiState.Success(it) }
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing top stories", root)
                    emit(UiState.Error(root.message ?: "Failed to load top stories"))
                }
                .collect { _topStoriesState.value = it }
        }
    }

    fun saveAdsConfig(enabled: Boolean, clientId: String, onSaved: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            _isSaving.value = true
            val clean = clientId.trim()
            if (clean.length > 64) {
                _statusMessage.value = "Client ID must be 64 characters or fewer."
                _isSaving.value = false
                return@launch
            }
            val result = adminRepo.saveAdsConfig(enabled, clean)
            result.onSuccess {
                prefsRepo.cacheAdsConfig(enabled, clean)
                onSaved(enabled, clean)
                _statusMessage.value = if (enabled) {
                    "AdSense enabled and saved to Cloud Firestore."
                } else {
                    "Ads kept hidden until approved."
                }
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Could not save AdSense settings."
            }
            _isSaving.value = false
        }
    }

    fun saveManualDailyMetrics(
        totalViews: Long,
        todayVisits: Long,
        topNewsViews: Long,
        wbViews: Long,
        jobsViews: Long,
        indiaViews: Long,
        globalViews: Long
    ) {
        viewModelScope.launch {
            _isSaving.value = true
            val result = adminRepo.saveManualDailyAnalytics(
                dateKey = todayKey,
                totalViews = totalViews,
                todayVisits = todayVisits,
                topNewsViews = topNewsViews,
                wbViews = wbViews,
                jobsViews = jobsViews,
                indiaViews = indiaViews,
                globalViews = globalViews
            )
            result.onSuccess {
                _statusMessage.value = "Updated daily traffic metrics for $todayKey."
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Failed to update daily metrics."
            }
            _isSaving.value = false
        }
    }

    fun recordStoryEvent(article: NewsArticle, isShare: Boolean) {
        viewModelScope.launch {
            if (isShare) {
                prefsRepo.recordStoryShare(article)
            } else {
                prefsRepo.recordStoryRead(article)
            }
            if (_isAdminVerified.value == true) {
                adminRepo.recordStoryEvent(
                    storyKey = article.storyKey,
                    title = article.title,
                    categoryName = article.category.name,
                    source = article.source,
                    isShare = isShare
                )
            }
        }
    }

    fun syncLocalStats(snapshot: LocalAnalyticsSnapshot) {
        viewModelScope.launch {
            _isSaving.value = true
            val result = adminRepo.syncLocalAnalyticsToCloud(snapshot)
            result.onSuccess {
                _statusMessage.value = "Synced local traffic & top stories to Cloud Firestore."
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Sync failed. Check connection or permissions."
            }
            _isSaving.value = false
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    private fun unwrapFirestoreOrThrow(error: Throwable): Throwable {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        return firestoreError ?: error
    }

    private companion object {
        const val TAG = "AdminViewModel"
    }
}
