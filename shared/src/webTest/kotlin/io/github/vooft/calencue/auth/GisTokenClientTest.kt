@file:OptIn(ExperimentalWasmJsInterop::class)

package io.github.vooft.calencue.auth

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.js.ExperimentalWasmJsInterop

/** Replaces Google's script with a stand-in that answers a token request according to [mode]. */
private fun installFakeGis(mode: String): Unit = js(
    """(function () {
        window.__gisRevoked = '';
        window.google = { accounts: { oauth2: {
            initTokenClient: function (config) {
                window.__gisConfig = config;
                return { requestAccessToken: function () {
                    if (mode === 'grant') {
                        config.callback({ access_token: 'token-1', expires_in: '3599', scope: config.scope });
                    } else if (mode === 'denied') {
                        config.callback({ error: 'access_denied' });
                    } else {
                        config.error_callback({ type: mode });
                    }
                } };
            },
            revoke: function (token, done) { window.__gisRevoked = token; done(); }
        } } };
    })()""",
)

private fun lastConfigValue(name: String): String = js("String(window.__gisConfig[name])")

private fun revokedToken(): String = js("String(window.__gisRevoked)")

class GisTokenClientTest : FunSpec({
    test("a granted token arrives with its lifetime and scopes") {
        installFakeGis("grant")
        GisTokenClient("client-id").requestToken(loginHint = null) shouldBe
            TokenGrant.Granted("token-1", 3599, GoogleScopes.requestValue)
        lastConfigValue("client_id") shouldBe "client-id"
        lastConfigValue("scope") shouldBe GoogleScopes.requestValue
        lastConfigValue("prompt") shouldBe "select_account"
        lastConfigValue("login_hint") shouldBe "undefined"
    }

    test("re-authorising passes the login hint and no forced prompt") {
        installFakeGis("grant")
        GisTokenClient("client-id").requestToken(loginHint = "me@example.com")
        lastConfigValue("prompt") shouldBe ""
        lastConfigValue("login_hint") shouldBe "me@example.com"
    }

    test("a closed popup or a refusal is a cancellation; a blocked popup is explained") {
        installFakeGis("popup_closed")
        GisTokenClient("client-id").requestToken(null) shouldBe TokenGrant.Cancelled
        installFakeGis("denied")
        GisTokenClient("client-id").requestToken(null) shouldBe TokenGrant.Cancelled
        installFakeGis("popup_failed_to_open")
        GisTokenClient("client-id").requestToken(null) shouldBe
            TokenGrant.Failed("The browser blocked the Google sign-in window. Allow pop-ups for this page and try again.")
    }

    test("revoking hands the token to Google") {
        installFakeGis("grant")
        GisTokenClient("client-id").revoke("token-1")
        revokedToken() shouldBe "token-1"
    }
})
