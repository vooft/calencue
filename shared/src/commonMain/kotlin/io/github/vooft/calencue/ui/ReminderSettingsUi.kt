package io.github.vooft.calencue.ui

/**
 * The reminder part of the settings.
 *
 * @property permissionDenied The user asked for reminders but the system does not allow notifications.
 * @property limitation What to know about reminders on this platform.
 */
data class ReminderSettingsUi(
    val enabled: Boolean,
    val leadMinutes: Int,
    val permissionDenied: Boolean = false,
    val limitation: String? = null,
)
