package com.example.data.remote

import android.content.Context
import android.util.Log
import com.example.data.model.DailyAnalyticsDoc
import com.example.data.model.NewsCategory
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

data class CloudAnalyticsSnapshot(
    val daily: DailyAnalyticsDoc?,
    val topStories: List<StoryStatDoc>,
    val firestoreDaily: DailyAnalyticsDoc?,
    val firestoreTopStories: List<StoryStatDoc>,
    val rtdbDaily: DailyAnalyticsDoc?,
    val rtdbTopStories: List<StoryStatDoc>,
    val firestoreDailyRead: Boolean,
    val firestoreStoriesRead: Boolean,
    val sourceLabel: String,
    val diagnosticError: String? = null
)

private data class ReadResult(
    val snapshot: DocumentSnapshot?,
    val diagnosticError: String? = null
)

class AdminAnalyticsRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
    private val rtdbReader: RtdbAnalyticsReader = RtdbAnalyticsReader(auth)
) {
    constructor(context: Context) : this(
        FirestoreProvider.getDatabase(context.applicationContext)
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Please sign in with Google before accessing Firestore.")
    }

    fun currentConnectionContext(): String {
        val projectId = FirestoreProvider.getProjectId(db)
        val databaseId = FirestoreProvider.getDatabaseId(db)
        val user = auth.currentUser
        val authDesc = if (user == null) {
            "signed-out"
        } else {
            "${user.email?.trim().orEmpty().ifBlank { user.uid }} (verified=${user.isEmailVerified})"
        }
        return "project=$projectId | db=$databaseId | auth=$authDesc"
    }

    fun formatDiagnosticError(error: Throwable, actionLabel: String): String {
        val root = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
            ?: error
        val codeLabel = (root as? FirebaseFirestoreException)?.code?.name
            ?: root.javaClass.simpleName
        val rawMessage = root.message?.trim().orEmpty().ifBlank { "No error message returned" }
        return "$actionLabel [$codeLabel]: $rawMessage | ${currentConnectionContext()}"
    }

    fun triggerEnableNetwork() {
        FirestoreProvider.triggerEnableNetwork(db)
    }

    suspend fun ensureNetworkEnabled(timeoutMs: Long = ENABLE_NETWORK_TIMEOUT_MS): NetworkEnableResult {
        return FirestoreProvider.ensureNetworkEnabled(db, timeoutMs)
    }

    /**
     * Performs a real Source.SERVER probe so Reconnect exposes the exact Firestore/Auth
     * error code, message, project ID, database ID, and auth verification claim.
     */
    suspend fun probeServerConnection(): Result<String> {
        val path = "$COLLECTION_SITE_CONFIG/$DOC_ADS_SETTINGS"
        return try {
            requireUserId()
            val netResult = ensureNetworkEnabled()
            val docRef = db.collection(COLLECTION_SITE_CONFIG).document(DOC_ADS_SETTINGS)
            val probeSnap = withTimeoutOrNull(READ_TIMEOUT_MS) {
                docRef.get(Source.SERVER).await()
            }
            if (probeSnap != null) {
                val status = if (probeSnap.exists()) "found $path" else "reached server ($path empty)"
                Result.success("Connected ($status) | ${currentConnectionContext()}")
            } else {
                val reason = netResult.detail ?: "Server read timed out after ${READ_TIMEOUT_MS}ms"
                val detail = "Reconnect [DEADLINE_EXCEEDED]: $reason | ${currentConnectionContext()}"
                Log.w(TAG, detail)
                Result.failure(IllegalStateException(detail))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            val detail = formatDiagnosticError(e, "Reconnect failed")
            Result.failure(IllegalStateException(detail, e))
        }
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
            val read = getDocumentOrCache(
                docRef = db.collection(COLLECTION_ADMINS).document(user.uid),
                path = path
            )
            read.snapshot?.exists() == true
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
                        .filter { it.views > 0L || it.shares > 0L }
                        .sortedByDescending { it.views * 10L + it.shares }
                }
                .catch { error ->
                    logStreamError(error, OperationType.LIST, COLLECTION_STORY_STATS, uid)
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr?.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
                        val fallback = db.collection(COLLECTION_STORY_STATS)
                            .limit(20)
                            .get(Source.DEFAULT)
                            .await()
                            .toObjects(
                                StoryStatDoc::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            )
                            .filter { it.views > 0L || it.shares > 0L }
                            .sortedByDescending { it.views * 10L + it.shares }
                            .take(15)
                        emit(fallback)
                    } else {
                        throw error
                    }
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
            val netResult = ensureNetworkEnabled()
            val docRef = db.collection(COLLECTION_SITE_CONFIG).document(DOC_ADS_SETTINGS)
            val read = getDocumentOrCache(docRef, path)
            val existing = read.snapshot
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
            val reason = read.diagnosticError ?: netResult.detail
            val outcome = awaitWriteWithOfflineFallback(
                task = task,
                actionLabel = "Save AdSense",
                networkInitiallyReady = netResult.enabled && existing != null && read.diagnosticError == null,
                initialDiagnostic = reason
            )
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(IllegalStateException(formatDiagnosticError(e, "Save AdSense failed"), e))
        }
    }

    /**
     * Strictly read-only sync: fetches real analytics stored in Cloud Firestore
     * (analytics_daily/{dateKey}, story_stats) and Firebase Realtime Database
     * (analytics_daily/{dateKey}, news_stats). Never writes or increments counters.
     */
    suspend fun fetchRealCloudAnalytics(dateKey: String): Result<CloudAnalyticsSnapshot> {
        val safeDate = dateKey.ifBlank { "2026-12-30" }
        val dailyPath = "$COLLECTION_ANALYTICS_DAILY/$safeDate"
        return try {
            requireUserId()
            val netResult = ensureNetworkEnabled()
            var diagnosticError: String? = null
            var serverReachable = true

            // 1. Read Firestore analytics_daily/{dateKey}
            val dailyRef = db.collection(COLLECTION_ANALYTICS_DAILY).document(safeDate)
            val fsDailyRead = try {
                val serverSnap = withTimeoutOrNull(READ_TIMEOUT_MS) {
                    dailyRef.get(Source.SERVER).await()
                }
                if (serverSnap != null) {
                    ReadResult(snapshot = serverSnap, diagnosticError = null)
                } else {
                    serverReachable = false
                    val reason = netResult.detail ?: "Timed out after ${READ_TIMEOUT_MS}ms"
                    val diag = "Read $dailyPath [DEADLINE_EXCEEDED]: $reason | ${currentConnectionContext()}"
                    Log.w(TAG, diag)
                    ReadResult(snapshot = readFromCacheOrNull(dailyRef, dailyPath), diagnosticError = diag)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.GET, dailyPath)
                if (isOfflineException(e)) {
                    serverReachable = false
                }
                val diag = formatDiagnosticError(e, "Read $dailyPath failed")
                ReadResult(snapshot = readFromCacheOrNull(dailyRef, dailyPath), diagnosticError = diag)
            }
            if (fsDailyRead.diagnosticError != null) {
                diagnosticError = fsDailyRead.diagnosticError
            }
            val fsDaily = fsDailyRead.snapshot
                ?.takeIf { it.exists() }
                ?.toObject(DailyAnalyticsDoc::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            val fsDailyReadOk = fsDailyRead.snapshot != null && fsDailyRead.diagnosticError == null

            // 2. Read Firestore story_stats (strictly read-only)
            var fsStoriesReadOk = false
            val fsStories = try {
                val source = if (serverReachable) Source.SERVER else Source.CACHE
                val querySnap = withTimeoutOrNull(READ_TIMEOUT_MS) {
                    db.collection(COLLECTION_STORY_STATS)
                        .orderBy("views", Query.Direction.DESCENDING)
                        .limit(15)
                        .get(source)
                        .await()
                }
                if (querySnap != null) {
                    fsStoriesReadOk = serverReachable
                    querySnap.toObjects(
                        StoryStatDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                        .filter { it.views > 0L || it.shares > 0L }
                        .sortedByDescending { it.views * 10L + it.shares }
                } else {
                    emptyList()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val rootErr = generateSequence<Throwable>(e) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (rootErr?.code == FirebaseFirestoreException.Code.FAILED_PRECONDITION) {
                    try {
                        val fallbackSnap = withTimeoutOrNull(READ_TIMEOUT_MS) {
                            db.collection(COLLECTION_STORY_STATS)
                                .limit(20)
                                .get(if (serverReachable) Source.SERVER else Source.CACHE)
                                .await()
                        }
                        if (fallbackSnap != null) {
                            fsStoriesReadOk = serverReachable
                            fallbackSnap.toObjects(
                                StoryStatDoc::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            )
                                .filter { it.views > 0L || it.shares > 0L }
                                .sortedByDescending { it.views * 10L + it.shares }
                                .take(15)
                        } else {
                            emptyList()
                        }
                    } catch (fe: CancellationException) {
                        throw fe
                    } catch (fe: Exception) {
                        if (diagnosticError == null) {
                            diagnosticError = formatDiagnosticError(fe, "Read $COLLECTION_STORY_STATS failed")
                        }
                        emptyList()
                    }
                } else {
                    handleFirestoreError(e, OperationType.LIST, COLLECTION_STORY_STATS)
                    if (diagnosticError == null) {
                        diagnosticError = formatDiagnosticError(e, "Read $COLLECTION_STORY_STATS failed")
                    }
                    emptyList()
                }
            }

            // 3. Read Firebase Realtime Database (strictly read-only GET, if firebase_url is configured)
            val rtdbPayload = rtdbReader.readRealAnalytics(
                databaseUrl = db.app.options.databaseUrl,
                dateKey = safeDate
            )

            val mergedDaily = mergeDailyDocs(fsDaily, rtdbPayload?.daily)
            val mergedStories = mergeStoryLists(fsStories, rtdbPayload?.topStories.orEmpty())
            val hasFsData = fsDaily != null || fsStories.isNotEmpty()
            val hasRtdbData = rtdbPayload?.daily != null || rtdbPayload?.topStories?.isNotEmpty() == true
            val sourceLabel = resolveAnalyticsSourceLabel(
                hasFirestoreData = hasFsData,
                hasRtdbData = hasRtdbData,
                hasDiagnosticError = diagnosticError != null
            )

            Result.success(
                CloudAnalyticsSnapshot(
                    daily = mergedDaily,
                    topStories = mergedStories,
                    firestoreDaily = fsDaily,
                    firestoreTopStories = fsStories,
                    rtdbDaily = rtdbPayload?.daily,
                    rtdbTopStories = rtdbPayload?.topStories.orEmpty(),
                    firestoreDailyRead = fsDailyReadOk,
                    firestoreStoriesRead = fsStoriesReadOk,
                    sourceLabel = sourceLabel,
                    diagnosticError = diagnosticError
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, dailyPath)
            Result.failure(IllegalStateException(formatDiagnosticError(e, "Sync Cloud failed"), e))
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

            val netResult = ensureNetworkEnabled()
            val docRef = db.collection(COLLECTION_ANALYTICS_DAILY).document(dateKey)
            val read = getDocumentOrCache(docRef, dailyPath)
            val existing = read.snapshot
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
                actionLabel = "Save $dailyPath",
                networkInitiallyReady = netResult.enabled && existing != null && read.diagnosticError == null,
                initialDiagnostic = read.diagnosticError ?: netResult.detail
            )
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, dailyPath)
            Result.failure(IllegalStateException(formatDiagnosticError(e, "Update Stats failed"), e))
        }
    }

    /**
     * Reads from Source.DEFAULT with a short timeout; if the client is offline or
     * unreachable on initial fetch, gracefully falls back to Source.CACHE while
     * preserving the exact Firestore error code/message for on-screen diagnostics.
     */
    private suspend fun getDocumentOrCache(
        docRef: DocumentReference,
        path: String
    ): ReadResult {
        return try {
            val result = withTimeoutOrNull(READ_TIMEOUT_MS) {
                docRef.get(Source.DEFAULT).await()
            }
            if (result != null) {
                ReadResult(snapshot = result, diagnosticError = null)
            } else {
                val diag = "get($path) [DEADLINE_EXCEEDED]: Timed out after ${READ_TIMEOUT_MS}ms | ${currentConnectionContext()}"
                Log.w(TAG, diag)
                ReadResult(snapshot = readFromCacheOrNull(docRef, path), diagnosticError = diag)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isOfflineException(e)) {
                val diag = formatDiagnosticError(e, "get($path)")
                Log.w(TAG, diag, e)
                ReadResult(snapshot = readFromCacheOrNull(docRef, path), diagnosticError = diag)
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
     * when offline, while surfacing the real Firestore error code/message.
     */
    private suspend fun awaitWriteWithOfflineFallback(
        task: Task<Void>,
        actionLabel: String,
        networkInitiallyReady: Boolean,
        initialDiagnostic: String?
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
                val detail = initialDiagnostic?.takeIf { it.isNotBlank() }
                    ?: "$actionLabel [DEADLINE_EXCEEDED]: Write queued locally — no server ACK within ${ackTimeout}ms | ${currentConnectionContext()}"
                Log.w(TAG, detail)
                SyncOutcome.QueuedOffline(detail)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isOfflineException(e)) {
                val detail = formatDiagnosticError(e, "$actionLabel queued offline")
                Log.w(TAG, detail, e)
                SyncOutcome.QueuedOffline(detail)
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
        private const val ENABLE_NETWORK_TIMEOUT_MS = 4_500L
        private const val READ_TIMEOUT_MS = 5_000L
        private const val WRITE_ACK_TIMEOUT_MS = 6_500L
        private const val OFFLINE_WRITE_WAIT_MS = 900L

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
                return when (root.code) {
                    FirebaseFirestoreException.Code.UNAVAILABLE,
                    FirebaseFirestoreException.Code.DEADLINE_EXCEEDED -> true
                    FirebaseFirestoreException.Code.PERMISSION_DENIED,
                    FirebaseFirestoreException.Code.UNAUTHENTICATED,
                    FirebaseFirestoreException.Code.NOT_FOUND,
                    FirebaseFirestoreException.Code.INVALID_ARGUMENT,
                    FirebaseFirestoreException.Code.FAILED_PRECONDITION,
                    FirebaseFirestoreException.Code.ALREADY_EXISTS,
                    FirebaseFirestoreException.Code.ABORTED,
                    FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED -> false
                    else -> {
                        val msg = root.message.orEmpty().lowercase()
                        msg.contains("client is offline") || msg.contains("offline")
                    }
                }
            }
            val msg = error.message.orEmpty().lowercase()
            return msg.contains("client is offline") || msg.contains("unavailable")
        }

        fun mergeDailyDocs(
            firestoreDaily: DailyAnalyticsDoc?,
            rtdbDaily: DailyAnalyticsDoc?
        ): DailyAnalyticsDoc? {
            if (firestoreDaily == null && rtdbDaily == null) return null
            if (firestoreDaily == null) return rtdbDaily
            if (rtdbDaily == null) return firestoreDaily
            return firestoreDaily.copy(
                dateKey = firestoreDaily.dateKey.ifBlank { rtdbDaily.dateKey },
                totalViews = maxOf(firestoreDaily.totalViews, rtdbDaily.totalViews).coerceAtLeast(0L),
                todayVisits = maxOf(firestoreDaily.todayVisits, rtdbDaily.todayVisits).coerceAtLeast(0L),
                topNewsViews = maxOf(firestoreDaily.topNewsViews, rtdbDaily.topNewsViews).coerceAtLeast(0L),
                wbViews = maxOf(firestoreDaily.wbViews, rtdbDaily.wbViews).coerceAtLeast(0L),
                jobsViews = maxOf(firestoreDaily.jobsViews, rtdbDaily.jobsViews).coerceAtLeast(0L),
                indiaViews = maxOf(firestoreDaily.indiaViews, rtdbDaily.indiaViews).coerceAtLeast(0L),
                globalViews = maxOf(firestoreDaily.globalViews, rtdbDaily.globalViews).coerceAtLeast(0L)
            )
        }

        fun mergeStoryLists(
            firestoreStories: List<StoryStatDoc>,
            rtdbStories: List<StoryStatDoc>
        ): List<StoryStatDoc> {
            val byKey = linkedMapOf<String, StoryStatDoc>()
            fun absorb(doc: StoryStatDoc) {
                val key = doc.storyKey.ifBlank { doc.id }.trim()
                if (key.isBlank()) return
                val views = doc.views.coerceAtLeast(0L)
                val shares = doc.shares.coerceAtLeast(0L)
                if (views <= 0L && shares <= 0L) return
                val existing = byKey[key]
                byKey[key] = if (existing == null) {
                    doc.copy(
                        id = doc.id.ifBlank { key },
                        storyKey = key,
                        category = NewsCategory.fromRaw(doc.category).name,
                        source = doc.source.ifBlank { "QuickNews IN" },
                        views = views,
                        shares = shares
                    )
                } else {
                    val betterTitle = if (existing.title.isNotBlank() && existing.title != key) {
                        existing.title
                    } else {
                        doc.title.ifBlank { existing.title }
                    }
                    val betterSource = if (existing.source.isNotBlank() && existing.source != "QuickNews IN") {
                        existing.source
                    } else {
                        doc.source.ifBlank { existing.source.ifBlank { "QuickNews IN" } }
                    }
                    existing.copy(
                        title = betterTitle,
                        source = betterSource,
                        views = maxOf(existing.views, views),
                        shares = maxOf(existing.shares, shares)
                    )
                }
            }
            firestoreStories.forEach(::absorb)
            rtdbStories.forEach(::absorb)
            return byKey.values
                .sortedByDescending { it.views * 10L + it.shares }
                .take(15)
        }

        fun resolveAnalyticsSourceLabel(
            hasFirestoreData: Boolean,
            hasRtdbData: Boolean,
            hasDiagnosticError: Boolean
        ): String {
            return when {
                hasFirestoreData && hasRtdbData -> "Firestore + Realtime DB"
                hasFirestoreData -> "Cloud Firestore"
                hasRtdbData -> "Realtime DB"
                hasDiagnosticError -> "Cloud (unreachable)"
                else -> "Cloud (no records yet)"
            }
        }
    }
}
