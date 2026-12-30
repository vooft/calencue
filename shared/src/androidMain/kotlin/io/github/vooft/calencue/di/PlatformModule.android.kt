package io.github.vooft.calencue.di

import android.content.Context
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings
import io.github.vooft.calencue.AndroidApp
import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.auth.PlayServicesAuthenticator
import io.github.vooft.calencue.config.RequiredConfig
import io.github.vooft.calencue.reminders.AndroidReminderNotifier
import io.github.vooft.calencue.reminders.ReminderNotifier
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.core.module.Module
import org.koin.dsl.module

actual val platformModule: Module = module {
    single<HttpClientEngine> { OkHttp.create() }
    // Google identifies the Android app by its package name and signing certificate; no client id is compiled in.
    single { RequiredConfig(emptyList()) }
    single<Settings>(PreferencesSettings) {
        SharedPreferencesSettings(AndroidApp.context.getSharedPreferences("calencue", Context.MODE_PRIVATE))
    }
    single<ReminderNotifier> { AndroidReminderNotifier(AndroidApp.context, AndroidApp.notificationPermissionLauncher, get(), get()) }
    single<GoogleAuthenticator> {
        PlayServicesAuthenticator(AndroidApp.context, AndroidApp.resolutionLauncher, get(), get(), get())
    }
}
