package io.github.vooft.calencue.di

import com.russhwolf.settings.Settings
import com.russhwolf.settings.StorageSettings
import io.github.vooft.calencue.auth.GisTokenClient
import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.auth.PopupTokenAuthenticator
import io.github.vooft.calencue.auth.TokenStore
import io.github.vooft.calencue.config.BuildConfig
import io.github.vooft.calencue.config.RequiredConfig
import io.github.vooft.calencue.reminders.NoReminderNotifier
import io.github.vooft.calencue.reminders.ReminderNotifier
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.js.Js
import org.koin.core.module.Module
import org.koin.dsl.module

actual val platformModule: Module = module {
    single<HttpClientEngine> { Js.create() }
    single { RequiredConfig.of(RequiredConfig.KEY_WEB_CLIENT_ID to BuildConfig.WEB_CLIENT_ID) }
    // localStorage: preferences and the hour-long access tokens share it, under different keys.
    single<Settings>(PreferencesSettings) { StorageSettings() }
    // A browser tab cannot be relied on to be open when a reminder is due.
    single<ReminderNotifier> { NoReminderNotifier }
    single<GoogleAuthenticator> {
        val client = GisTokenClient(BuildConfig.WEB_CLIENT_ID)
        if (get<RequiredConfig>().isComplete) client.preload()
        PopupTokenAuthenticator(client, TokenStore(get(PreferencesSettings), get()), get(), get(), get())
    }
}
