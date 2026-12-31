package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.remote.AppReleaseInfo
import com.example.ui.theme.AnalyticsMonoFont
import com.example.ui.viewmodel.AppUpdateUiState
import java.util.Locale

@Composable
fun AppUpdateDialog(
    state: AppUpdateUiState,
    onDismissLater: () -> Unit,
    onUpdateNow: () -> Unit,
    onOpenPermissionSettings: () -> Unit
) {
    val release: AppReleaseInfo = when (state) {
        is AppUpdateUiState.UpdateAvailable -> state.release
        is AppUpdateUiState.Downloading -> state.release
        is AppUpdateUiState.ReadyToInstall -> state.release
        is AppUpdateUiState.Error -> state.release ?: return
        else -> return
    }

    val isDownloading = state is AppUpdateUiState.Downloading
    val isReady = state is AppUpdateUiState.ReadyToInstall
    val needsPermission = (state as? AppUpdateUiState.ReadyToInstall)?.needsPermissionPrompt == true
    val errorMsg = (state as? AppUpdateUiState.Error)?.message

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismissLater() },
        modifier = Modifier.testTag("app_update_dialog"),
        icon = {
            Icon(
                imageVector = if (isReady) Icons.Rounded.InstallMobile else Icons.Rounded.SystemUpdate,
                contentDescription = "App update available",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (isReady) "Ready to Install" else "Update Available",
                    style = MaterialTheme.typography.headlineSmall
                )
                Spacer(Modifier.height(6.dp))
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} → v${release.versionName}" +
                            (release.versionCode?.let { " (Build $it)" } ?: ""),
                        fontFamily = AnalyticsMonoFont,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Android,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = release.apkFileName,
                                fontFamily = AnalyticsMonoFont,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val meta = buildList {
                                if (release.apkSizeBytes > 0L) add(formatMegabytes(release.apkSizeBytes))
                                if (release.publishedAt.isNotBlank()) add(release.publishedAt)
                                add("Direct APK • In-place update")
                            }.joinToString(" • ")
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Text(
                    text = "What's New",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp, max = 180.dp)
                ) {
                    Text(
                        text = release.changelog,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }

                if (state is AppUpdateUiState.Downloading) {
                    val progress = state.progress
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (progress.percent >= 0) {
                            LinearProgressIndicator(
                                progress = { progress.percent / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_download_progress")
                            )
                            Text(
                                text = "Downloading APK… ${progress.percent}% (${formatMegabytes(progress.bytesDownloaded)} / ${formatMegabytes(progress.totalBytes)})",
                                fontFamily = AnalyticsMonoFont,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_download_progress")
                            )
                            Text(
                                text = "Downloading APK… ${formatMegabytes(progress.bytesDownloaded)}",
                                fontFamily = AnalyticsMonoFont,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                if (needsPermission) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "Allow \"Install unknown apps\" for QuickNews IN, then tap Install APK to update without uninstalling.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            TextButton(
                                onClick = onOpenPermissionSettings,
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Open Install Permission Settings")
                            }
                        }
                    }
                }

                if (!errorMsg.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = "Update error",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = errorMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onUpdateNow,
                enabled = !isDownloading,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("update_now_button")
            ) {
                Icon(
                    imageVector = if (isReady) Icons.Rounded.InstallMobile else Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        isDownloading -> "Downloading…"
                        isReady -> "Install APK"
                        else -> "Update Now"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissLater,
                enabled = !isDownloading,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("update_later_button")
            ) {
                Text("Later")
            }
        }
    )
}

@Composable
fun UpdateSourceConfigDialog(
    initialSource: String,
    onDismiss: () -> Unit,
    onSaveAndCheck: (String) -> Unit
) {
    var draft by remember(initialSource) { mutableStateOf(initialSource) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("update_source_config_dialog"),
        title = { Text("Configure Update Source") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter your GitHub repository (e.g. username/QuickNews-IN), a Releases API URL, or a direct HTTPS version.json URL.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 300) draft = it },
                    label = { Text("GitHub Repo or Version JSON URL") },
                    placeholder = { Text("owner/repo or https://.../version.json") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("update_source_input")
                )
                Text(
                    text = "Only direct .apk release assets are downloaded (never .zip archives).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSaveAndCheck(draft) },
                enabled = draft.trim().isNotBlank(),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("save_update_source_button")
            ) {
                Text("Save & Check")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

private fun formatMegabytes(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb.coerceAtLeast(0.0))
}
