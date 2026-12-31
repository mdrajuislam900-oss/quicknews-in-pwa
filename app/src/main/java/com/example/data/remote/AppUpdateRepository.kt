package com.example.data.remote

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

data class AppReleaseInfo(
    val versionName: String,
    val versionCode: Int?,
    val changelog: String,
    val apkUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val publishedAt: String = ""
) {
    val versionKey: String
        get() = "${versionName.trim()}_${versionCode ?: 0}"
}

data class ApkDownloadProgress(
    val bytesDownloaded: Long,
    val totalBytes: Long
) {
    val percent: Int
        get() = if (totalBytes > 0L) {
            ((bytesDownloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
        } else {
            -1
        }
}

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: AppReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersionName: String, val latestVersionName: String) : UpdateCheckResult
}

sealed interface InstallLaunchResult {
    data object Launched : InstallLaunchResult
    data object NeedsUnknownSourcePermission : InstallLaunchResult
    data class Failed(val reason: String) : InstallLaunchResult
}

class AppUpdateRepository(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    fun normalizeUpdateUrl(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return ""

        // Allow shorthand "owner/repo"
        val ownerRepoRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        if (ownerRepoRegex.matches(trimmed)) {
            return "https://api.github.com/repos/$trimmed/releases/latest"
        }

        // Convert standard GitHub repo or releases URL into GitHub Releases latest API endpoint
        val githubRegex = Regex("^https?://(?:www\\.)?github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?(?:/releases.*)?/?$")
        githubRegex.matchEntire(trimmed)?.let { match ->
            val owner = match.groupValues[1]
            val repo = match.groupValues[2]
            return "https://api.github.com/repos/$owner/$repo/releases/latest"
        }

        return trimmed
    }

    suspend fun checkForUpdate(rawSourceUrl: String): Result<UpdateCheckResult> = withContext(Dispatchers.IO) {
        try {
            val endpoint = normalizeUpdateUrl(rawSourceUrl)
            require(endpoint.startsWith("https://", ignoreCase = true)) {
                "Update source must be an HTTPS GitHub repo (owner/repo), Releases API URL, or version JSON URL."
            }

            val request = Request.Builder()
                .url(endpoint)
                .header("Accept", "application/vnd.github+json, application/json")
                .header("User-Agent", "QuickNewsIN-Admin/${BuildConfig.VERSION_NAME}")
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val hint = when (response.code) {
                        404 -> "Release or version JSON not found (HTTP 404). Make sure at least one published GitHub Release exists."
                        403 -> "GitHub API rate limit or access denied (HTTP 403)."
                        else -> "Update server returned HTTP ${response.code}."
                    }
                    return@withContext Result.failure(IllegalStateException(hint))
                }

                val json = JSONObject(body)
                val release = if (json.has("tag_name") && json.has("assets")) {
                    parseGitHubRelease(json)
                } else {
                    parseVersionJson(json)
                }

                val newer = isRemoteNewer(
                    remoteVersionCode = release.versionCode,
                    remoteVersionName = release.versionName,
                    localVersionCode = BuildConfig.VERSION_CODE,
                    localVersionName = BuildConfig.VERSION_NAME
                )

                if (newer) {
                    Result.success(UpdateCheckResult.UpdateAvailable(release))
                } else {
                    Result.success(
                        UpdateCheckResult.UpToDate(
                            currentVersionName = BuildConfig.VERSION_NAME,
                            latestVersionName = release.versionName
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    e.message?.takeIf { it.isNotBlank() } ?: "Failed to check for updates.",
                    e
                )
            )
        }
    }

    private fun parseGitHubRelease(json: JSONObject): AppReleaseInfo {
        val tagName = json.optString("tag_name").trim()
        val displayTitle = json.optString("name").trim()
        val versionName = tagName.ifBlank { displayTitle }.removePrefix("v").removePrefix("V")
        require(versionName.isNotBlank()) { "GitHub release is missing tag_name/version." }

        val changelog = json.optString("body").trim()
            .ifBlank { "Bug fixes, stability improvements, and performance updates." }
        val publishedAt = json.optString("published_at").trim().take(10)

        val assets = json.optJSONArray("assets")
            ?: throw IllegalStateException("GitHub release has no downloadable assets.")

        var selectedUrl = ""
        var selectedName = ""
        var selectedSize = 0L

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").trim()
            val url = asset.optString("browser_download_url").trim()
            val size = asset.optLong("size", 0L)
            if (!isDirectApkUrl(name) && !isDirectApkUrl(url)) continue
            if (!url.startsWith("https://", ignoreCase = true)) continue

            val isPreferred = name.contains("quicknews", ignoreCase = true) ||
                name.contains("debug", ignoreCase = true) ||
                selectedUrl.isBlank()
            if (isPreferred) {
                selectedUrl = url
                selectedName = name.ifBlank { "QuickNewsIN-$versionName.apk" }
                selectedSize = size
                if (name.contains("quicknews", ignoreCase = true)) break
            }
        }

        if (selectedUrl.isBlank()) {
            throw IllegalStateException(
                "No direct .apk asset found in release $tagName. Attach the compiled .apk directly (not a .zip archive)."
            )
        }

        val parsedCode = extractOptionalVersionCode(json, changelog)
        return AppReleaseInfo(
            versionName = versionName,
            versionCode = parsedCode,
            changelog = changelog,
            apkUrl = selectedUrl,
            apkFileName = selectedName,
            apkSizeBytes = selectedSize,
            publishedAt = publishedAt
        )
    }

    private fun parseVersionJson(json: JSONObject): AppReleaseInfo {
        val versionName = json.optString("versionName")
            .ifBlank { json.optString("version") }
            .ifBlank { json.optString("tag_name") }
            .trim()
            .removePrefix("v")
            .removePrefix("V")
        require(versionName.isNotBlank()) { "Version JSON must include a versionName field." }

        val versionCode = when {
            json.has("versionCode") -> json.optInt("versionCode", 0).takeIf { it > 0 }
            json.has("buildNumber") -> json.optInt("buildNumber", 0).takeIf { it > 0 }
            else -> null
        }

        val apkUrl = json.optString("apkUrl")
            .ifBlank { json.optString("downloadUrl") }
            .ifBlank { json.optString("url") }
            .trim()

        require(apkUrl.startsWith("https://", ignoreCase = true)) {
            "Version JSON must provide an HTTPS direct .apk URL."
        }
        require(isDirectApkUrl(apkUrl)) {
            "Update URL must point directly to an .apk file (not a .zip or archive)."
        }

        val changelog = json.optString("changelog")
            .ifBlank { json.optString("releaseNotes") }
            .ifBlank { json.optString("notes") }
            .trim()
            .ifBlank { "Bug fixes and improvements." }

        val fileName = apkUrl.substringAfterLast('/').substringBefore('?').ifBlank {
            "QuickNewsIN-$versionName.apk"
        }

        return AppReleaseInfo(
            versionName = versionName,
            versionCode = versionCode,
            changelog = changelog,
            apkUrl = apkUrl,
            apkFileName = fileName,
            apkSizeBytes = json.optLong("apkSizeBytes", 0L),
            publishedAt = json.optString("publishedAt").trim().take(10)
        )
    }

    private fun extractOptionalVersionCode(json: JSONObject, body: String): Int? {
        if (json.has("versionCode")) {
            val code = json.optInt("versionCode", 0)
            if (code > 0) return code
        }
        val match = Regex("versionCode\\s*[:=]\\s*(\\d+)", RegexOption.IGNORE_CASE).find(body)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    suspend fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (ApkDownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            require(release.apkUrl.startsWith("https://", ignoreCase = true)) {
                "APK download URL must use HTTPS."
            }
            require(isDirectApkUrl(release.apkUrl) || isDirectApkUrl(release.apkFileName)) {
                "Refusing to download non-APK file (${release.apkFileName}). Only direct .apk files are supported."
            }

            val updatesDir = File(context.applicationContext.cacheDir, "updates").apply {
                mkdirs()
                // Remove old cached APKs to keep storage clean
                listFiles()?.forEach { old ->
                    if (old.isFile && (old.name.endsWith(".apk") || old.name.endsWith(".part"))) {
                        old.delete()
                    }
                }
            }

            val safeName = release.apkFileName
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .let { if (it.lowercase(Locale.ROOT).endsWith(".apk")) it else "$it.apk" }
            val tempFile = File(updatesDir, "$safeName.part")
            val finalFile = File(updatesDir, safeName)

            val request = Request.Builder()
                .url(release.apkUrl)
                .header("Accept", "application/vnd.android.package-archive, application/octet-stream")
                .header("User-Agent", "QuickNewsIN-Admin/${BuildConfig.VERSION_NAME}")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("APK download failed with HTTP ${response.code}.")
                    )
                }

                val body = response.body
                    ?: return@withContext Result.failure(IllegalStateException("Empty APK response body."))
                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                if (contentType.contains("text/html")) {
                    return@withContext Result.failure(
                        IllegalStateException("Download link returned a webpage (HTML) instead of a direct .apk file.")
                    )
                }

                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                var downloaded = 0L
                var lastEmit = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                lastEmit = now
                                onProgress(ApkDownloadProgress(downloaded, totalBytes))
                            }
                        }
                        output.flush()
                    }
                }

                if (!tempFile.exists() || tempFile.length() < 4096L) {
                    tempFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException("Downloaded APK is incomplete or too small.")
                    )
                }

                // Verify APK container magic bytes ('PK\x03\x04')
                val header = ByteArray(4)
                tempFile.inputStream().use { it.read(header) }
                val isValidApkHeader = header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
                if (!isValidApkHeader) {
                    tempFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException("Downloaded file is not a valid Android APK package.")
                    )
                }

                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(ApkDownloadProgress(finalFile.length(), finalFile.length()))
                Result.success(finalFile)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    e.message?.takeIf { it.isNotBlank() } ?: "APK download failed.",
                    e
                )
            )
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.exists()) {
            return InstallLaunchResult.Failed("Downloaded APK file was not found.")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            return InstallLaunchResult.NeedsUnknownSourcePermission
        }
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            InstallLaunchResult.Launched
        } catch (e: Exception) {
            InstallLaunchResult.Failed(e.localizedMessage ?: "Unable to launch package installer.")
        }
    }

    fun openUnknownSourcesSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }
    }

    companion object {
        fun isDirectApkUrl(value: String): Boolean {
            val clean = value.substringBefore('?').substringBefore('#').trim().lowercase(Locale.ROOT)
            return clean.endsWith(".apk") && !clean.endsWith(".zip")
        }

        fun isRemoteNewer(
            remoteVersionCode: Int?,
            remoteVersionName: String,
            localVersionCode: Int,
            localVersionName: String
        ): Boolean {
            if (remoteVersionCode != null && remoteVersionCode > 0) {
                return remoteVersionCode > localVersionCode
            }
            val remoteParts = parseNumericVersionParts(remoteVersionName)
            val localParts = parseNumericVersionParts(localVersionName)
            if (remoteParts.isEmpty() || localParts.isEmpty()) {
                return remoteVersionName.trim() != localVersionName.trim() &&
                    remoteVersionName.isNotBlank()
            }
            val maxLen = maxOf(remoteParts.size, localParts.size)
            for (i in 0 until maxLen) {
                val r = remoteParts.getOrElse(i) { 0 }
                val l = localParts.getOrElse(i) { 0 }
                if (r != l) return r > l
            }
            return false
        }

        private fun parseNumericVersionParts(version: String): List<Int> {
            val cleaned = version.trim().removePrefix("v").removePrefix("V")
                .substringBefore('-')
                .substringBefore('+')
            return cleaned.split('.').mapNotNull { it.trim().toIntOrNull() }
        }
    }
}
