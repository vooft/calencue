@file:OptIn(ExperimentalWasmJsInterop::class)

package io.github.vooft.calencue.auth

import kotlin.coroutines.resume
import kotlin.js.ExperimentalWasmJsInterop
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

// The functions below are the whole JavaScript surface of the web sign-in. They are written as single
// expressions over plain strings, numbers and callbacks so that the same source compiles for both
// Kotlin/JS and Kotlin/Wasm.

private fun gisLoad(onReady: () -> Unit, onError: () -> Unit): Unit = js(
    """(function () {
        if (window.google && window.google.accounts && window.google.accounts.oauth2) { onReady(); return; }
        var script = document.createElement('script');
        script.src = 'https://accounts.google.com/gsi/client';
        script.async = true;
        script.onload = function () { onReady(); };
        script.onerror = function () { script.remove(); onError(); };
        document.head.appendChild(script);
    })()""",
)

private fun gisRequestToken(
    clientId: String,
    scope: String,
    prompt: String,
    loginHint: String,
    onToken: (accessToken: String, expiresIn: Int, scope: String) -> Unit,
    onError: (code: String) -> Unit,
): Unit = js(
    """(function () {
        var client = window.google.accounts.oauth2.initTokenClient({
            client_id: clientId,
            scope: scope,
            prompt: prompt,
            login_hint: loginHint ? loginHint : undefined,
            callback: function (response) {
                if (response.error || !response.access_token) {
                    onError(String(response.error || 'unknown'));
                } else {
                    onToken(String(response.access_token), Number(response.expires_in) | 0, String(response.scope || ''));
                }
            },
            error_callback: function (error) { onError(String((error && error.type) || 'unknown')); }
        });
        client.requestAccessToken();
    })()""",
)

private fun gisRevoke(accessToken: String, onDone: () -> Unit): Unit = js(
    """(function () {
        if (window.google && window.google.accounts && window.google.accounts.oauth2) {
            window.google.accounts.oauth2.revoke(accessToken, function () { onDone(); });
        } else {
            onDone();
        }
    })()""",
)

/** Google Identity Services' token client: a popup that returns an access token to the page. */
class GisTokenClient(private val clientId: String) : TokenGrantClient {
    private var loading: CompletableDeferred<Boolean>? = null

    /**
     * Starts loading Google's script. Called at startup so that a later click can open the popup
     * while the browser still counts it as caused by that click.
     */
    fun preload() {
        if (loading != null) return
        val result = CompletableDeferred<Boolean>()
        loading = result
        gisLoad(onReady = { result.complete(true) }, onError = { result.complete(false) })
    }

    private suspend fun ensureLoaded(): Boolean {
        preload()
        val loaded = loading?.await() ?: false
        // A failed load is retried on the next attempt.
        if (!loaded) loading = null
        return loaded
    }

    override suspend fun requestToken(loginHint: String?): TokenGrant {
        if (!ensureLoaded()) return TokenGrant.Failed("Google sign-in could not be loaded. Check your connection and try again.")
        return suspendCancellableCoroutine { continuation ->
            gisRequestToken(
                clientId = clientId,
                scope = GoogleScopes.requestValue,
                // An empty prompt lets Google skip screens the user has already been through.
                prompt = if (loginHint == null) "select_account" else "",
                loginHint = loginHint.orEmpty(),
                onToken = { accessToken, expiresIn, scope ->
                    if (continuation.isActive) continuation.resume(TokenGrant.Granted(accessToken, expiresIn.toLong(), scope))
                },
                onError = { code -> if (continuation.isActive) continuation.resume(grantFor(code)) },
            )
        }
    }

    override suspend fun revoke(accessToken: String) {
        // Google's callback is not guaranteed to fire, for example when the token has already expired.
        withTimeoutOrNull(REVOKE_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                gisRevoke(accessToken) { if (continuation.isActive) continuation.resume(Unit) }
            }
        }
    }

    private fun grantFor(code: String): TokenGrant = when (code) {
        "popup_closed", "access_denied", "user_cancel" -> TokenGrant.Cancelled
        "popup_failed_to_open" -> TokenGrant.Failed("The browser blocked the Google sign-in window. Allow pop-ups for this page and try again.")
        else -> TokenGrant.Failed("Google sign-in failed ($code).")
    }

    private companion object {
        const val REVOKE_TIMEOUT_MS = 5_000L
    }
}
