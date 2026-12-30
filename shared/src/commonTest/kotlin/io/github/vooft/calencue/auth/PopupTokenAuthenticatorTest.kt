package io.github.vooft.calencue.auth

import com.russhwolf.settings.MapSettings
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.testing.MutableClock
import io.github.vooft.calencue.testing.mockClient
import io.github.vooft.calencue.testing.respondJson
import io.github.vooft.calencue.util.NoLogger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.http.HttpStatusCode
import kotlin.time.Duration.Companion.minutes

class PopupTokenAuthenticatorTest : FunSpec({
    val account = Account("sub-1", "me@example.com", "Me")
    val allScopes = "openid email profile " + GoogleScopes.required.joinToString(" ")

    class Harness(var grant: TokenGrant, userInfoStatus: HttpStatusCode = HttpStatusCode.OK) {
        val hints = mutableListOf<String?>()
        val revoked = mutableListOf<String>()
        val clock = MutableClock()
        val storage = MapSettings()
        val tokenStore = TokenStore(storage, AppJson)
        private val client = object : TokenGrantClient {
            override suspend fun requestToken(loginHint: String?): TokenGrant {
                hints += loginHint
                return grant
            }

            override suspend fun revoke(accessToken: String) {
                revoked += accessToken
            }
        }
        val authenticator = PopupTokenAuthenticator(
            client,
            tokenStore,
            UserInfoApi(mockClient { respondJson("""{"sub":"sub-1","email":"me@example.com","name":"Me"}""", userInfoStatus) }),
            clock,
            NoLogger,
        )
    }

    test("a granted token signs the account in and is stored with its expiry") {
        val h = Harness(TokenGrant.Granted("access-1", 3599, allScopes))
        h.authenticator.signIn() shouldBe SignInResult.Success(account)
        h.hints shouldBe listOf(null)
        h.tokenStore.load("sub-1") shouldBe StoredTokens(null, "access-1", h.clock.now().epochSeconds + 3599)
        h.authenticator.accessToken(account) shouldBe TokenResult.Token("access-1")
    }

    test("the login hint is passed on when re-authorising") {
        val h = Harness(TokenGrant.Cancelled)
        h.authenticator.signIn("me@example.com") shouldBe SignInResult.Cancelled
        h.hints shouldBe listOf("me@example.com")
    }

    test("failures and missing permissions are reported and nothing is stored") {
        Harness(TokenGrant.Failed("Popup blocked")).authenticator.signIn() shouldBe SignInResult.Failed("Popup blocked")

        val partial = Harness(TokenGrant.Granted("access-1", 3599, "openid ${GoogleScopes.CALENDAR_LIST} ${GoogleScopes.CALENDAR_EVENTS}"))
        partial.authenticator.signIn() shouldBe SignInResult.MissingScopes(setOf(GoogleScopes.DRIVE_FILE))
        partial.revoked shouldBe listOf("access-1")
        partial.tokenStore.load("sub-1") shouldBe null

        val noProfile = Harness(TokenGrant.Granted("access-1", 3599, allScopes), HttpStatusCode.BadRequest)
        noProfile.authenticator.signIn().shouldBeInstanceOf<SignInResult.Failed>()
        noProfile.tokenStore.load("sub-1") shouldBe null
    }

    test("a token is used until a minute before it expires, then the user has to sign in again") {
        val h = Harness(TokenGrant.Granted("access-1", 3600, allScopes))
        h.authenticator.signIn()

        h.clock.instant += 58.minutes
        h.authenticator.accessToken(account) shouldBe TokenResult.Token("access-1")
        h.clock.instant += 1.minutes
        h.authenticator.accessToken(account) shouldBe TokenResult.NeedsSignIn
        h.tokenStore.load("sub-1") shouldBe null
    }

    test("a rejected token cannot be refreshed") {
        val h = Harness(TokenGrant.Granted("access-1", 3600, allScopes))
        h.authenticator.signIn()
        h.authenticator.accessToken(account, forceRefresh = true) shouldBe TokenResult.NeedsSignIn
        h.authenticator.accessToken(account) shouldBe TokenResult.NeedsSignIn
    }

    test("a stored token survives a reload of the page") {
        val h = Harness(TokenGrant.Granted("access-1", 3600, allScopes))
        h.authenticator.signIn()
        TokenStore(h.storage, AppJson).load("sub-1")?.accessToken shouldBe "access-1"
    }

    test("sign-out revokes and forgets the token; an unknown account needs sign-in") {
        val h = Harness(TokenGrant.Granted("access-1", 3600, allScopes))
        h.authenticator.accessToken(account) shouldBe TokenResult.NeedsSignIn
        h.authenticator.signIn()
        h.authenticator.signOut(account)
        h.revoked shouldBe listOf("access-1")
        h.tokenStore.load("sub-1") shouldBe null
    }
})
