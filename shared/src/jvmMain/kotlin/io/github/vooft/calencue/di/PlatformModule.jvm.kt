package io.github.vooft.calencue.di

import com.russhwolf.settings.PreferencesSettings as JavaPreferencesSettings
import com.russhwolf.settings.Settings
import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.auth.JvmPkceCrypto
import io.github.vooft.calencue.auth.LoopbackAuthBrowser
import io.github.vooft.calencue.auth.OAuthClient
import io.github.vooft.calencue.auth.PkceAuthenticator
import io.github.vooft.calencue.auth.TokenStore
import io.github.vooft.calencue.config.BuildConfig
import io.github.vooft.calencue.config.RequiredConfig
import io.github.vooft.calencue.reminders.DesktopReminderNotifier
import io.github.vooft.calencue.reminders.ReminderNotifier
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.java.Java
import java.util.prefs.Preferences
import org.koin.core.module.Module
import org.koin.dsl.module

private const val PREFERENCES_NODE = "io/github/vooft/calencue"

actual val platformModule: Module = module {
    single<HttpClientEngine> { Java.create() }
    single {
        RequiredConfig.of(
            RequiredConfig.KEY_DESKTOP_CLIENT_ID to BuildConfig.DESKTOP_CLIENT_ID,
            RequiredConfig.KEY_DESKTOP_CLIENT_SECRET to BuildConfig.DESKTOP_CLIENT_SECRET,
        )
    }
    single<Settings>(PreferencesSettings) {
        JavaPreferencesSettings(Preferences.userRoot().node("$PREFERENCES_NODE/preferences"))
    }
    // Plain user preferences: accepted for v1, see docs/architecture.md (D14).
    single<Settings>(TokenSettings) {
        JavaPreferencesSettings(Preferences.userRoot().node("$PREFERENCES_NODE/tokens"))
    }
    single<ReminderNotifier> { DesktopReminderNotifier(get(), get()) }
    single<GoogleAuthenticator> {
        PkceAuthenticator(
            oauthClient = OAuthClient(BuildConfig.DESKTOP_CLIENT_ID, BuildConfig.DESKTOP_CLIENT_SECRET),
            browser = LoopbackAuthBrowser(),
            crypto = JvmPkceCrypto,
            tokenStore = TokenStore(get(TokenSettings), get()),
            httpClient = get(),
            userInfoApi = get(),
            clock = get(),
            logger = get(),
        )
    }
}
