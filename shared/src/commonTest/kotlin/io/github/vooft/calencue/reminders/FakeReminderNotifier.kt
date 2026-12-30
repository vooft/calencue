package io.github.vooft.calencue.reminders

/** Remembers what was scheduled instead of showing anything. */
class FakeReminderNotifier(
    override val isSupported: Boolean = true,
    override val limitation: String? = null,
) : ReminderNotifier {
    var permissionGranted = true
    var permissionRequests = 0
    var reminders: List<Reminder> = emptyList()
    var replaceCalls = 0
    var backgroundRefreshOn = false

    override suspend fun requestPermission(): Boolean {
        permissionRequests++
        return permissionGranted
    }

    override suspend fun replaceAll(reminders: List<Reminder>) {
        replaceCalls++
        this.reminders = reminders
    }

    val tests = mutableListOf<Reminder>()

    override suspend fun showTest(reminder: Reminder) {
        tests += reminder
    }

    override fun setBackgroundRefresh(enabled: Boolean) {
        backgroundRefreshOn = enabled
    }
}
