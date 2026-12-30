package io.github.vooft.calencue.auth

import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.util.Logger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/** The outcome of asking the platform's Google sign-in UI for an access token. */
sealed interface TokenGrant {
    /** @property scope Space-separated scopes the user granted. */
    data class Granted(val accessToken: String, val expiresInSeconds: Long, val scope: String) : TokenGrant

    data object Cancelled : TokenGrant

    data class Failed(val message: String) : TokenGrant
}

/** A sign-in UI that hands out short-lived access tokens directly, without refresh tokens. */
interface TokenGrantClient {
    /** Shows the sign-in UI. [loginHint] is the email of the account to re-authorise; `null` shows the account chooser. */
    suspend fun requestToken(loginHint: String?): TokenGrant

    /** Withdraws the grant behind [accessToken]. Best effort. */
    suspend fun revoke(accessToken: String)
}

/**
 * Sign-in for platforms that only ever hold an access token, such as the browser with Google Identity Services.
 * A token is used until shortly before it expires; after that the user has to pass through the sign-in UI again,
 * which this class never opens on its own.
 */
class PopupTokenAuthenticator(
    private val client: TokenGrantClient,
    private val tokenStore: TokenStore,
    private val userInfoApi: UserInfoApi,
    private val clock: Clock,
    private val logger: Logger,
) : GoogleAuthenticator {
    override suspend fun signIn(loginHint: String?): SignInResult {
        val grant = try {
            client.requestToken(loginHint)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Could not open Google sign-in", e)
            return SignInResult.Failed("Could not open Google sign-in.")
        }
        return when (grant) {
            TokenGrant.Cancelled -> SignInResult.Cancelled
            is TokenGrant.Failed -> SignInResult.Failed(grant.message)
            is TokenGrant.Granted -> complete(grant)
        }
    }

    private suspend fun complete(grant: TokenGrant.Granted): SignInResult {
        val missing = GoogleScopes.missing(grant.scope)
        if (missing.isNotEmpty()) {
            revoke(grant.accessToken)
            return SignInResult.MissingScopes(missing)
        }
        val account = try {
            userInfoApi.fetch(grant.accessToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Sign-in failed", e)
            return SignInResult.Failed("Could not complete sign-in. Check your connection and try again.")
        }
        tokenStore.save(account.id, StoredTokens(accessToken = grant.accessToken, expiresAtEpochSeconds = clock.now().epochSeconds + grant.expiresInSeconds))
        return SignInResult.Success(account)
    }

    override suspend fun accessToken(account: Account, forceRefresh: Boolean): TokenResult {
        val stored = tokenStore.load(account.id)
        val token = stored?.accessToken
        val remaining = (stored?.expiresAtEpochSeconds ?: 0) - clock.now().epochSeconds
        // forceRefresh means Google has just rejected the stored token; there is nothing to refresh it with.
        if (token == null || forceRefresh || remaining <= PkceAuthenticator.MIN_VALIDITY_SECONDS) {
            if (stored != null) tokenStore.remove(account.id)
            return TokenResult.NeedsSignIn
        }
        return TokenResult.Token(token)
    }

    override suspend fun signOut(account: Account) {
        val token = tokenStore.load(account.id)?.accessToken
        tokenStore.remove(account.id)
        if (token != null) revoke(token)
    }

    private suspend fun revoke(token: String) {
        try {
            client.revoke(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Could not revoke the Google grant", e)
        }
    }
}
