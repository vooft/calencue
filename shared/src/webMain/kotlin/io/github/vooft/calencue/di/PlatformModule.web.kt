package io.github.vooft.calencue.di

import com.russhwolf.settings.Settings
import com.russhwolf.settings.StorageSettings
import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.auth.UnavailableAuthenticator
import io.github.vooft.calencue.config.BuildConfig
import io.github.vooft.calencue.config.RequiredConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.js.Js
import org.koin.core.module.Module
import org.koin.dsl.module

actual val platformModule: Module = module {
    single<HttpClientEngine> { Js.create() }
    single { RequiredConfig.of(RequiredConfig.KEY_WEB_CLIENT_ID to BuildConfig.WEB_CLIENT_ID) }
    single<Settings>(PreferencesSettings) { StorageSettings() }
    single<GoogleAuthenticator> { UnavailableAuthenticator("the web") }
}
