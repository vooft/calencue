package io.github.vooft.calencue.di

import android.content.Context
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings
import io.github.vooft.calencue.AndroidApp
import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.auth.UnavailableAuthenticator
import io.github.vooft.calencue.config.RequiredConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.core.module.Module
import org.koin.dsl.module

actual val platformModule: Module = module {
    single<HttpClientEngine> { OkHttp.create() }
    // Android is identified by package name and signing certificate; no client id is needed in code.
    single { RequiredConfig(emptyList()) }
    single<Settings>(PreferencesSettings) {
        SharedPreferencesSettings(AndroidApp.context.getSharedPreferences("calencue", Context.MODE_PRIVATE))
    }
    single<GoogleAuthenticator> { UnavailableAuthenticator("Android") }
}
