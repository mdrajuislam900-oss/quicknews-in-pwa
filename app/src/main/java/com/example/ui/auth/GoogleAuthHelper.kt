package com.example.ui.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialCustomException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.gms.common.api.ApiException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun isValidWebClientId(clientId: String): Boolean {
    val trimmed = clientId.trim()
    return trimmed.length > 16 &&
        trimmed.contains('-') &&
        !trimmed.contains("placeholder", ignoreCase = true) &&
        !trimmed.contains("YOUR_", ignoreCase = true)
}

private fun formatApiException(apiException: ApiException): String {
    return when (apiException.statusCode) {
        10 -> "Google Sign-In error 10 (DEVELOPER_ERROR): APK SHA-1 fingerprint or Web Client ID does not match Firebase. If built via GitHub Actions, sign with the registered debug.keystore.base64."
        7 -> "Network error (code 7): Check your internet connection and try again."
        12500 -> "Google Sign-In failed (code 12500): Verify Google Play services, OAuth consent screen, and Firebase SHA-1 setup."
        12501 -> "Sign-in cancelled or blocked by Google Play services (code 12501). Verify your APK SHA-1 matches Firebase if you selected an account."
        12502 -> "A Google Sign-In request is already in progress. Please wait a moment and retry."
        else -> "Google Sign-In API error (code ${apiException.statusCode}): ${apiException.localizedMessage ?: "Authentication failed."}"
    }
}

private fun formatSignInException(error: Throwable): String {
    val apiException = generateSequence(error) { it.cause }
        .filterIsInstance<ApiException>()
        .firstOrNull()
    if (apiException != null) {
        return formatApiException(apiException)
    }

    return when (error) {
        is FirebaseAuthException ->
            "Firebase Auth error (${error.errorCode}): ${error.localizedMessage ?: "Authentication was rejected."}"

        is NoCredentialException ->
            "No eligible Google account found on this device. Add your Google account in device Settings and try again."

        is GetCredentialProviderConfigurationException ->
            "Google Credential Manager provider is missing or misconfigured on this device."

        is GetCredentialUnsupportedException ->
            "Google Sign-In via Credential Manager is not supported by this device's Play services."

        is GetCredentialCustomException ->
            "Google Sign-In error (${error.type}): ${error.errorMessage ?: error.localizedMessage ?: "Please check OAuth/SHA-1 configuration."}"

        is GetCredentialCancellationException -> {
            val detail = error.errorMessage?.toString()?.trim()
                ?: error.message?.trim()
            if (!detail.isNullOrBlank()) {
                "Sign-in cancelled: $detail. If you selected your account, verify this APK's SHA-1 fingerprint matches Firebase."
            } else {
                "Sign-in was cancelled or blocked by Google Play services. If you selected your account, verify this APK's SHA-1 matches Firebase (debug.keystore.base64)."
            }
        }

        is GetCredentialException ->
            "Credential error (${error.type}): ${error.errorMessage ?: error.localizedMessage ?: "Unable to complete sign-in."}"

        else ->
            error.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Sign-in failed (${error.javaClass.simpleName}). Please try again."
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id).trim()
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    if (!isValidWebClientId(clientId)) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: (String) -> Unit = {}
) {
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch Google Sign-In without an Activity context.")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id).trim()
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found in google-services.json.")
        return
    }
    if (!isValidWebClientId(clientId)) {
        onAuthError("Invalid OAuth Web Client ID in google-services.json. If built on GitHub Actions, make sure the real google-services.json is configured.")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val token = googleCred.idToken
                if (token.isBlank()) {
                    onAuthError("Google returned an empty ID token. Please try again.")
                    return@launch
                }
                val result = Firebase.auth
                    .signInWithCredential(GoogleAuthProvider.getCredential(token, null))
                    .await()
                val signedInUser = result.user ?: Firebase.auth.currentUser
                if (signedInUser == null) {
                    onAuthError("Firebase Sign-In completed without an active user session.")
                    return@launch
                }
                Log.i(
                    "Auth",
                    "Google Sign-In succeeded for email=${signedInUser.email?.trim()}, verified=${signedInUser.isEmailVerified}"
                )
                onAuthSuccess()
            } else {
                onAuthError("Unexpected credential type returned (${cred.type}).")
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google Sign-In cancelled/dismissed: type=${e.type}, message=${e.errorMessage ?: e.message}", e)
            onAuthCancelled(formatSignInException(e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Google Sign-In failed: ${e.javaClass.simpleName}: ${e.message}", e)
            onAuthError(formatSignInException(e))
        }
    }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}

@Composable
fun GoogleSignInButton(
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var isLoading by remember { mutableStateOf(false) }

    Button(
        onClick = {
            isLoading = true
            onGoogleSignInClicked(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {
                    isLoading = false
                    onAuthSuccess()
                },
                onAuthError = { msg ->
                    isLoading = false
                    onAuthError(msg)
                },
                scope = scope,
                onAuthCancelled = { msg ->
                    isLoading = false
                    onAuthError(msg)
                }
            )
        },
        enabled = !isLoading,
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("google_sign_in_button")
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = 2.dp
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.AccountCircle,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Sign in with Google",
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}
