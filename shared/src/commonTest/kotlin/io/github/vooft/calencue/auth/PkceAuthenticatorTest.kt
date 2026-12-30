package io.github.vooft.calencue.auth

import com.russhwolf.settings.MapSettings
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.testing.FakeCrypto
import io.github.vooft.calencue.testing.MutableClock
import io.github.vooft.calencue.testing.formFields
import io.github.vooft.calencue.testing.mockClient
import io.github.vooft.calencue.testing.respondJson
import io.github.vooft.calencue.util.NoLogger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.yield

private const val ALL_SCOPES =
    "openid https://www.googleapis.com/auth/userinfo.email " +
        "https://www.googleapis.com/auth/calendar.calendarlist.readonly " +
        "https://www.googleapis.com/auth/calendar.events.readonly " +
        "https://www.googleapis.com/auth/drive.file"

private const val REDIRECT_URI = "http://127.0.0.1:5555"

class PkceAuthenticatorTest : FunSpec({
    val expectedState = PkceAuthenticator.base64Url(FakeCrypto.randomBytes(16))
    val expectedVerifier = PkceAuthenticator.base64Url(FakeCrypto.randomBytes(32))
    val account = Account("sub-1", "me@example.com", "Me", "https://example.com/me.png")

    class Harness(
        redirect: (authUrl: Url) -> String?,
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) {
        val requests = mutableListOf<HttpRequestData>()
        var authUrl: Url? = null
        val clock = MutableClock()
        val tokenStore = TokenStore(MapSettings(), AppJson)
        private val client = mockClient { request ->
            requests += request
            handler(request)
        }
        private val browser = object : AuthBrowser {
            override suspend fun authorise(authUrl: (redirectUri: String) -> String): AuthRedirect? {
                val url = Url(authUrl(REDIRECT_URI))
                this@Harness.authUrl = url
                return redirect(url)?.let { AuthRedirect(REDIRECT_URI, it) }
            }
        }
        val authenticator = PkceAuthenticator(
            oauthClient = OAuthClient("client-id", "client-secret"),
            browser = browser,
            crypto = FakeCrypto,
            tokenStore = tokenStore,
            httpClient = client,
            userInfoApi = UserInfoApi(client),
            clock = clock,
            logger = NoLogger,
        )
    }

    fun MockRequestHandleScope.googleHappyPath(request: HttpRequestData, scope: String = ALL_SCOPES): HttpResponseData =
        when (request.url.toString()) {
            PkceAuthenticator.TOKEN_URL -> respondJson(
                """{"access_token":"access-1","expires_in":3599,"refresh_token":"refresh-1","scope":"$scope","token_type":"Bearer"}""",
            )
            UserInfoApi.URL -> respondJson(
                """{"sub":"sub-1","email":"me@example.com","name":"Me","picture":"https://example.com/me.png"}""",
            )
            else -> respondJson("{}")
        }

    test("the authorisation URL carries every required parameter") {
        val harness = Harness({ null }) { respondJson("{}") }
        harness.authenticator.signIn() shouldBe SignInResult.Cancelled

        val url = checkNotNull(harness.authUrl)
        "${url.protocol.name}://${url.host}${url.encodedPath}" shouldBe PkceAuthenticator.AUTH_URL
        val parameters = url.parameters
        parameters["client_id"] shouldBe "client-id"
        parameters["redirect_uri"] shouldBe REDIRECT_URI
        parameters["response_type"] shouldBe "code"
        parameters["scope"] shouldBe GoogleScopes.requestValue
        parameters["code_challenge_method"] shouldBe "S256"
        parameters["code_challenge"] shouldBe PkceAuthenticator.base64Url(FakeCrypto.sha256(expectedVerifier.encodeToByteArray()))
        parameters["state"] shouldBe expectedState
        parameters["access_type"] shouldBe "offline"
        parameters["prompt"] shouldBe "consent select_account"
        parameters["login_hint"] shouldBe null
    }

    test("re-authorising passes a login hint and skips the account chooser") {
        val harness = Harness({ null }) { respondJson("{}") }
        harness.authenticator.signIn(loginHint = "me@example.com")
        val parameters = checkNotNull(harness.authUrl).parameters
        parameters["login_hint"] shouldBe "me@example.com"
        parameters["prompt"] shouldBe "consent"
    }

    test("successful sign-in exchanges the code and stores the tokens") {
        val harness = Harness({ "$REDIRECT_URI/?state=$expectedState&code=the%2Fcode&scope=ignored" }) { googleHappyPath(it) }

        harness.authenticator.signIn() shouldBe SignInResult.Success(account)

        val form = harness.requests.first { it.url.toString() == PkceAuthenticator.TOKEN_URL }.formFields()
        form["grant_type"] shouldBe "authorization_code"
        form["code"] shouldBe "the/code"
        form["code_verifier"] shouldBe expectedVerifier
        form["client_id"] shouldBe "client-id"
        form["client_secret"] shouldBe "client-secret"
        form["redirect_uri"] shouldBe REDIRECT_URI
        harness.tokenStore.load("sub-1") shouldBe
            StoredTokens("refresh-1", "access-1", harness.clock.now().epochSeconds + 3599)
    }

    test("a mismatched state is rejected without contacting Google") {
        val harness = Harness({ "$REDIRECT_URI/?state=forged&code=abc" }) { googleHappyPath(it) }
        harness.authenticator.signIn().shouldBeInstanceOf<SignInResult.Failed>()
        harness.requests.size shouldBe 0
    }

    test("access_denied counts as cancelled and other errors as failures") {
        Harness({ "$REDIRECT_URI/?error=access_denied&state=$expectedState" }) { googleHappyPath(it) }
            .authenticator.signIn() shouldBe SignInResult.Cancelled
        Harness({ "$REDIRECT_URI/?error=server_error&state=$expectedState" }) { googleHappyPath(it) }
            .authenticator.signIn().shouldBeInstanceOf<SignInResult.Failed>()
    }

    test("a redirect without a code is a failure") {
        Harness({ "$REDIRECT_URI/?state=$expectedState" }) { googleHappyPath(it) }
            .authenticator.signIn().shouldBeInstanceOf<SignInResult.Failed>()
    }

    test("a missing permission is reported, nothing is stored and the grant is revoked") {
        val granted = ALL_SCOPES.replace(GoogleScopes.DRIVE_FILE, "").trim()
        val harness = Harness({ "$REDIRECT_URI/?state=$expectedState&code=abc" }) { googleHappyPath(it, granted) }

        harness.authenticator.signIn() shouldBe SignInResult.MissingScopes(setOf(GoogleScopes.DRIVE_FILE))

        harness.tokenStore.load("sub-1") shouldBe null
        harness.requests.any { it.url.toString() == PkceAuthenticator.REVOKE_URL } shouldBe true
    }

    test("a rejected code exchange is a failure") {
        val harness = Harness({ "$REDIRECT_URI/?state=$expectedState&code=abc" }) {
            respondJson("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest)
        }
        harness.authenticator.signIn().shouldBeInstanceOf<SignInResult.Failed>()
    }

    test("a valid access token is reused and one close to expiry is refreshed") {
        val harness = Harness({ null }) {
            respondJson("""{"access_token":"access-2","expires_in":3599,"scope":"$ALL_SCOPES"}""")
        }
        val now = harness.clock.now().epochSeconds
        harness.tokenStore.save("sub-1", StoredTokens("refresh-1", "access-1", now + 600))

        harness.authenticator.accessToken(account) shouldBe TokenResult.Token("access-1")
        harness.requests.size shouldBe 0

        harness.clock.instant += 560.seconds
        harness.authenticator.accessToken(account) shouldBe TokenResult.Token("access-2")
        val form = harness.requests.single().formFields()
        form["grant_type"] shouldBe "refresh_token"
        form["refresh_token"] shouldBe "refresh-1"
        form["client_secret"] shouldBe "client-secret"
        // Google did not send a new refresh token, so the old one is kept.
        harness.tokenStore.load("sub-1")?.refreshToken shouldBe "refresh-1"
        harness.tokenStore.load("sub-1")?.accessToken shouldBe "access-2"
    }

    test("forceRefresh refreshes even a valid token") {
        val harness = Harness({ null }) { respondJson("""{"access_token":"access-2","expires_in":3599}""") }
        harness.tokenStore.save("sub-1", StoredTokens("refresh-1", "access-1", harness.clock.now().epochSeconds + 3000))
        harness.authenticator.accessToken(account, forceRefresh = true) shouldBe TokenResult.Token("access-2")
    }

    test("concurrent callers share one refresh") {
        val harness = Harness({ null }) {
            yield()
            respondJson("""{"access_token":"access-2","expires_in":3599}""")
        }
        harness.tokenStore.save("sub-1", StoredTokens("refresh-1", "access-1", 0))

        val results = coroutineScope { List(5) { async { harness.authenticator.accessToken(account) } }.awaitAll() }

        results.toSet() shouldBe setOf(TokenResult.Token("access-2"))
        harness.requests.size shouldBe 1
    }

    test("invalid_grant means the user has to sign in again") {
        val harness = Harness({ null }) { respondJson("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest) }
        harness.tokenStore.save("sub-1", StoredTokens("refresh-1", "access-1", 0))

        harness.authenticator.accessToken(account) shouldBe TokenResult.NeedsSignIn
        harness.tokenStore.load("sub-1") shouldBe null
        harness.authenticator.accessToken(account) shouldBe TokenResult.NeedsSignIn
    }

    test("a network failure during refresh is temporary and keeps the tokens") {
        val harness = Harness({ null }) { throw IllegalStateException("offline") }
        harness.tokenStore.save("sub-1", StoredTokens("refresh-1", "access-1", 0))

        harness.authenticator.accessToken(account).shouldBeInstanceOf<TokenResult.Failed>()
        harness.tokenStore.load("sub-1")?.refreshToken shouldBe "refresh-1"
    }

    test("an account without tokens needs sign-in") {
        Harness({ null }) { respondJson("{}") }.authenticator.accessToken(account) shouldBe TokenResult.NeedsSignIn
    }

    test("sign-out forgets the tokens and revokes the refresh token") {
        val harness = Harness({ null }) { respondJson("{}") }
        harness.tokenStore.save("sub-1", StoredTokens("refresh-1", "access-1", 0))

        harness.authenticator.signOut(account)

        harness.tokenStore.load("sub-1") shouldBe null
        val revoke = harness.requests.single()
        revoke.url.toString() shouldBe PkceAuthenticator.REVOKE_URL
        revoke.formFields()["token"] shouldBe "refresh-1"
    }

    test("query parsing decodes values and tolerates custom schemes") {
        PkceAuthenticator.parseQuery("com.googleusercontent.apps.123:/oauth2redirect?code=4%2F0A&state=x+y#frag") shouldBe
            mapOf("code" to "4/0A", "state" to "x y")
        PkceAuthenticator.parseQuery("http://127.0.0.1:1/") shouldBe emptyMap()
    }

    test("the iOS redirect scheme is the reversed client id") {
        reversedClientIdScheme("123-abc.apps.googleusercontent.com") shouldBe "com.googleusercontent.apps.123-abc"
    }

    test("required scopes are checked against the granted list") {
        GoogleScopes.missing(ALL_SCOPES) shouldBe emptySet()
        GoogleScopes.missing(null as String?) shouldBe GoogleScopes.required.toSet()
        GoogleScopes.missing("openid ${GoogleScopes.CALENDAR_LIST}") shouldBe
            setOf(GoogleScopes.CALENDAR_EVENTS, GoogleScopes.DRIVE_FILE)
    }
})
