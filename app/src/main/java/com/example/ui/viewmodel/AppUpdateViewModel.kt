package com.example.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.local.LocalPrefsRepository
import com.example.data.remote.ApkDownloadProgress
import com.example.data.remote.AppReleaseInfo
import com.example.data.remote.AppUpdateRepository
import com.example.data.remote.InstallLaunchResult
import com.example.data.remote.UpdateCheckResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data object Checking : AppUpdateUiState
    data object NeedsSourceConfig : AppUpdateUiState
    data class UpToDate(val versionName: String) : AppUpdateUiState
    data class UpdateAvailable(val release: AppReleaseInfo) : AppUpdateUiState
    data class Downloading(
        val release: AppReleaseInfo,
        val progress: ApkDownloadProgress
    ) : AppUpdateUiState
    data class ReadyToInstall(
        val release: AppReleaseInfo,
        val apkFile: File,
        val needsPermissionPrompt: Boolean = false
    ) : AppUpdateUiState
    data class Error(
        val message: String,
        val release: AppReleaseInfo? = null
    ) : AppUpdateUiState
}

class AppUpdateViewModel(
    private val updateRepo: AppUpdateRepository,
    private val prefsRepo: LocalPrefsRepository
) : ViewModel() {

    val updateSourceUrl: StateFlow<String> = prefsRepo.updateSourceUrl
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "")

    private val _uiState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val uiState: StateFlow<AppUpdateUiState> = _uiState.asStateFlow()

    private val _showDialog = MutableStateFlow(false)
    val showDialog: StateFlow<Boolean> = _showDialog.asStateFlow()

    private val _showConfigDialog = MutableStateFlow(false)
    val showConfigDialog: StateFlow<Boolean> = _showConfigDialog.asStateFlow()

    private val _lastCheckSummary = MutableStateFlow("Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
    val lastCheckSummary: StateFlow<String> = _lastCheckSummary.asStateFlow()

    private var didAutoCheck = false

    fun checkOnLaunchIfConfigured() {
        if (didAutoCheck) return
        didAutoCheck = true
        viewModelScope.launch {
            val savedSource = prefsRepo.updateSourceUrl.first().trim()
            if (savedSource.isBlank()) return@launch
            checkForUpdates(isManual = false, sourceOverride = savedSource)
        }
    }

    fun openSourceConfigDialog() {
        _showConfigDialog.value = true
    }

    fun dismissConfigDialog() {
        _showConfigDialog.value = false
    }

    fun saveUpdateSourceAndCheck(rawInput: String) {
        val normalized = updateRepo.normalizeUpdateUrl(rawInput)
        if (normalized.isBlank()) {
            _lastCheckSummary.value = "Enter a GitHub owner/repo or version JSON URL."
            _uiState.value = AppUpdateUiState.Error("Enter a valid GitHub repo (owner/repo) or HTTPS version JSON URL.")
            return
        }
        viewModelScope.launch {
            prefsRepo.setUpdateSourceUrl(normalized)
            _showConfigDialog.value = false
            checkForUpdates(isManual = true, sourceOverride = normalized)
        }
    }

    fun checkForUpdates(isManual: Boolean, sourceOverride: String? = null) {
        viewModelScope.launch {
            val source = (sourceOverride ?: prefsRepo.updateSourceUrl.first()).trim()
            if (source.isBlank()) {
                if (isManual) {
                    _lastCheckSummary.value = "Set your GitHub repo or version JSON URL to check for updates."
                    _uiState.value = AppUpdateUiState.NeedsSourceConfig
                    _showConfigDialog.value = true
                }
                return@launch
            }

            _uiState.value = AppUpdateUiState.Checking
            _lastCheckSummary.value = "Checking for updates..."

            val result = updateRepo.checkForUpdate(source)
            result.onSuccess { checkResult ->
                when (checkResult) {
                    is UpdateCheckResult.UpToDate -> {
                        _uiState.value = AppUpdateUiState.UpToDate(checkResult.currentVersionName)
                        _lastCheckSummary.value = "Up to date (v${checkResult.currentVersionName}, Build ${BuildConfig.VERSION_CODE})"
                    }

                    is UpdateCheckResult.UpdateAvailable -> {
                        val dismissed = prefsRepo.dismissedUpdateVersion.first()
                        _uiState.value = AppUpdateUiState.UpdateAvailable(checkResult.release)
                        _lastCheckSummary.value = "Update available: v${checkResult.release.versionName}"
                        if (isManual || dismissed != checkResult.release.versionKey) {
                            _showDialog.value = true
                        }
                    }
                }
            }.onFailure { err ->
                val message = err.message?.takeIf { it.isNotBlank() } ?: "Unable to check for updates."
                _lastCheckSummary.value = message
                _uiState.value = AppUpdateUiState.Error(message)
            }
        }
    }

    fun dismissUpdateDialogForLater() {
        val current = _uiState.value
        val versionKey = when (current) {
            is AppUpdateUiState.UpdateAvailable -> current.release.versionKey
            is AppUpdateUiState.ReadyToInstall -> current.release.versionKey
            is AppUpdateUiState.Error -> current.release?.versionKey
            else -> null
        }
        _showDialog.value = false
        if (!versionKey.isNullOrBlank()) {
            viewModelScope.launch {
                prefsRepo.setDismissedUpdateVersion(versionKey)
            }
        }
    }

    fun reopenUpdateDialog() {
        if (_uiState.value is AppUpdateUiState.UpdateAvailable ||
            _uiState.value is AppUpdateUiState.ReadyToInstall ||
            _uiState.value is AppUpdateUiState.Downloading
        ) {
            _showDialog.value = true
        }
    }

    fun startDownloadAndInstall(context: Context) {
        val current = _uiState.value
        val release = when (current) {
            is AppUpdateUiState.UpdateAvailable -> current.release
            is AppUpdateUiState.Error -> current.release
            is AppUpdateUiState.ReadyToInstall -> {
                triggerInstall(context, current.release, current.apkFile)
                return
            }
            else -> null
        } ?: return

        viewModelScope.launch {
            _uiState.value = AppUpdateUiState.Downloading(
                release = release,
                progress = ApkDownloadProgress(0L, release.apkSizeBytes)
            )
            val result = updateRepo.downloadApk(context, release) { progress ->
                _uiState.value = AppUpdateUiState.Downloading(release, progress)
            }
            result.onSuccess { apkFile ->
                triggerInstall(context, release, apkFile)
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "APK download failed."
                _lastCheckSummary.value = msg
                _uiState.value = AppUpdateUiState.Error(message = msg, release = release)
            }
        }
    }

    private fun triggerInstall(context: Context, release: AppReleaseInfo, apkFile: File) {
        when (val launchResult = updateRepo.launchApkInstaller(context, apkFile)) {
            is InstallLaunchResult.Launched -> {
                _uiState.value = AppUpdateUiState.ReadyToInstall(
                    release = release,
                    apkFile = apkFile,
                    needsPermissionPrompt = false
                )
            }

            is InstallLaunchResult.NeedsUnknownSourcePermission -> {
                _uiState.value = AppUpdateUiState.ReadyToInstall(
                    release = release,
                    apkFile = apkFile,
                    needsPermissionPrompt = true
                )
                updateRepo.openUnknownSourcesSettings(context)
            }

            is InstallLaunchResult.Failed -> {
                _uiState.value = AppUpdateUiState.Error(
                    message = launchResult.reason,
                    release = release
                )
            }
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        updateRepo.openUnknownSourcesSettings(context)
    }
}
