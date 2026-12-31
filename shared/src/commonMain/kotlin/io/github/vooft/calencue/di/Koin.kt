package io.github.vooft.calencue.di

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.UserInfoApi
import io.github.vooft.calencue.calendar.CalendarRepository
import io.github.vooft.calencue.google.CalendarApi
import io.github.vooft.calencue.google.DriveApi
import io.github.vooft.calencue.google.GoogleHttp
import io.github.vooft.calencue.google.KtorCalendarApi
import io.github.vooft.calencue.google.KtorDriveApi
import io.github.vooft.calencue.google.KtorSheetsApi
import io.github.vooft.calencue.google.SheetsApi
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.refresh.RefreshCoordinator
import io.github.vooft.calencue.reminders.ReminderScheduler
import io.github.vooft.calencue.state.AccountsViewModel
import io.github.vooft.calencue.state.EventPanelViewModel
import io.github.vooft.calencue.state.NoteTemplateViewModel
import io.github.vooft.calencue.state.WeekViewModel
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.google.createHttpClient
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.util.Logger
import io.github.vooft.calencue.util.PrintLogger
import io.ktor.client.HttpClient
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.json.Json
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

/** Qualifier of the `Settings` instance holding preferences. */
val PreferencesSettings = named("preferences")

/** Qualifier of the `Settings` instance holding OAuth tokens, on platforms that store them. */
val TokenSettings = named("tokens")

/**
 * Platform-specific bindings: `HttpClientEngine`, `RequiredConfig`, the [PreferencesSettings] instance, the
 * `GoogleAuthenticator` and the `ReminderNotifier`.
 */
expect val platformModule: Module

val commonModule: Module = module {
    single<Logger> { PrintLogger }
    single<Json> { AppJson }
    single<Clock> { Clock.System }
    single<HttpClient> { createHttpClient(get(), get()) }
    single { AppSettings(get(PreferencesSettings), get()) }
    single { UserInfoApi(get()) }
    single { AccountManager(get(), get()) }

    single<TimeZone> { TimeZoneContext.System.currentTimeZone() }
    // The state layer is confined to one coroutine at a time instead of being made thread-safe.
    single<CoroutineScope> {
        val logger = get<Logger>()
        CoroutineScope(
            SupervisorJob() +
                Dispatchers.Default.limitedParallelism(1) +
                CoroutineExceptionHandler { _, failure -> logger.warn("Unexpected failure in the state layer", failure) },
        )
    }

    single { GoogleHttp(get(), get(), get()) }
    single<CalendarApi> { KtorCalendarApi(get()) }
    single<DriveApi> { KtorDriveApi(get()) }
    single<SheetsApi> { KtorSheetsApi(get()) }
    single { CalendarRepository(get()) }
    single { NotesStore(get(), get(), get(), get()) }
    single { RefreshCoordinator(get(), get(), get(), get(), get(), get(), get(), get()) }
    single { ReminderScheduler(get(), get(), get(), get(), get(), get(), get(), get(), get()) }

    single { WeekViewModel(get(), get(), get(), get(), get(), get(), get()) }
    single { EventPanelViewModel(get(), get(), get(), get(), get()) }
    single { AccountsViewModel(get(), get()) }
    single { NoteTemplateViewModel(get(), get(), get(), get()) }
}

/** Starts Koin once per process; later calls are ignored. */
fun initKoin() {
    if (KoinPlatform.getKoinOrNull() != null) return
    startKoin {
        modules(commonModule, platformModule)
    }
}
