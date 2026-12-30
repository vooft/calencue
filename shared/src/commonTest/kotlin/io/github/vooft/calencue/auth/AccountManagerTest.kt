package io.github.vooft.calencue.auth

import com.russhwolf.settings.MapSettings
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.settings.AppSettings
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class FakeAuthenticator : GoogleAuthenticator {
    var nextSignIn: SignInResult = SignInResult.Cancelled
    var tokens: MutableMap<String, TokenResult> = mutableMapOf()
    val signInHints = mutableListOf<String?>()
    val signedOut = mutableListOf<String>()
    val tokenRequests = mutableListOf<Pair<String, Boolean>>()

    override suspend fun signIn(loginHint: String?): SignInResult {
        signInHints += loginHint
        return nextSignIn
    }

    override suspend fun accessToken(account: Account, forceRefresh: Boolean): TokenResult {
        tokenRequests += account.id to forceRefresh
        return tokens[account.id] ?: TokenResult.Token("token-${account.id}")
    }

    override suspend fun signOut(account: Account) {
        signedOut += account.id
    }
}

class AccountManagerTest : FunSpec({
    val alice = Account("1", "alice@example.com", "Alice")
    val bob = Account("2", "bob@work.example", "Bob")

    fun fixture(storage: MapSettings = MapSettings()): Triple<AccountManager, FakeAuthenticator, AppSettings> {
        val authenticator = FakeAuthenticator()
        val settings = AppSettings(storage, AppJson)
        return Triple(AccountManager(authenticator, settings), authenticator, settings)
    }

    test("starts empty") {
        val (manager) = fixture()
        manager.state.value shouldBe AccountsState()
        manager.state.value.activeAccount shouldBe null
    }

    test("adding accounts makes the newest active") {
        val (manager, authenticator) = fixture()
        authenticator.nextSignIn = SignInResult.Success(alice)
        manager.addAccount() shouldBe SignInResult.Success(alice)
        authenticator.nextSignIn = SignInResult.Success(bob)
        manager.addAccount()

        manager.state.value.accounts shouldBe listOf(alice, bob)
        manager.state.value.activeAccount shouldBe bob
        authenticator.signInHints shouldBe listOf(null, null)
    }

    test("adding an account twice updates it in place") {
        val (manager, authenticator) = fixture()
        authenticator.nextSignIn = SignInResult.Success(alice)
        manager.addAccount()
        authenticator.nextSignIn = SignInResult.Success(bob)
        manager.addAccount()
        authenticator.nextSignIn = SignInResult.Success(alice.copy(displayName = "Alice A."))
        manager.addAccount()

        manager.state.value.accounts shouldBe listOf(alice.copy(displayName = "Alice A."), bob)
        manager.state.value.activeAccountId shouldBe "1"
    }

    test("a failed or cancelled sign-in changes nothing") {
        val (manager, authenticator) = fixture()
        authenticator.nextSignIn = SignInResult.MissingScopes(setOf(GoogleScopes.DRIVE_FILE))
        manager.addAccount() shouldBe SignInResult.MissingScopes(setOf(GoogleScopes.DRIVE_FILE))
        manager.state.value shouldBe AccountsState()
    }

    test("switching, and ignoring unknown accounts") {
        val (manager, authenticator) = fixture()
        authenticator.nextSignIn = SignInResult.Success(alice)
        manager.addAccount()
        authenticator.nextSignIn = SignInResult.Success(bob)
        manager.addAccount()

        manager.switchTo("1")
        manager.state.value.activeAccountId shouldBe "1"
        manager.switchTo("unknown")
        manager.state.value.activeAccountId shouldBe "1"
    }

    test("signing out the active account activates the next one and clears its settings") {
        val (manager, authenticator, settings) = fixture()
        authenticator.nextSignIn = SignInResult.Success(alice)
        manager.addAccount()
        authenticator.nextSignIn = SignInResult.Success(bob)
        manager.addAccount()
        settings.setCalendarVisibility("2", mapOf("cal" to false))

        manager.signOut("2")

        manager.state.value.accounts shouldBe listOf(alice)
        manager.state.value.activeAccountId shouldBe "1"
        authenticator.signedOut shouldBe listOf("2")
        settings.calendarVisibility("2") shouldBe emptyMap()

        manager.signOut("1")
        manager.state.value shouldBe AccountsState()
    }

    test("accounts and the active one survive a restart") {
        val storage = MapSettings()
        val (manager, authenticator) = fixture(storage)
        authenticator.nextSignIn = SignInResult.Success(alice)
        manager.addAccount()
        authenticator.nextSignIn = SignInResult.Success(bob)
        manager.addAccount()
        manager.switchTo("1")

        val (restarted) = fixture(storage)
        restarted.state.value.accounts shouldBe listOf(alice, bob)
        restarted.state.value.activeAccountId shouldBe "1"
    }

    test("a token that needs sign-in flags the account until it signs in again") {
        val (manager, authenticator) = fixture()
        authenticator.nextSignIn = SignInResult.Success(alice)
        manager.addAccount()

        manager.tokenFor("1") shouldBe TokenResult.Token("token-1")
        manager.state.value.statusOf("1") shouldBe AccountStatus.READY

        authenticator.tokens["1"] = TokenResult.NeedsSignIn
        manager.tokenFor("1", forceRefresh = true) shouldBe TokenResult.NeedsSignIn
        manager.state.value.statusOf("1") shouldBe AccountStatus.NEEDS_SIGN_IN
        authenticator.tokenRequests.last() shouldBe ("1" to true)

        manager.reauthorise("1")
        authenticator.signInHints.last() shouldBe "alice@example.com"
        manager.state.value.statusOf("1") shouldBe AccountStatus.READY
    }

    test("an unknown account has no token") {
        val (manager) = fixture()
        manager.tokenFor("nope") shouldBe TokenResult.NeedsSignIn
    }
})
