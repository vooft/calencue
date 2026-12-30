package io.github.vooft.calencue.auth

import com.russhwolf.settings.ExperimentalSettingsApi
import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import com.russhwolf.settings.Settings
import io.github.vooft.calencue.util.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.CFBridgingRetain
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrService

/** Where tokens were kept at first: readable only while the device is unlocked, the Keychain's default. */
private const val UNLOCKED_ONLY_SERVICE = "io.github.vooft.calencue.tokens"
private const val SERVICE = "io.github.vooft.calencue.tokens.background"

/**
 * The Keychain items that hold the sign-in tokens.
 *
 * They can be read while the device is locked, once it has been unlocked after a restart: the background refresh
 * of the reminders runs with the screen locked and needs them. They stay on this device and are left out of
 * backups that move to another one.
 */
@OptIn(ExperimentalSettingsImplementation::class, ExperimentalSettingsApi::class, ExperimentalForeignApi::class)
fun iosTokenSettings(logger: Logger): Settings {
    // The retained service name lives as long as the process, like the settings object that uses it.
    val settings = KeychainSettings(
        kSecAttrService to CFBridgingRetain(SERVICE),
        kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
    )
    try {
        val old = KeychainSettings(UNLOCKED_ONLY_SERVICE)
        for (key in old.keys) {
            val value = old.getStringOrNull(key)
            if (value != null && settings.getStringOrNull(key) == null) settings.putString(key, value)
            old.remove(key)
        }
    } catch (e: IllegalStateException) {
        // The device is locked and the old items cannot be read; the next start in the foreground moves them.
        logger.warn("Could not move the sign-in tokens to where they can be read in the background", e)
    }
    return settings
}
