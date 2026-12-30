package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

data class NetworkEnableResult(
    val enabled: Boolean,
    val detail: String? = null
)

/**
 * Provides a consistently configured FirebaseFirestore instance bound to
 * R.string.firestore_database_id with persistent offline cache enabled and
 * safe helpers to re-enable Firestore networking on demand.
 */
object FirestoreProvider {
    private const val TAG = "FirestoreProvider"
    private const val ENABLE_NETWORK_TIMEOUT_MS = 6_000L

    @Volatile
    private var cachedDb: FirebaseFirestore? = null

    @Volatile
    private var cachedDatabaseId: String? = null

    fun getDatabase(context: Context): FirebaseFirestore {
        val appContext = context.applicationContext
        val databaseId = appContext.getString(R.string.firestore_database_id).trim()
        val existing = cachedDb
        if (existing != null && cachedDatabaseId == databaseId) {
            return existing
        }

        return synchronized(this) {
            val rechecked = cachedDb
            if (rechecked != null && cachedDatabaseId == databaseId) {
                return@synchronized rechecked
            }
            val instance = FirebaseFirestore.getInstance(databaseId)
            try {
                instance.firestoreSettings = firestoreSettings {
                    setLocalCacheSettings(
                        persistentCacheSettings {
                            setSizeBytes(FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED)
                        }
                    )
                }
            } catch (e: IllegalStateException) {
                // Settings can only be applied before the first Firestore operation.
                Log.w(TAG, "Firestore settings already initialized for $databaseId: ${e.message}")
            }
            instance.enableNetwork()
                .addOnSuccessListener {
                    Log.i(TAG, "Firestore network enabled for project='${getProjectId(instance)}', database='$databaseId'")
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Initial enableNetwork() warning for database='$databaseId': ${e.message}")
                }

            cachedDb = instance
            cachedDatabaseId = databaseId
            instance
        }
    }

    fun getProjectId(db: FirebaseFirestore): String {
        return db.app.options.projectId?.takeIf { it.isNotBlank() } ?: "unknown-project"
    }

    fun getDatabaseId(db: FirebaseFirestore): String {
        return cachedDatabaseId?.takeIf { it.isNotBlank() } ?: "unknown-db"
    }

    fun triggerEnableNetwork(db: FirebaseFirestore) {
        try {
            db.enableNetwork()
                .addOnFailureListener { e ->
                    Log.w(TAG, "enableNetwork() failed: ${e.message}")
                }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to invoke enableNetwork(): ${e.message}")
        }
    }

    suspend fun ensureNetworkEnabled(
        db: FirebaseFirestore,
        timeoutMs: Long = ENABLE_NETWORK_TIMEOUT_MS
    ): NetworkEnableResult {
        return try {
            val completed = withTimeoutOrNull(timeoutMs) {
                db.enableNetwork().await()
                true
            }
            if (completed == true) {
                NetworkEnableResult(enabled = true)
            } else {
                val msg = "enableNetwork() timed out after ${timeoutMs}ms"
                Log.w(TAG, msg)
                NetworkEnableResult(enabled = false, detail = msg)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val code = (e as? FirebaseFirestoreException)?.code?.name ?: e.javaClass.simpleName
            val msg = "enableNetwork() failed [$code]: ${e.message ?: "No details"}"
            Log.w(TAG, msg, e)
            NetworkEnableResult(enabled = false, detail = msg)
        }
    }

    fun isDeviceOnline(context: Context): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
                ?: return false
            val network = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(network) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }
}
