package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.R
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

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
            // Kick off network enable immediately so Firestore doesn't stall in offline mode.
            instance.enableNetwork()
                .addOnSuccessListener {
                    Log.i(TAG, "Firestore network enabled for database='$databaseId'")
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Initial enableNetwork() warning for database='$databaseId': ${e.message}")
                }

            cachedDb = instance
            cachedDatabaseId = databaseId
            instance
        }
    }

    /**
     * Fires enableNetwork() non-blockingly so live listeners can immediately
     * reconnect after an offline state or app resume.
     */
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

    /**
     * Explicitly enables Firestore networking with a bounded timeout so UI
     * actions never hang indefinitely on flaky connections.
     */
    suspend fun ensureNetworkEnabled(
        db: FirebaseFirestore,
        timeoutMs: Long = ENABLE_NETWORK_TIMEOUT_MS
    ): Boolean {
        return try {
            val completed = withTimeoutOrNull(timeoutMs) {
                db.enableNetwork().await()
                true
            }
            if (completed == true) {
                true
            } else {
                Log.w(TAG, "enableNetwork() timed out after ${timeoutMs}ms; continuing with offline cache")
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "enableNetwork() threw ${e.javaClass.simpleName}: ${e.message}")
            false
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
