package io.github.vooft.calencue.reminders

/** The platform's way of showing a notification at a given time. */
interface ReminderNotifier {
    /** `false` where reminders cannot be delivered at all; the setting is then hidden. */
    val isSupported: Boolean

    /** What the user should know about reminders on this platform, shown under the setting. */
    val limitation: String?

    /** Asks the user for permission to show notifications if that is still needed. `true` if they may be shown. */
    suspend fun requestPermission(): Boolean

    /** Makes [reminders] the complete set of pending notifications; anything scheduled earlier is dropped. */
    suspend fun replaceAll(reminders: List<Reminder>)

    /** Schedules [reminder], a made-up one, next to the real reminders; a later [replaceAll] leaves it alone. */
    suspend fun showTest(reminder: Reminder)

    /** Turns the periodic refresh that runs while the app is not open on or off, where the platform has one. */
    fun setBackgroundRefresh(enabled: Boolean)
}

/** For platforms without reminders. */
object NoReminderNotifier : ReminderNotifier {
    override val isSupported: Boolean = false
    override val limitation: String? = null

    override suspend fun requestPermission(): Boolean = false

    override suspend fun replaceAll(reminders: List<Reminder>) = Unit

    override suspend fun showTest(reminder: Reminder) = Unit

    override fun setBackgroundRefresh(enabled: Boolean) = Unit
}
