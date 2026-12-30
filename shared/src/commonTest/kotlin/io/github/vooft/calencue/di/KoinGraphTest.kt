package io.github.vooft.calencue.di

import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.FakeAuthenticator
import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.config.RequiredConfig
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.refresh.LoadState
import io.github.vooft.calencue.refresh.RefreshCoordinator
import io.github.vooft.calencue.reminders.NoReminderNotifier
import io.github.vooft.calencue.reminders.ReminderNotifier
import io.github.vooft.calencue.reminders.ReminderScheduler
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.state.AccountsViewModel
import io.github.vooft.calencue.state.EventPanelViewModel
import io.github.vooft.calencue.state.WeekViewModel
import io.github.vooft.calencue.testing.respondJson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Koin only fails on a missing binding when the object is first requested, so every root is requested here. */
class KoinGraphTest : FunSpec({
    test("the common module resolves every object the UI asks for") {
        val platform = module {
            single<HttpClientEngine> { MockEngine { respondJson("{}") } }
            single { RequiredConfig(emptyList()) }
            single<Settings>(PreferencesSettings) { MapSettings() }
            single<GoogleAuthenticator> { FakeAuthenticator() }
            single<ReminderNotifier> { NoReminderNotifier }
        }
        val app = koinApplication { modules(commonModule, platform) }
        try {
            val koin = app.koin
            koin.get<RequiredConfig>().isComplete shouldBe true
            koin.get<AppSettings>()
            koin.get<AccountManager>().state.value.accounts shouldBe emptyList()
            koin.get<NotesStore>()
            koin.get<RefreshCoordinator>().loadState.value shouldBe LoadState.Idle
            koin.get<AccountsViewModel>().signIn.value.inProgress shouldBe false
            koin.get<EventPanelViewModel>().state.value shouldBe null
            koin.get<WeekViewModel>().state.value.hasData shouldBe false
            koin.get<ReminderScheduler>().isSupported shouldBe false
            koin.get<CoroutineScope>().cancel()
        } finally {
            app.close()
        }
    }
})
