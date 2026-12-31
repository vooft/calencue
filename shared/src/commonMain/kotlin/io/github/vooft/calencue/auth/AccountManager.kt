package io.github.vooft.calencue.auth

import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.settings.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

enum class AccountStatus { READY, NEEDS_SIGN_IN }

data class AccountsState(
    val accounts: List<Account> = emptyList(),
    val activeAccountId: String? = null,
    val status: Map<String, AccountStatus> = emptyMap(),
) {
    val activeAccount: Account? get() = accounts.firstOrNull { it.id == activeAccountId }

    fun statusOf(accountId: String): AccountStatus = status[accountId] ?: AccountStatus.READY
}

/** Keeps the list of signed-in accounts, the active one, and hands out their access tokens. */
class AccountManager(
    private val authenticator: GoogleAuthenticator,
    private val settings: AppSettings,
) {
    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<AccountsState> = _state.asStateFlow()

    /** Shows Google's account chooser and adds, or updates, the chosen account and makes it active. */
    suspend fun addAccount(): SignInResult = signIn(loginHint = null)

    /** Signs in again to an account that is already known, e.g. after its grant was revoked. */
    suspend fun reauthorise(accountId: String): SignInResult {
        val account = _state.value.accounts.firstOrNull { it.id == accountId } ?: return addAccount()
        return signIn(loginHint = account.email)
    }

    private suspend fun signIn(loginHint: String?): SignInResult {
        val result = authenticator.signIn(loginHint)
        if (result is SignInResult.Success) {
            val account = result.account
            update { state ->
                val others = state.accounts.filterNot { it.id == account.id }
                val isNew = others.size == state.accounts.size
                val accounts = if (isNew) state.accounts + account else state.accounts.map { if (it.id == account.id) account else it }
                state.copy(accounts = accounts, activeAccountId = account.id, status = state.status - account.id)
            }
        }
        return result
    }

    fun switchTo(accountId: String) {
        update { state -> if (state.accounts.any { it.id == accountId }) state.copy(activeAccountId = accountId) else state }
    }

    /** Signs out of [accountId]. If it was active, the next remaining account becomes active. */
    suspend fun signOut(accountId: String) {
        val account = _state.value.accounts.firstOrNull { it.id == accountId } ?: return
        update { state ->
            val remaining = state.accounts.filterNot { it.id == accountId }
            state.copy(
                accounts = remaining,
                activeAccountId = if (state.activeAccountId == accountId) remaining.firstOrNull()?.id else state.activeAccountId,
                status = state.status - accountId,
            )
        }
        settings.clearAccount(accountId)
        authenticator.signOut(account)
    }

    /** A valid access token for [accountId]. An account that needs interaction is flagged in [state]. */
    suspend fun tokenFor(accountId: String, forceRefresh: Boolean = false): TokenResult {
        val account = _state.value.accounts.firstOrNull { it.id == accountId } ?: return TokenResult.NeedsSignIn
        val result = authenticator.accessToken(account, forceRefresh)
        if (result is TokenResult.NeedsSignIn) markNeedsSignIn(accountId)
        return result
    }

    /** Called when Google keeps rejecting the account's token. */
    fun markNeedsSignIn(accountId: String) {
        _state.update { state ->
            if (state.accounts.any { it.id == accountId }) state.copy(status = state.status + (accountId to AccountStatus.NEEDS_SIGN_IN)) else state
        }
    }

    private fun loadState(): AccountsState {
        val accounts = settings.accounts
        val active = settings.activeAccountId?.takeIf { id -> accounts.any { it.id == id } } ?: accounts.firstOrNull()?.id
        return AccountsState(accounts = accounts, activeAccountId = active)
    }

    private fun update(transform: (AccountsState) -> AccountsState) {
        val updated = _state.updateAndGet(transform)
        settings.accounts = updated.accounts
        settings.activeAccountId = updated.activeAccountId
    }
}
