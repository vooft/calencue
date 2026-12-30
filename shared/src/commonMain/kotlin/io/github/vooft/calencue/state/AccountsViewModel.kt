package io.github.vooft.calencue.state

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.AccountsState
import io.github.vooft.calencue.auth.GoogleScopes
import io.github.vooft.calencue.auth.SignInResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * @property inProgress A sign-in is waiting for the user to finish in the browser or system dialog.
 * @property error Why the last sign-in did not succeed.
 */
data class SignInUiState(val inProgress: Boolean = false, val error: String? = null)

/** Sign-in, account switching and sign-out. [scope] must execute one coroutine at a time. */
class AccountsViewModel(private val accounts: AccountManager, private val scope: CoroutineScope) {
    val accountsState: StateFlow<AccountsState> get() = accounts.state

    private val _signIn = MutableStateFlow(SignInUiState())
    val signIn: StateFlow<SignInUiState> = _signIn.asStateFlow()

    private var signInJob: Job? = null

    fun addAccount() = startSignIn { accounts.addAccount() }

    fun reauthorise(accountId: String) = startSignIn { accounts.reauthorise(accountId) }

    /** Stops waiting for a sign-in the user abandoned in the browser. */
    fun cancelSignIn() {
        signInJob?.cancel()
        signInJob = null
        _signIn.value = SignInUiState()
    }

    fun dismissError() {
        _signIn.value = _signIn.value.copy(error = null)
    }

    fun switchTo(accountId: String) {
        scope.launch { accounts.switchTo(accountId) }
    }

    fun signOut(accountId: String) {
        scope.launch { accounts.signOut(accountId) }
    }

    private fun startSignIn(block: suspend () -> SignInResult) {
        if (signInJob?.isActive == true) return
        _signIn.value = SignInUiState(inProgress = true)
        signInJob = scope.launch {
            val result = block()
            _signIn.value = SignInUiState(error = errorFor(result))
        }
    }

    private fun errorFor(result: SignInResult): String? = when (result) {
        is SignInResult.Success, SignInResult.Cancelled -> null
        is SignInResult.Failed -> result.message
        is SignInResult.MissingScopes ->
            "CalenCue cannot work without permission to " +
                result.missing.joinToString(" and ") { GoogleScopes.describe(it) } +
                ". Sign in again and leave every box ticked."
    }
}
