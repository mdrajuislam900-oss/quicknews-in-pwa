package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.LocalPrefsRepository
import com.example.data.model.DailyAnalyticsDoc
import com.example.data.model.SiteConfigDoc
import com.example.data.model.StoryStatDoc
import com.example.data.model.UiState
import com.example.data.remote.AdminAnalyticsRepository
import com.example.data.remote.SyncOutcome
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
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

    private val _analyticsSourceLabel = MutableStateFlow("Cloud Firestore")
    val analyticsSourceLabel: StateFlow<String> = _analyticsSourceLabel.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _cloudStatusNotice = MutableStateFlow<String?>(null)
    val cloudStatusNotice: StateFlow<String?> = _cloudStatusNotice.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private var streamJobs: List<Job> = emptyList()

    // Separate real cloud sources so Firestore stream emissions never erase valid RTDB counts
    private var latestFirestoreDaily: DailyAnalyticsDoc? = null
    private var latestRtdbDaily: DailyAnalyticsDoc? = null
    private var latestFirestoreStories: List<StoryStatDoc> = emptyList()
    private var latestRtdbStories: List<StoryStatDoc> = emptyList()
    private var lastDiagnosticError: String? = null

    init {
        viewModelScope.launch {
            // Purge any legacy inflated local counters stored by older app builds
            prefsRepo.clearLegacyLocalAnalytics()
            adminRepo.triggerEnableNetwork()
            val verified = adminRepo.checkAdminAccess()
            _isAdminVerified.value = verified
            if (verified) {
                observeAdminStreams()
                performCloudRefresh(isManual = false)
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
                    lastDiagnosticError = null
                    _cloudStatusNotice.value = null
                    UiState.Success(doc)
                }
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing ads config", root)
                    val detail = adminRepo.formatDiagnosticError(root, "Ads stream")
                    lastDiagnosticError = detail
                    _cloudStatusNotice.value = detail
                    if (AdminAnalyticsRepository.isOfflineException(root)) {
                        adminRepo.triggerEnableNetwork()
                    }
                    emit(UiState.Error(detail))
                }
                .collect { _adsConfigState.value = it }
        }

        val dailyJob = viewModelScope.launch {
            adminRepo.observeDailyAnalytics(todayKey)
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing daily analytics", root)
                    val detail = adminRepo.formatDiagnosticError(root, "Analytics stream")
                    lastDiagnosticError = detail
                    _cloudStatusNotice.value = detail
                    if (AdminAnalyticsRepository.isOfflineException(root)) {
                        adminRepo.triggerEnableNetwork()
                    }
                    if (latestRtdbDaily == null) {
                        _dailyAnalyticsState.value = UiState.Error(detail)
                    }
                    recomputeMergedCloudState()
                }
                .collect { doc ->
                    latestFirestoreDaily = doc
                    lastDiagnosticError = null
                    _cloudStatusNotice.value = null
                    recomputeMergedCloudState()
                }
        }

        val storiesJob = viewModelScope.launch {
            adminRepo.observeTopStories()
                .catch { error ->
                    val root = unwrapFirestoreOrThrow(error)
                    Log.w(TAG, "Error observing top stories", root)
                    val detail = adminRepo.formatDiagnosticError(root, "Stories stream")
                    lastDiagnosticError = detail
                    _cloudStatusNotice.value = detail
                    if (AdminAnalyticsRepository.isOfflineException(root)) {
                        adminRepo.triggerEnableNetwork()
                    }
                    if (latestRtdbStories.isEmpty()) {
                        _topStoriesState.value = UiState.Error(detail)
                    }
                    recomputeMergedCloudState()
                }
                .collect { list ->
                    latestFirestoreStories = list
                    lastDiagnosticError = null
                    _cloudStatusNotice.value = null
                    recomputeMergedCloudState()
                }
        }
        streamJobs = listOf(adsJob, dailyJob, storiesJob)
    }

    private fun recomputeMergedCloudState() {
        val mergedDaily = AdminAnalyticsRepository.mergeDailyDocs(
            firestoreDaily = latestFirestoreDaily,
            rtdbDaily = latestRtdbDaily
        )
        val mergedStories = AdminAnalyticsRepository.mergeStoryLists(
            firestoreStories = latestFirestoreStories,
            rtdbStories = latestRtdbStories
        )
        val hasFirestoreData = latestFirestoreDaily != null || latestFirestoreStories.isNotEmpty()
        val hasRtdbData = latestRtdbDaily != null || latestRtdbStories.isNotEmpty()

        _dailyAnalyticsState.value = UiState.Success(mergedDaily)
        _topStoriesState.value = UiState.Success(mergedStories)
        _analyticsSourceLabel.value = AdminAnalyticsRepository.resolveAnalyticsSourceLabel(
            hasFirestoreData = hasFirestoreData,
            hasRtdbData = hasRtdbData,
            hasDiagnosticError = lastDiagnosticError != null
        )
    }

    fun reconnectCloud() {
        viewModelScope.launch {
            _isSaving.value = true
            val probe = adminRepo.probeServerConnection()
            probe.onSuccess { okMsg ->
                lastDiagnosticError = null
                _cloudStatusNotice.value = null
                _statusMessage.value = okMsg
                observeAdminStreams()
                performCloudRefresh(isManual = false)
            }.onFailure { err ->
                val detail = err.message?.takeIf { it.isNotBlank() }
                    ?: adminRepo.formatDiagnosticError(err, "Reconnect failed")
                lastDiagnosticError = detail
                _cloudStatusNotice.value = detail
                _statusMessage.value = detail
            }
            _isSaving.value = false
        }
    }

    fun refreshCloudAnalytics() {
        viewModelScope.launch {
            performCloudRefresh(isManual = true)
        }
    }

    private suspend fun performCloudRefresh(isManual: Boolean) {
        if (isManual) _isSaving.value = true
        val result = adminRepo.fetchRealCloudAnalytics(todayKey)
        result.onSuccess { snapshot ->
            if (snapshot.firestoreDailyRead) {
                latestFirestoreDaily = snapshot.firestoreDaily
            }
            if (snapshot.firestoreStoriesRead) {
                latestFirestoreStories = snapshot.firestoreTopStories
            }
            latestRtdbDaily = snapshot.rtdbDaily
            latestRtdbStories = snapshot.rtdbTopStories
            lastDiagnosticError = snapshot.diagnosticError
            _cloudStatusNotice.value = snapshot.diagnosticError

            recomputeMergedCloudState()
            if (latestFirestoreDaily == null && latestRtdbDaily == null && snapshot.daily != null) {
                _dailyAnalyticsState.value = UiState.Success(snapshot.daily)
            }
            if (latestFirestoreStories.isEmpty() && latestRtdbStories.isEmpty() && snapshot.topStories.isNotEmpty()) {
                _topStoriesState.value = UiState.Success(snapshot.topStories)
            }
            _analyticsSourceLabel.value = snapshot.sourceLabel

            if (isManual) {
                val mergedDaily = (_dailyAnalyticsState.value as? UiState.Success)?.data
                val mergedStories = (_topStoriesState.value as? UiState.Success)?.data.orEmpty()
                _statusMessage.value = when {
                    snapshot.diagnosticError != null && snapshot.rtdbDaily == null && snapshot.rtdbTopStories.isEmpty() ->
                        snapshot.diagnosticError

                    mergedDaily == null && mergedStories.isEmpty() ->
                        "Synced read-only — no reader views recorded yet for $todayKey."

                    else ->
                        "Synced real analytics from ${snapshot.sourceLabel}."
                }
            }
        }.onFailure { err ->
            val detail = err.message?.takeIf { it.isNotBlank() }
                ?: adminRepo.formatDiagnosticError(err, "Sync Cloud failed")
            lastDiagnosticError = detail
            _cloudStatusNotice.value = detail
            if (isManual) {
                _statusMessage.value = detail
            }
        }
        if (isManual) _isSaving.value = false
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
                        lastDiagnosticError = null
                        _cloudStatusNotice.value = null
                        _statusMessage.value = if (enabled) {
                            "AdSense enabled and saved to Cloud Firestore."
                        } else {
                            "Ads kept hidden until approved."
                        }
                    }

                    is SyncOutcome.QueuedOffline -> {
                        lastDiagnosticError = outcome.message
                        _cloudStatusNotice.value = outcome.message
                        _statusMessage.value = outcome.message
                    }
                }
            }.onFailure { err ->
                val detail = err.message?.takeIf { it.isNotBlank() }
                    ?: adminRepo.formatDiagnosticError(err, "Save AdSense failed")
                lastDiagnosticError = detail
                _cloudStatusNotice.value = detail
                _statusMessage.value = detail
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
                        lastDiagnosticError = null
                        _cloudStatusNotice.value = null
                        _statusMessage.value = "Updated daily traffic metrics for $todayKey."
                    }

                    is SyncOutcome.QueuedOffline -> {
                        lastDiagnosticError = outcome.message
                        _cloudStatusNotice.value = outcome.message
                        _statusMessage.value = outcome.message
                    }
                }
            }.onFailure { err ->
                val detail = err.message?.takeIf { it.isNotBlank() }
                    ?: adminRepo.formatDiagnosticError(err, "Update Stats failed")
                lastDiagnosticError = detail
                _cloudStatusNotice.value = detail
                _statusMessage.value = detail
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
