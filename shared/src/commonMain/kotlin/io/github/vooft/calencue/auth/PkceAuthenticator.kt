package io.github.vooft.calencue.auth

import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.util.Logger
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.HttpResponse
import io.ktor.http.URLBuilder
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64
import kotlin.time.Clock

/** A Google OAuth client for an installed app. Desktop clients also have a (non-confidential) secret. */
data class OAuthClient(val clientId: String, val clientSecret: String? = null)

/**
 * The URL scheme Google assigns to an iOS OAuth client: its client id with the domain labels reversed,
 * e.g. `123-abc.apps.googleusercontent.com` becomes `com.googleusercontent.apps.123-abc`.
 */
fun reversedClientIdScheme(clientId: String): String = clientId.split('.').reversed().joinToString(".")

/** Where Google sent the browser after the consent screen. */
data class AuthRedirect(val redirectUri: String, val url: String)

/** Shows Google's consent screen and captures the redirect. */
interface AuthBrowser {
    /**
     * Chooses a redirect URI, opens the URL produced by [authUrl] for it and suspends until Google redirects back.
     * Returns `null` if the user closed the browser or nothing arrived in time.
     */
    suspend fun authorise(authUrl: (redirectUri: String) -> String): AuthRedirect?
}

/** Cryptographic primitives that have no common Kotlin implementation. */
interface PkceCrypto {
    fun randomBytes(count: Int): ByteArray

    fun sha256(input: ByteArray): ByteArray
}

/**
 * Google sign-in for installed apps: authorization code flow with PKCE (RFC 7636) and refresh tokens.
 * Used on desktop and iOS, which differ only in [browser], [crypto] and where [tokenStore] keeps its data.
 */
class PkceAuthenticator(
    private val oauthClient: OAuthClient,
    private val browser: AuthBrowser,
    private val crypto: PkceCrypto,
    private val tokenStore: TokenStore,
    private val httpClient: HttpClient,
    private val userInfoApi: UserInfoApi,
    private val clock: Clock,
    private val logger: Logger,
) : GoogleAuthenticator {
    private val refreshLocks = mutableMapOf<String, Mutex>()
    private val refreshLocksGuard = Mutex()

    override suspend fun signIn(loginHint: String?): SignInResult {
        val verifier = base64Url(crypto.randomBytes(VERIFIER_BYTES))
        val state = base64Url(crypto.randomBytes(STATE_BYTES))
        val challenge = base64Url(crypto.sha256(verifier.encodeToByteArray()))

        val redirect = try {
            browser.authorise { redirectUri -> authorisationUrl(redirectUri, challenge, state, loginHint) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Could not open the Google sign-in page", e)
            return SignInResult.Failed("Could not open the Google sign-in page.")
        } ?: return SignInResult.Cancelled

        val query = parseQuery(redirect.url)
        query["error"]?.let { error ->
            return if (error == "access_denied") SignInResult.Cancelled else SignInResult.Failed("Google reported: $error")
        }
        if (query["state"] != state) return SignInResult.Failed("The sign-in response did not match the request.")
        val code = query["code"] ?: return SignInResult.Failed("Google did not return an authorisation code.")

        return try {
            completeSignIn(code, verifier, redirect.redirectUri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Sign-in failed", e)
            SignInResult.Failed("Could not complete sign-in. Check your connection and try again.")
        }
    }

    private suspend fun completeSignIn(code: String, verifier: String, redirectUri: String): SignInResult {
        val response = httpClient.submitForm(
            url = TOKEN_URL,
            formParameters = parameters {
                append("grant_type", "authorization_code")
                append("code", code)
                append("code_verifier", verifier)
                append("client_id", oauthClient.clientId)
                oauthClient.clientSecret?.let { append("client_secret", it) }
                append("redirect_uri", redirectUri)
            },
        )
        if (!response.status.isSuccess()) {
            return SignInResult.Failed("Google rejected the sign-in (${errorCode(response)}).")
        }
        val tokens = response.body<TokenResponse>()

        val missing = GoogleScopes.missing(tokens.scope)
        if (missing.isNotEmpty()) {
            revoke(tokens.refreshToken ?: tokens.accessToken)
            return SignInResult.MissingScopes(missing)
        }

        val account = userInfoApi.fetch(tokens.accessToken)
        val refreshToken = tokens.refreshToken ?: tokenStore.load(account.id)?.refreshToken
            ?: return SignInResult.Failed("Google did not return a refresh token. Remove CalenCue's access in your Google account and try again.")
        tokenStore.save(account.id, StoredTokens(refreshToken, tokens.accessToken, expiry(tokens.expiresIn)))
        return SignInResult.Success(account)
    }

    override suspend fun accessToken(account: Account, forceRefresh: Boolean): TokenResult =
        lockFor(account.id).withLock {
            val stored = tokenStore.load(account.id)
            val refreshToken = stored?.refreshToken ?: return@withLock TokenResult.NeedsSignIn
            val current = stored.accessToken
            if (!forceRefresh && current != null && stored.expiresAtEpochSeconds - nowSeconds() > MIN_VALIDITY_SECONDS) {
                return@withLock TokenResult.Token(current)
            }
            refresh(account.id, refreshToken)
        }

    private suspend fun refresh(accountId: String, refreshToken: String): TokenResult {
        val response = try {
            httpClient.submitForm(
                url = TOKEN_URL,
                formParameters = parameters {
                    append("grant_type", "refresh_token")
                    append("refresh_token", refreshToken)
                    append("client_id", oauthClient.clientId)
                    oauthClient.clientSecret?.let { append("client_secret", it) }
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return TokenResult.Failed(e)
        }
        if (!response.status.isSuccess()) {
            val error = errorCode(response)
            return if (error == "invalid_grant") {
                // The grant was revoked or expired; the refresh token is useless from now on.
                tokenStore.remove(accountId)
                TokenResult.NeedsSignIn
            } else {
                TokenResult.Failed(IllegalStateException("Token refresh failed: $error"))
            }
        }
        val tokens = try {
            response.body<TokenResponse>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return TokenResult.Failed(e)
        }
        tokenStore.save(accountId, StoredTokens(tokens.refreshToken ?: refreshToken, tokens.accessToken, expiry(tokens.expiresIn)))
        return TokenResult.Token(tokens.accessToken)
    }

    override suspend fun signOut(account: Account) {
        val stored = tokenStore.load(account.id)
        tokenStore.remove(account.id)
        revoke(stored?.refreshToken ?: stored?.accessToken)
    }

    /** Best effort: the tokens are forgotten locally whether or not Google confirms. */
    private suspend fun revoke(token: String?) {
        if (token == null) return
        try {
            httpClient.submitForm(url = REVOKE_URL, formParameters = parameters { append("token", token) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Could not revoke the Google grant", e)
        }
    }

    private fun authorisationUrl(redirectUri: String, challenge: String, state: String, loginHint: String?): String =
        URLBuilder(AUTH_URL).apply {
            parameters.append("client_id", oauthClient.clientId)
            parameters.append("redirect_uri", redirectUri)
            parameters.append("response_type", "code")
            parameters.append("scope", GoogleScopes.requestValue)
            parameters.append("code_challenge", challenge)
            parameters.append("code_challenge_method", "S256")
            parameters.append("state", state)
            parameters.append("access_type", "offline")
            // Google only returns a refresh token when the consent screen is shown, so it is always requested.
            parameters.append("prompt", if (loginHint == null) "consent select_account" else "consent")
            loginHint?.let { parameters.append("login_hint", it) }
        }.buildString()

    private suspend fun errorCode(response: HttpResponse): String =
        try {
            response.body<TokenError>().error ?: "HTTP ${response.status.value}"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "HTTP ${response.status.value}"
        }

    private suspend fun lockFor(accountId: String): Mutex = refreshLocksGuard.withLock { refreshLocks.getOrPut(accountId) { Mutex() } }

    private fun nowSeconds(): Long = clock.now().epochSeconds

    private fun expiry(expiresInSeconds: Long): Long = nowSeconds() + expiresInSeconds

    @Serializable
    private data class TokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("expires_in") val expiresIn: Long = 0,
        @SerialName("refresh_token") val refreshToken: String? = null,
        val scope: String? = null,
    )

    @Serializable
    private data class TokenError(val error: String? = null)

    companion object {
        const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        const val REVOKE_URL = "https://oauth2.googleapis.com/revoke"

        /** An access token with less than this left is refreshed before use. */
        const val MIN_VALIDITY_SECONDS = 60L
        private const val VERIFIER_BYTES = 32
        private const val STATE_BYTES = 16

        private val Base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

        fun base64Url(bytes: ByteArray): String = Base64Url.encode(bytes)

        /** Decoded query parameters of [url]; works for custom-scheme redirect URLs too. */
        fun parseQuery(url: String): Map<String, String> =
            url.substringAfter('?', "").substringBefore('#')
                .split('&')
                .filter { it.isNotEmpty() }
                .associate { pair ->
                    pair.substringBefore('=').decodeURLQueryComponent() to
                        pair.substringAfter('=', "").decodeURLQueryComponent(plusIsSpace = true)
                }
    }
}
