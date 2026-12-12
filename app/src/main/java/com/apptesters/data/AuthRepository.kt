package com.apptesters.data

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.apptesters.BuildConfig
import com.apptesters.domain.userMessage
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.IDToken
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.UUID

sealed interface GoogleSignInResult {
    data object Success : GoogleSignInResult
    data object Cancelled : GoogleSignInResult
    data class Failure(val message: String, val cause: Throwable? = null) : GoogleSignInResult
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

class AuthRepository(private val context: Context) {
    private val supabase = SupabaseClientProvider.client

    val currentSession
        get() = supabase.auth.currentSessionOrNull()

    val currentUser
        get() = supabase.auth.currentUserOrNull()

    val isSignedOut: Boolean
        get() = currentSession == null

    private fun isSupabaseConfigured(): Boolean =
        BuildConfig.SUPABASE_URL.isNotBlank() &&
            !BuildConfig.SUPABASE_URL.contains("placeholder.supabase.co") &&
            BuildConfig.SUPABASE_ANON_KEY.isNotBlank() &&
            BuildConfig.SUPABASE_ANON_KEY != "placeholder_anon_key"

    suspend fun signInWithGoogleStatus(webClientId: String): GoogleSignInResult {
        val rawNonce = UUID.randomUUID().toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(rawNonce.toByteArray())
        val hashedNonce = digest.fold("") { str, it -> str + "%02x".format(it) }

        val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(webClientId)
            .setNonce(hashedNonce)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInWithGoogleOption)
            .build()

        return try {
            val activityContext = context.findActivity() ?: context
            val credentialManager = CredentialManager.create(activityContext)
            val result = credentialManager.getCredential(activityContext, request)
            val credential = result.credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                throw IllegalStateException("Unexpected credential type: ${credential.type}")
            }
            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)

            if (!isSupabaseConfigured()) {
                return GoogleSignInResult.Failure(
                    "Supabase credentials are not configured in AI Studio Secrets yet."
                )
            }

            supabase.auth.signInWith(IDToken) {
                idToken = googleIdTokenCredential.idToken
                provider = Google
                nonce = rawNonce
            }
            GoogleSignInResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (_: GetCredentialCancellationException) {
            GoogleSignInResult.Cancelled
        } catch (e: GetCredentialException) {
            Log.e("ATC_AUTH", "type=${e.type} class=${e.javaClass.simpleName} msg=${e.message}", e)
            GoogleSignInResult.Failure(e.userMessage(), e)
        } catch (e: Exception) {
            Log.e("ATC_AUTH", "sign-in failed: ${e.javaClass.simpleName}: ${e.message}", e)
            GoogleSignInResult.Failure(e.userMessage(), e)
        }
    }

    suspend fun signInWithGoogle(webClientId: String): Result<Unit> =
        when (val result = signInWithGoogleStatus(webClientId)) {
            GoogleSignInResult.Success -> Result.success(Unit)
            GoogleSignInResult.Cancelled -> Result.failure(GetCredentialCancellationException("Sign-in cancelled"))
            is GoogleSignInResult.Failure -> Result.failure(result.cause ?: IllegalStateException(result.message))
        }

    suspend fun signOut() {
        runCatching {
            com.apptesters.push.PushRegistrar.onSignOut(context)
        }
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
        try {
            supabase.auth.signOut()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(
                "ATC_AUTH",
                "Remote signOut failed, clearing local session: ${e.javaClass.simpleName}: ${e.message}",
                e
            )
            supabase.auth.clearSession()
        }
    }

    suspend fun registerDeviceToken(fcmToken: String) = runCatching {
        supabase.postgrest.rpc("rpc_register_device", buildJsonObject {
            put("p_fcm_token", fcmToken)
            put("p_platform", "android")
        })
    }
}