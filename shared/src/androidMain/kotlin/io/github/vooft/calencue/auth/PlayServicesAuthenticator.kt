package io.github.vooft.calencue.auth

import android.app.Activity
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.util.Logger
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import android.accounts.Account as AndroidAccount

/**
 * Google sign-in through the Play services authorization API. Play services holds the grant and refreshes
 * tokens itself, so the app stores no credentials; it only remembers tokens in memory for a few minutes.
 */
class PlayServicesAuthenticator(
    context: Context,
    private val resolutionLauncher: ResolutionLauncher,
    private val userInfoApi: UserInfoApi,
    private val clock: Clock,
    private val logger: Logger,
) : GoogleAuthenticator {
    private class CachedToken(val value: String, val obtainedAt: Instant)

    private val client: AuthorizationClient = Identity.getAuthorizationClient(context.applicationContext)
    private val scopes: List<Scope> = GoogleScopes.all.map(::Scope)
    private val tokens = mutableMapOf<String, CachedToken>()

    override suspend fun signIn(loginHint: String?): SignInResult {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(scopes)
            .apply {
                if (loginHint == null) setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT) else setAccount(googleAccount(loginHint))
            }
            .build()
        return try {
            var result = client.authorize(request).await()
            if (result.hasResolution()) {
                val pendingIntent = result.pendingIntent ?: return SignInResult.Failed("Google sign-in could not be shown.")
                val outcome = resolutionLauncher.launch(pendingIntent) ?: return SignInResult.Failed("Google sign-in could not be shown.")
                if (outcome.resultCode != Activity.RESULT_OK) return SignInResult.Cancelled
                result = client.getAuthorizationResultFromIntent(outcome.data)
            }
            complete(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.CANCELED) return SignInResult.Cancelled
            logger.warn("Google sign-in failed with status ${e.statusCode}")
            SignInResult.Failed(
                if (e.statusCode == CommonStatusCodes.NETWORK_ERROR) {
                    "Could not reach Google. Check your connection and try again."
                } else {
                    "Google sign-in failed (${CommonStatusCodes.getStatusCodeString(e.statusCode)})."
                },
            )
        } catch (e: Exception) {
            logger.warn("Google sign-in failed", e)
            SignInResult.Failed("Could not complete sign-in. Check your connection and try again.")
        }
    }

    private suspend fun complete(result: AuthorizationResult): SignInResult {
        val token = result.accessToken ?: return SignInResult.Failed("Google did not return an access token.")
        val missing = GoogleScopes.missing(result.grantedScopes)
        if (missing.isNotEmpty()) {
            clear(token)
            return SignInResult.MissingScopes(missing)
        }
        val account = userInfoApi.fetch(token)
        tokens[account.id] = CachedToken(token, clock.now())
        return SignInResult.Success(account)
    }

    override suspend fun accessToken(account: Account, forceRefresh: Boolean): TokenResult {
        val cached = tokens[account.id]
        if (cached != null) {
            if (!forceRefresh && clock.now() - cached.obtainedAt < TOKEN_REUSE) return TokenResult.Token(cached.value)
            tokens.remove(account.id)
            // Google rejected this token: Play services has to forget it too, or it would hand it out again.
            if (forceRefresh) clear(cached.value)
        }
        val request = AuthorizationRequest.builder().setRequestedScopes(scopes).setAccount(googleAccount(account.email)).build()
        return try {
            val result = client.authorize(request).await()
            val token = result.accessToken
            when {
                // Consent is needed again, which only an interactive sign-in can obtain.
                result.hasResolution() || token == null -> TokenResult.NeedsSignIn
                GoogleScopes.missing(result.grantedScopes).isNotEmpty() -> TokenResult.NeedsSignIn
                else -> {
                    tokens[account.id] = CachedToken(token, clock.now())
                    TokenResult.Token(token)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TokenResult.Failed(e)
        }
    }

    override suspend fun signOut(account: Account) {
        tokens.remove(account.id)
        try {
            client.revokeAccess(RevokeAccessRequest.builder().setAccount(googleAccount(account.email)).setScopes(scopes).build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Could not revoke the Google grant", e)
        }
    }

    private suspend fun clear(token: String) {
        try {
            client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Could not clear a rejected token", e)
        }
    }

    private fun googleAccount(email: String) = AndroidAccount(email, GOOGLE_ACCOUNT_TYPE)

    private companion object {
        const val GOOGLE_ACCOUNT_TYPE = "com.google"

        /** Short enough that a token handed out by Play services is never used close to its expiry. */
        val TOKEN_REUSE = 5.minutes
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        val failure = task.exception
        when {
            task.isCanceled -> continuation.cancel()
            failure != null -> continuation.resumeWithException(failure)
            else -> continuation.resume(task.result)
        }
    }
}
