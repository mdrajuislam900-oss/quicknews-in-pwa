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
import com.example.data.remote.SyncOutcome
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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

    private val _cloudStatusNotice = MutableStateFlow<String?>(null)
    val cloudStatusNotice: StateFlow<String?> = _cloudStatusNotice.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private var streamJobs: List<Job> = emptyList()

    val localAnalytics: StateFlow<LocalAnalyticsSnapshot> = prefsRepo.localAnalytics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), LocalAnalyticsSnapshot())

    init {
        viewModelScope.launch {
            adminRepo.triggerEnableNetwork()
            val verified = adminRepo.checkAdminAccess()
            _isAdminVerified.value = verified
            if (verified) {
                observeAdminStreams()
            }
        }
    }

    private fun observeAdminStreams() {
        streamJobs.forEach { it.cancel() }
        val adsJob = viewModelScope.launch {
            adminRepo.observeAdsConfig()
                .map<SiteConfigDoc?, UiState<SiteConfigDoc?>> { doc ->
                    if (doc != null) {
                        prefsRepo.cacheAdsConfig(doc.adsEnabled, doc.adsenseClientId)
                    }
                    _cloudStatusNotice.value = null
                    UiState.Success(doc)
                }
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing ads config", root)
                    if (AdminAnalyticsRepository.isOfflineException(root)) {
                        _cloudStatusNotice.value = OFFLINE_NOTICE
                        adminRepo.triggerEnableNetwork()
                    }
                    emit(UiState.Error(root.message ?: "Failed to load AdSense settings"))
                }
                .collect { _adsConfigState.value = it }
        }

        val dailyJob = viewModelScope.launch {
            adminRepo.observeDailyAnalytics(todayKey)
                .map<DailyAnalyticsDoc?, UiState<DailyAnalyticsDoc?>> {
                    _cloudStatusNotice.value = null
                    UiState.Success(it)
                }
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing daily analytics", root)
                    if (AdminAnalyticsRepository.isOfflineException(root)) {
                        _cloudStatusNotice.value = OFFLINE_NOTICE
                        adminRepo.triggerEnableNetwork()
                    }
                    emit(UiState.Error(root.message ?: "Failed to load traffic analytics"))
                }
                .collect { _dailyAnalyticsState.value = it }
        }

        val storiesJob = viewModelScope.launch {
            adminRepo.observeTopStories()
                .map<List<StoryStatDoc>, UiState<List<StoryStatDoc>>> {
                    _cloudStatusNotice.value = null
                    UiState.Success(it)
                }
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing top stories", root)
                    if (AdminAnalyticsRepository.isOfflineException(root)) {
                        _cloudStatusNotice.value = OFFLINE_NOTICE
                        adminRepo.triggerEnableNetwork()
                    }
                    emit(UiState.Error(root.message ?: "Failed to load top stories"))
                }
                .collect { _topStoriesState.value = it }
        }
        streamJobs = listOf(adsJob, dailyJob, storiesJob)
    }

    fun reconnectCloud() {
        viewModelScope.launch {
            _isSaving.value = true
            val enabled = adminRepo.ensureNetworkEnabled()
            if (enabled) {
                _cloudStatusNotice.value = null
                _statusMessage.value = "Firestore network re-enabled. Refreshing live data…"
                observeAdminStreams()
            } else {
                _cloudStatusNotice.value = OFFLINE_NOTICE
                _statusMessage.value = "Could not reach Cloud Firestore yet. Keeping local cache active."
            }
            _isSaving.value = false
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
            result.onSuccess { outcome ->
                prefsRepo.cacheAdsConfig(enabled, clean)
                onSaved(enabled, clean)
                when (outcome) {
                    is SyncOutcome.Synced -> {
                        _cloudStatusNotice.value = null
                        _statusMessage.value = if (enabled) {
                            "AdSense enabled and saved to Cloud Firestore."
                        } else {
                            "Ads kept hidden until approved."
                        }
                    }

                    is SyncOutcome.QueuedOffline -> {
                        _cloudStatusNotice.value = OFFLINE_NOTICE
                        _statusMessage.value = outcome.message
                    }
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
            result.onSuccess { outcome ->
                when (outcome) {
                    is SyncOutcome.Synced -> {
                        _cloudStatusNotice.value = null
                        _statusMessage.value = "Updated daily traffic metrics for $todayKey."
                    }

                    is SyncOutcome.QueuedOffline -> {
                        _cloudStatusNotice.value = OFFLINE_NOTICE
                        _statusMessage.value = outcome.message
                    }
                }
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
                val result = adminRepo.recordStoryEvent(
                    storyKey = article.storyKey,
                    title = article.title,
                    categoryName = article.category.name,
                    source = article.source,
                    isShare = isShare
                )
                result.onSuccess { outcome ->
                    if (outcome is SyncOutcome.QueuedOffline) {
                        _cloudStatusNotice.value = OFFLINE_NOTICE
                    }
                }
            }
        }
    }

    fun syncLocalStats(snapshot: LocalAnalyticsSnapshot) {
        viewModelScope.launch {
            _isSaving.value = true
            val result = adminRepo.syncLocalAnalyticsToCloud(snapshot)
            result.onSuccess { outcome ->
                when (outcome) {
                    is SyncOutcome.Synced -> {
                        _cloudStatusNotice.value = null
                        _statusMessage.value = "Synced local traffic & top stories to Cloud Firestore."
                    }

                    is SyncOutcome.QueuedOffline -> {
                        _cloudStatusNotice.value = OFFLINE_NOTICE
                        _statusMessage.value = outcome.message
                    }
                }
            }.onFailure { err ->
                if (AdminAnalyticsRepository.isOfflineException(err)) {
                    _cloudStatusNotice.value = OFFLINE_NOTICE
                    _statusMessage.value = "Cloud Firestore is currently offline. Re-enabled network; retry when connected."
                } else {
                    _statusMessage.value = err.localizedMessage ?: "Sync failed. Check connection or permissions."
                }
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
        const val OFFLINE_NOTICE =
            "Cloud Firestore is offline or unreachable right now. Showing local data and queuing updates automatically."
    }
}
