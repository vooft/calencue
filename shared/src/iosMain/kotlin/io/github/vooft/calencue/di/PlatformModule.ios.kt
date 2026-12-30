package io.github.vooft.calencue.di

import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.auth.UnavailableAuthenticator
import io.github.vooft.calencue.config.BuildConfig
import io.github.vooft.calencue.config.RequiredConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import org.koin.core.module.Module
import org.koin.dsl.module
import platform.Foundation.NSUserDefaults

actual val platformModule: Module = module {
    single<HttpClientEngine> { Darwin.create() }
    single { RequiredConfig.of(RequiredConfig.KEY_IOS_CLIENT_ID to BuildConfig.IOS_CLIENT_ID) }
    single<Settings>(PreferencesSettings) { NSUserDefaultsSettings(NSUserDefaults.standardUserDefaults) }
    single<GoogleAuthenticator> { UnavailableAuthenticator("iOS") }
}
