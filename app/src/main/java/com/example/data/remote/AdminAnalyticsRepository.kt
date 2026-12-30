package com.example.data.remote

import android.content.Context
import android.util.Log
import com.example.data.model.DailyAnalyticsDoc
import com.example.data.model.LocalAnalyticsSnapshot
import com.example.data.model.SiteConfigDoc
import com.example.data.model.StoryStatDoc
import com.example.data.model.UserBookmarkDoc
import com.google.android.gms.tasks.Task
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

sealed interface SyncOutcome {
    data object Synced : SyncOutcome
    data class QueuedOffline(val message: String) : SyncOutcome
}

class AdminAnalyticsRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirestoreProvider.getDatabase(context.applicationContext)
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Please sign in with Google before accessing Firestore.")
    }

    fun triggerEnableNetwork() {
        FirestoreProvider.triggerEnableNetwork(db)
    }

    suspend fun ensureNetworkEnabled(timeoutMs: Long = ENABLE_NETWORK_TIMEOUT_MS): Boolean {
        return FirestoreProvider.ensureNetworkEnabled(db, timeoutMs)
    }

    fun isCurrentUserBootstrappedAdmin(): Boolean {
        val user = auth.currentUser ?: return false
        return user.email?.trim().equals(ADMIN_EMAIL.trim(), ignoreCase = true) && user.isEmailVerified
    }

    suspend fun checkAdminAccess(): Boolean {
        val user = auth.currentUser ?: return false
        if (isCurrentUserBootstrappedAdmin()) {
            triggerEnableNetwork()
            return true
        }
        ensureNetworkEnabled()
        val path = "$COLLECTION_ADMINS/${user.uid}"
        return try {
            val snap = getDocumentOrCache(
                docRef = db.collection(COLLECTION_ADMINS).document(user.uid),
                path = path
            )
            snap?.exists() == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            false
        }
    }

    fun observeAdsConfig(): Flow<SiteConfigDoc?> = flow {
        val uid = requireUserId()
        triggerEnableNetwork()
        val path = "$COLLECTION_SITE_CONFIG/$DOC_ADS_SETTINGS"
        emitAll(
            db.collection(COLLECTION_SITE_CONFIG).document(DOC_ADS_SETTINGS)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        SiteConfigDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    fun observeDailyAnalytics(dateKey: String): Flow<DailyAnalyticsDoc?> = flow {
        val uid = requireUserId()
        triggerEnableNetwork()
        val path = "$COLLECTION_ANALYTICS_DAILY/$dateKey"
        emitAll(
            db.collection(COLLECTION_ANALYTICS_DAILY).document(dateKey)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        DailyAnalyticsDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    fun observeTopStories(): Flow<List<StoryStatDoc>> = flow {
        val uid = requireUserId()
        triggerEnableNetwork()
        emitAll(
            db.collection(COLLECTION_STORY_STATS)
                .orderBy("views", Query.Direction.DESCENDING)
                .limit(10)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StoryStatDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, COLLECTION_STORY_STATS, uid)
                    throw error
                }
        )
    }

    fun observeUserBookmarks(userId: String): Flow<List<UserBookmarkDoc>> = flow {
        triggerEnableNetwork()
        val path = "users/$userId/bookmarks"
        emitAll(
            db.collection("users").document(userId).collection("bookmarks")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        UserBookmarkDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    suspend fun saveAdsConfig(adsEnabled: Boolean, adsenseClientId: String): Result<SyncOutcome> {
        val path = "$COLLECTION_SITE_CONFIG/$DOC_ADS_SETTINGS"
        return try {
            val uid = requireUserId()
            val cleanClientId = adsenseClientId.trim()
            require(cleanClientId.length <= 64) { "AdSense Client ID must be 64 characters or fewer." }
            val networkReady = ensureNetworkEnabled()
            val docRef = db.collection(COLLECTION_SITE_CONFIG).document(DOC_ADS_SETTINGS)
            val existing = getDocumentOrCache(docRef, path)
            val task = if (existing != null && existing.exists()) {
                docRef.update(
                    mapOf(
                        "adsEnabled" to adsEnabled,
                        "adsenseClientId" to cleanClientId,
                        "updatedBy" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                docRef.set(
                    mapOf(
                        "adsEnabled" to adsEnabled,
                        "adsenseClientId" to cleanClientId,
                        "updatedBy" to uid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            val outcome = awaitWriteWithOfflineFallback(
                task = task,
                networkInitiallyReady = networkReady && existing != null,
                offlineMessage = "AdSense settings saved locally — queued to sync when Cloud Firestore is online."
            )
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun syncLocalAnalyticsToCloud(local: LocalAnalyticsSnapshot): Result<SyncOutcome> {
        val dateKey = local.dateKey.ifBlank { "2026-12-30" }
        val dailyPath = "$COLLECTION_ANALYTICS_DAILY/$dateKey"
        return try {
            val uid = requireUserId()
            val networkReady = ensureNetworkEnabled()
            var anyQueuedOffline = !networkReady

            val dailyRef = db.collection(COLLECTION_ANALYTICS_DAILY).document(dateKey)
            val existingDaily = getDocumentOrCache(dailyRef, dailyPath)
            if (existingDaily == null) {
                anyQueuedOffline = true
            }

            val dailyTask = if (existingDaily != null && existingDaily.exists()) {
                val cloudTotal = (existingDaily.getLong("totalViews") ?: 0L).coerceAtLeast(local.totalViews)
                val cloudVisits = (existingDaily.getLong("todayVisits") ?: 0L).coerceAtLeast(local.todayVisits)
                val cloudTop = (existingDaily.getLong("topNewsViews") ?: 0L).coerceAtLeast(local.topNewsViews)
                val cloudWb = (existingDaily.getLong("wbViews") ?: 0L).coerceAtLeast(local.wbViews)
                val cloudJobs = (existingDaily.getLong("jobsViews") ?: 0L).coerceAtLeast(local.jobsViews)
                val cloudIndia = (existingDaily.getLong("indiaViews") ?: 0L).coerceAtLeast(local.indiaViews)
                val cloudGlobal = (existingDaily.getLong("globalViews") ?: 0L).coerceAtLeast(local.globalViews)
                dailyRef.update(
                    mapOf(
                        "totalViews" to cloudTotal,
                        "todayVisits" to cloudVisits,
                        "topNewsViews" to cloudTop,
                        "wbViews" to cloudWb,
                        "jobsViews" to cloudJobs,
                        "indiaViews" to cloudIndia,
                        "globalViews" to cloudGlobal,
                        "updatedBy" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                dailyRef.set(
                    mapOf(
                        "dateKey" to dateKey,
                        "totalViews" to local.totalViews,
                        "todayVisits" to local.todayVisits,
                        "topNewsViews" to local.topNewsViews,
                        "wbViews" to local.wbViews,
                        "jobsViews" to local.jobsViews,
                        "indiaViews" to local.indiaViews,
                        "globalViews" to local.globalViews,
                        "updatedBy" to uid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            val dailyOutcome = awaitWriteWithOfflineFallback(
                task = dailyTask,
                networkInitiallyReady = networkReady && existingDaily != null,
                offlineMessage = "Saved offline — queued to sync automatically when Cloud Firestore reconnects."
            )
            if (dailyOutcome is SyncOutcome.QueuedOffline) {
                anyQueuedOffline = true
            }

            // Sync top 10 clicked stories
            for (story in local.topStories.take(10)) {
                val safeKey = story.storyKey.replace(Regex("[^a-zA-Z0-9_\\-]"), "").take(64)
                if (safeKey.isBlank()) continue
                val storyPath = "$COLLECTION_STORY_STATS/$safeKey"
                val storyRef = db.collection(COLLECTION_STORY_STATS).document(safeKey)
                val existingStory = getDocumentOrCache(storyRef, storyPath)
                if (existingStory == null) {
                    anyQueuedOffline = true
                }

                val storyTask = if (existingStory != null && existingStory.exists()) {
                    val mergedViews = (existingStory.getLong("views") ?: 0L).coerceAtLeast(story.views)
                    val mergedShares = (existingStory.getLong("shares") ?: 0L).coerceAtLeast(story.shares)
                    storyRef.update(
                        mapOf(
                            "title" to story.title.take(220),
                            "category" to story.category.name,
                            "source" to story.source.ifBlank { "QuickNews IN" }.take(100),
                            "views" to mergedViews,
                            "shares" to mergedShares,
                            "updatedBy" to uid,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    storyRef.set(
                        mapOf(
                            "storyKey" to safeKey,
                            "title" to story.title.take(220),
                            "category" to story.category.name,
                            "source" to story.source.ifBlank { "QuickNews IN" }.take(100),
                            "views" to story.views,
                            "shares" to story.shares,
                            "updatedBy" to uid,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }

                val storyOutcome = awaitWriteWithOfflineFallback(
                    task = storyTask,
                    networkInitiallyReady = networkReady && existingStory != null,
                    offlineMessage = "Saved offline — queued to sync automatically when Cloud Firestore reconnects."
                )
                if (storyOutcome is SyncOutcome.QueuedOffline) {
                    anyQueuedOffline = true
                }
            }

            if (anyQueuedOffline) {
                Result.success(
                    SyncOutcome.QueuedOffline(
                        "Cloud Firestore is currently unreachable. Updates are queued locally and will auto-sync once connected."
                    )
                )
            } else {
                Result.success(SyncOutcome.Synced)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, dailyPath)
            Result.failure(e)
        }
    }

    suspend fun saveManualDailyAnalytics(
        dateKey: String,
        totalViews: Long,
        todayVisits: Long,
        topNewsViews: Long,
        wbViews: Long,
        jobsViews: Long,
        indiaViews: Long,
        globalViews: Long
    ): Result<SyncOutcome> {
        val dailyPath = "$COLLECTION_ANALYTICS_DAILY/$dateKey"
        return try {
            val uid = requireUserId()
            val safeTotal = totalViews.coerceAtLeast(0L)
            val safeVisits = todayVisits.coerceAtLeast(0L)
            val safeTop = topNewsViews.coerceAtLeast(0L)
            val safeWb = wbViews.coerceAtLeast(0L)
            val safeJobs = jobsViews.coerceAtLeast(0L)
            val safeIndia = indiaViews.coerceAtLeast(0L)
            val safeGlobal = globalViews.coerceAtLeast(0L)

            val networkReady = ensureNetworkEnabled()
            val docRef = db.collection(COLLECTION_ANALYTICS_DAILY).document(dateKey)
            val existing = getDocumentOrCache(docRef, dailyPath)
            val task = if (existing != null && existing.exists()) {
                docRef.update(
                    mapOf(
                        "totalViews" to safeTotal,
                        "todayVisits" to safeVisits,
                        "topNewsViews" to safeTop,
                        "wbViews" to safeWb,
                        "jobsViews" to safeJobs,
                        "indiaViews" to safeIndia,
                        "globalViews" to safeGlobal,
                        "updatedBy" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                docRef.set(
                    mapOf(
                        "dateKey" to dateKey,
                        "totalViews" to safeTotal,
                        "todayVisits" to safeVisits,
                        "topNewsViews" to safeTop,
                        "wbViews" to safeWb,
                        "jobsViews" to safeJobs,
                        "indiaViews" to safeIndia,
                        "globalViews" to safeGlobal,
                        "updatedBy" to uid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            val outcome = awaitWriteWithOfflineFallback(
                task = task,
                networkInitiallyReady = networkReady && existing != null,
                offlineMessage = "Stats saved locally for $dateKey — queued to sync when Cloud Firestore is online."
            )
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, dailyPath)
            Result.failure(e)
        }
    }

    suspend fun recordStoryEvent(
        storyKey: String,
        title: String,
        categoryName: String,
        source: String,
        isShare: Boolean
    ): Result<SyncOutcome> {
        val safeKey = storyKey.replace(Regex("[^a-zA-Z0-9_\\-]"), "").take(64)
        if (safeKey.isBlank()) return Result.success(SyncOutcome.Synced)
        val path = "$COLLECTION_STORY_STATS/$safeKey"
        return try {
            val uid = requireUserId()
            triggerEnableNetwork()
            val storyRef = db.collection(COLLECTION_STORY_STATS).document(safeKey)
            val existing = getDocumentOrCache(storyRef, path)
            val task = if (existing != null && existing.exists()) {
                val views = (existing.getLong("views") ?: 0L) + if (isShare) 0L else 1L
                val shares = (existing.getLong("shares") ?: 0L) + if (isShare) 1L else 0L
                storyRef.update(
                    mapOf(
                        "title" to title.take(220),
                        "category" to categoryName,
                        "source" to source.ifBlank { "QuickNews IN" }.take(100),
                        "views" to views,
                        "shares" to shares,
                        "updatedBy" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                storyRef.set(
                    mapOf(
                        "storyKey" to safeKey,
                        "title" to title.take(220),
                        "category" to categoryName,
                        "source" to source.ifBlank { "QuickNews IN" }.take(100),
                        "views" to 1L,
                        "shares" to if (isShare) 1L else 0L,
                        "updatedBy" to uid,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            val outcome = awaitWriteWithOfflineFallback(
                task = task,
                networkInitiallyReady = existing != null,
                offlineMessage = "Story activity queued offline and will sync when connected."
            )
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    /**
     * Reads from Source.DEFAULT with a short timeout; if the client is offline or
     * unreachable on initial fetch, gracefully falls back to Source.CACHE and
     * returns null when uncached instead of throwing an offline failure.
     */
    private suspend fun getDocumentOrCache(
        docRef: DocumentReference,
        path: String
    ): DocumentSnapshot? {
        return try {
            val result = withTimeoutOrNull(READ_TIMEOUT_MS) {
                docRef.get(Source.DEFAULT).await()
            }
            if (result != null) {
                result
            } else {
                Log.w(TAG, "Read timed out for $path; checking local Firestore cache.")
                readFromCacheOrNull(docRef, path)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isOfflineException(e)) {
                Log.w(TAG, "Firestore offline during get($path): ${e.message}. Falling back to cache.")
                readFromCacheOrNull(docRef, path)
            } else {
                throw e
            }
        }
    }

    private suspend fun readFromCacheOrNull(
        docRef: DocumentReference,
        path: String
    ): DocumentSnapshot? {
        return try {
            docRef.get(Source.CACHE).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "No cached document available for $path: ${e.message}")
            null
        }
    }

    /**
     * Awaits server ACK for a bounded duration so writes never hang indefinitely
     * when offline. Firestore automatically keeps pending writes in persistent
     * cache and flushes them as soon as the network is back.
     */
    private suspend fun awaitWriteWithOfflineFallback(
        task: Task<Void>,
        networkInitiallyReady: Boolean,
        offlineMessage: String
    ): SyncOutcome {
        val ackTimeout = if (networkInitiallyReady) WRITE_ACK_TIMEOUT_MS else OFFLINE_WRITE_WAIT_MS
        return try {
            val acked = withTimeoutOrNull(ackTimeout) {
                task.await()
                true
            }
            if (acked == true) {
                SyncOutcome.Synced
            } else {
                Log.w(TAG, "Write queued locally (ACK pending beyond ${ackTimeout}ms).")
                SyncOutcome.QueuedOffline(offlineMessage)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isOfflineException(e)) {
                Log.w(TAG, "Write deferred while offline: ${e.message}")
                SyncOutcome.QueuedOffline(offlineMessage)
            } else {
                throw e
            }
        }
    }

    private fun logStreamError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        uid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }

    companion object {
        private const val TAG = "AdminAnalyticsRepo"
        private const val ENABLE_NETWORK_TIMEOUT_MS = 6_000L
        private const val READ_TIMEOUT_MS = 7_500L
        private const val WRITE_ACK_TIMEOUT_MS = 9_000L
        private const val OFFLINE_WRITE_WAIT_MS = 1_500L

        const val ADMIN_EMAIL = "mdrajuislam900@gmail.com"
        const val COLLECTION_ADMINS = "admins"
        const val COLLECTION_SITE_CONFIG = "site_config"
        const val DOC_ADS_SETTINGS = "ads_settings"
        const val COLLECTION_ANALYTICS_DAILY = "analytics_daily"
        const val COLLECTION_STORY_STATS = "story_stats"

        fun isOfflineException(error: Throwable): Boolean {
            val root = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (root != null) {
                if (root.code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                    root.code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
                ) {
                    return true
                }
            }
            val msg = (root?.message ?: error.message).orEmpty().lowercase()
            return msg.contains("client is offline") ||
                msg.contains("offline") ||
                msg.contains("unavailable") ||
                msg.contains("failed to get document")
        }
    }
}
