package io.github.vooft.calencue.auth

import io.github.vooft.calencue.domain.Account

sealed interface SignInResult {
    data class Success(val account: Account) : SignInResult

    /** The user signed in but did not grant every required permission. */
    data class MissingScopes(val missing: Set<String>) : SignInResult

    data object Cancelled : SignInResult

    data class Failed(val message: String) : SignInResult
}

sealed interface TokenResult {
    data class Token(val value: String) : TokenResult

    /** No usable grant is left; the user has to sign in again. */
    data object NeedsSignIn : TokenResult

    /** A temporary problem, typically no network. */
    data class Failed(val cause: Throwable) : TokenResult
}

/** The platform's way of signing in to Google and obtaining access tokens. */
interface GoogleAuthenticator {
    /** Interactive sign-in. [loginHint] is the email of an account to re-authorise; `null` shows the account chooser. */
    suspend fun signIn(loginHint: String? = null): SignInResult

    /** Never shows UI. Returns a token that stays valid for at least a minute. */
    suspend fun accessToken(account: Account, forceRefresh: Boolean = false): TokenResult

    /** Revokes the grant where possible and forgets the account's tokens. */
    suspend fun signOut(account: Account)
}

/** Placeholder for platforms whose sign-in adapter is not implemented yet. */
class UnavailableAuthenticator(private val platformName: String) : GoogleAuthenticator {
    override suspend fun signIn(loginHint: String?): SignInResult =
        SignInResult.Failed("Sign-in is not available on $platformName yet.")

    override suspend fun accessToken(account: Account, forceRefresh: Boolean): TokenResult = TokenResult.NeedsSignIn

    override suspend fun signOut(account: Account) = Unit
}
