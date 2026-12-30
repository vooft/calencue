package io.github.vooft.calencue.di

import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import com.russhwolf.settings.NSUserDefaultsSettings
import com.russhwolf.settings.Settings
import io.github.vooft.calencue.auth.GoogleAuthenticator
import io.github.vooft.calencue.auth.IosAuthBrowser
import io.github.vooft.calencue.auth.IosPkceCrypto
import io.github.vooft.calencue.auth.OAuthClient
import io.github.vooft.calencue.auth.PkceAuthenticator
import io.github.vooft.calencue.auth.TokenStore
import io.github.vooft.calencue.config.BuildConfig
import io.github.vooft.calencue.config.RequiredConfig
import io.github.vooft.calencue.reminders.IosReminderNotifier
import io.github.vooft.calencue.reminders.ReminderNotifier
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import org.koin.core.module.Module
import org.koin.dsl.module
import platform.Foundation.NSUserDefaults

private const val KEYCHAIN_SERVICE = "io.github.vooft.calencue.tokens"

@OptIn(ExperimentalSettingsImplementation::class)
actual val platformModule: Module = module {
    single<HttpClientEngine> { Darwin.create() }
    single { RequiredConfig.of(RequiredConfig.KEY_IOS_CLIENT_ID to BuildConfig.IOS_CLIENT_ID) }
    single<Settings>(PreferencesSettings) { NSUserDefaultsSettings(NSUserDefaults.standardUserDefaults) }
    single<Settings>(TokenSettings) { KeychainSettings(KEYCHAIN_SERVICE) }
    single<ReminderNotifier> { IosReminderNotifier(get(), get()) }
    single<GoogleAuthenticator> {
        PkceAuthenticator(
            // iOS clients are public clients: PKCE takes the place of a secret.
            oauthClient = OAuthClient(BuildConfig.IOS_CLIENT_ID),
            browser = IosAuthBrowser(BuildConfig.IOS_CLIENT_ID),
            crypto = IosPkceCrypto,
            tokenStore = TokenStore(get(TokenSettings), get()),
            httpClient = get(),
            userInfoApi = get(),
            clock = get(),
            logger = get(),
        )
    }
}
