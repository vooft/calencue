package io.github.vooft.calencue.di

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.UserInfoApi
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.google.createHttpClient
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.util.Logger
import io.github.vooft.calencue.util.PrintLogger
import io.ktor.client.HttpClient
import kotlin.time.Clock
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
 * Platform-specific bindings: `HttpClientEngine`, `RequiredConfig`, the [PreferencesSettings] instance and the
 * `GoogleAuthenticator`.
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
}

/** Starts Koin once per process; later calls are ignored. */
fun initKoin() {
    if (KoinPlatform.getKoinOrNull() != null) return
    startKoin {
        modules(commonModule, platformModule)
    }
}
