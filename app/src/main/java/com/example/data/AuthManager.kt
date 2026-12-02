package com.example.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Suppress("DEPRECATION")
fun getAppSigningSha1(context: Context): String? = runCatching {
    val pm = context.packageManager ?: return null
    val pkg = context.packageName ?: return null
    val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        val signingInfo = info.signingInfo ?: return null
        val signers = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        }
        signers?.firstOrNull()?.toByteArray()
    } else {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
        info.signatures?.firstOrNull()?.toByteArray()
    } ?: return null

    val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
    digest.joinToString(":") { byte -> "%02X".format(byte) }
}.getOrNull()

fun isFirebaseValuesValid(
    clientId: String,
    googleAppId: String,
    apiKey: String = ""
): Boolean {
    if (clientId.isBlank() ||
        clientId == "placeholder-web-client-id" ||
        clientId.startsWith("123456789012-abcdefghijklmnopqrstuvwxyz")
    ) {
        return false
    }
    if (googleAppId.isBlank() ||
        googleAppId.contains("000000000000") ||
        googleAppId.contains(":123456789012:") ||
        googleAppId.contains("1234567890123456789012")
    ) {
        return false
    }
    if (apiKey.contains("DummyKey", ignoreCase = true) ||
        apiKey.contains("placeholder", ignoreCase = true)
    ) {
        return false
    }
    return true
}

fun isFirebaseConfigured(context: Context): Boolean {
    val appCtx = context.applicationContext ?: context
    val initialized = try {
        FirebaseApp.getApps(appCtx).isNotEmpty()
    } catch (_: Exception) {
        false
    }
    if (!initialized) return false
    val clientId = try {
        appCtx.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        ""
    }
    val appIdRes = appCtx.resources.getIdentifier("google_app_id", "string", appCtx.packageName)
    if (appIdRes == 0) return false
    val googleAppId = try {
        appCtx.getString(appIdRes)
    } catch (_: Exception) {
        ""
    }
    val apiKeyRes = appCtx.resources.getIdentifier("google_api_key", "string", appCtx.packageName)
    val apiKey = if (apiKeyRes != 0) {
        runCatching { appCtx.getString(apiKeyRes) }.getOrDefault("")
    } else ""
    return isFirebaseValuesValid(clientId, googleAppId, apiKey)
}

fun safeCurrentFirebaseUser(context: Context): FirebaseUser? {
    if (!isFirebaseConfigured(context)) return null
    return try {
        Firebase.auth.currentUser
    } catch (_: Exception) {
        null
    }
}

fun safeAuthStateFlow(context: Context): Flow<FirebaseUser?> {
    if (!isFirebaseConfigured(context)) return flowOf(null)
    return try {
        Firebase.auth.authStateFlow()
    } catch (_: Exception) {
        flowOf(null)
    }
}

fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    trySend(currentUser)
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    if (!isFirebaseConfigured(context)) {
        onUnauthenticated()
        return
    }
    if (safeCurrentFirebaseUser(context) != null) {
        onAuthSuccess()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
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
            val hostContext = context.findActivity() ?: context
            val cred = credentialManager.getCredential(hostContext, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                withContext(Dispatchers.Main) { onAuthSuccess() }
            } else {
                withContext(Dispatchers.Main) { onUnauthenticated() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            withContext(Dispatchers.Main) { onUnauthenticated() }
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: (FirebaseUser?) -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: (String?) -> Unit = {}
) {
    if (!isFirebaseConfigured(context)) {
        onAuthError("Firebase is not configured in this APK. Add GOOGLE_SERVICES_JSON_BASE64 in GitHub Secrets for Google Sign-In & Co-Op, or tap Play Solo Offline.")
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Google Sign-In configuration missing: default_web_client_id not found")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    scope.launch {
        val sha1 = getAppSigningSha1(context)
        try {
            val activityContext = context.findActivity() ?: context
            val cred = credentialManager.getCredential(activityContext, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                val authResult = Firebase.auth
                    .signInWithCredential(GoogleAuthProvider.getCredential(token, null))
                    .await()
                val signedInUser = authResult.user ?: Firebase.auth.currentUser
                withContext(Dispatchers.Main) { onAuthSuccess(signedInUser) }
            } else {
                withContext(Dispatchers.Main) {
                    onAuthError("Unexpected credential type returned (${cred.type}).")
                }
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(
                "Auth",
                "Google Sign-In cancelled or rejected by Play Services (SHA-1=${sha1 ?: "unknown"}): ${e.errorMessage ?: e.message}",
                e
            )
            val diagnostic = buildString {
                append("Sign-in was cancelled. If you picked a Google account and returned here, this APK's signing SHA-1 is not registered in Firebase Console")
                if (!sha1.isNullOrBlank()) {
                    append(" (SHA-1: $sha1)")
                }
                append(".")
            }
            withContext(Dispatchers.Main) { onAuthCancelled(diagnostic) }
        } catch (e: NoCredentialException) {
            Log.w("Auth", "No Google credentials found (SHA-1=${sha1 ?: "unknown"}): ${e.message}", e)
            withContext(Dispatchers.Main) {
                onAuthError(
                    "No Google account available for sign-in on this device, or this APK's SHA-1 is not linked in Firebase. You can also tap Play Solo Offline."
                )
            }
        } catch (e: GetCredentialException) {
            Log.e("Auth", "Credential Manager error (SHA-1=${sha1 ?: "unknown"}): ${e.type} - ${e.message}", e)
            withContext(Dispatchers.Main) {
                onAuthError(e.errorMessage?.toString()?.ifBlank { null } ?: e.localizedMessage ?: "Google Sign-In failed (${e.type}).")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Firebase signInWithCredential failed", e)
            withContext(Dispatchers.Main) {
                onAuthError(e.localizedMessage ?: "Firebase Sign-In failed.")
            }
        }
    }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    context: Context? = null,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                if (context == null || isFirebaseConfigured(context)) {
                    runCatching { Firebase.auth.signOut() }
                }
                withContext(Dispatchers.Main) { onSignOutComplete() }
            }
        }
    }
}
