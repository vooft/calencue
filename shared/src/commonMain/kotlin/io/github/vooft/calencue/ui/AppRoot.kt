package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.vooft.calencue.config.RequiredConfig
import io.github.vooft.calencue.refresh.RefreshCoordinator
import io.github.vooft.calencue.reminders.ReminderScheduler
import io.github.vooft.calencue.state.AccountsViewModel
import org.koin.compose.koinInject

/** Top-level switch between the not-configured, signed-out and main states. */
@Composable
fun AppRoot() {
    val config = koinInject<RequiredConfig>()
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (!config.isComplete) {
            NotConfiguredScreen(config)
            return@Surface
        }
        val accounts = koinInject<AccountsViewModel>()
        val accountsState by accounts.accountsState.collectAsState()
        if (accountsState.accounts.isEmpty()) {
            val signIn by accounts.signIn.collectAsState()
            SignInScreen(signIn, onSignIn = accounts::addAccount, onCancel = accounts::cancelSignIn)
        } else {
            val coordinator = koinInject<RefreshCoordinator>()
            // Also what starts the reminder scheduler: it is created here, once someone is signed in.
            val reminders = koinInject<ReminderScheduler>()
            LifecycleEventEffect(Lifecycle.Event.ON_START) {
                coordinator.onForeground()
                reminders.onForeground()
            }
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) { coordinator.onBackground() }
            MainScreen(
                weekViewModel = koinInject(),
                panelViewModel = koinInject(),
                accountsViewModel = accounts,
                templateViewModel = koinInject(),
                settings = koinInject(),
                reminders = reminders,
                notesLoadFailed = coordinator.notesLoadFailed,
                clock = koinInject(),
                zone = koinInject(),
            )
        }
    }
}
