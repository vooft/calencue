package io.github.vooft.calencue.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * Schedules one alarm per reminder; [ReminderReceiver] turns each alarm into a notification.
 *
 * Alarms live in a fixed set of numbered slots, so that all of them can be replaced or cancelled without
 * remembering on disk what was scheduled. They do not survive a restart of the device; the periodic
 * [ReminderRefreshWorker] does, and schedules them again.
 */
class AndroidReminderNotifier(
    context: Context,
    private val permissionLauncher: NotificationPermissionLauncher,
    private val clock: Clock,
) : ReminderNotifier {
    private val context = context.applicationContext
    private val alarms: AlarmManager = this.context.getSystemService(AlarmManager::class.java)

    /** What this process has put into each slot. Empty after a process restart, when every slot is rewritten. */
    private val slots = arrayOfNulls<Reminder>(ReminderScheduler.MAX_REMINDERS)

    override val isSupported: Boolean = true
    override val limitation: String? = null

    override suspend fun requestPermission(): Boolean {
        val needsPrompt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPrompt && !permissionLauncher.request()) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    override suspend fun replaceAll(reminders: List<Reminder>) {
        ensureChannel(context)
        val now = clock.now()
        // An alarm that is going off at this moment is not part of the new plan any more; its slot is left alone.
        val free = slots.indices.filterNot { slot -> slots[slot]?.let { it.fireAt <= now && now - it.fireAt < FIRING_GRACE } == true }
        free.forEachIndexed { index, slot ->
            val reminder = reminders.getOrNull(index)
            if (reminder == null) cancel(slot) else schedule(slot, reminder)
            slots[slot] = reminder
        }
    }

    override suspend fun showTest(reminder: Reminder) {
        ensureChannel(context)
        schedule(TEST_SLOT, reminder)
    }

    override fun setBackgroundRefresh(enabled: Boolean) {
        val workManager = WorkManager.getInstance(context)
        if (!enabled) {
            workManager.cancelUniqueWork(REFRESH_WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<ReminderRefreshWorker>(REFRESH_MINUTES, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniquePeriodicWork(REFRESH_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private fun schedule(slot: Int, reminder: Reminder) {
        val intent = alarmIntent()
            .putExtra(ReminderReceiver.EXTRA_EVENT_ID, reminder.eventId)
            .putExtra(ReminderReceiver.EXTRA_TITLE, reminder.title)
            .putExtra(ReminderReceiver.EXTRA_TEXT, reminder.text)
            .putExtra(ReminderReceiver.EXTRA_EVENT_START, reminder.eventStart.toEpochMilliseconds())
        val pending = PendingIntent.getBroadcast(context, slot, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val at = reminder.fireAt.toEpochMilliseconds()
        val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
        try {
            if (exactAllowed) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            }
        } catch (_: SecurityException) {
            // The exact-alarm permission was taken away between the check and the call.
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    private fun cancel(slot: Int) {
        val pending = PendingIntent.getBroadcast(context, slot, alarmIntent(), PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) ?: return
        alarms.cancel(pending)
        pending.cancel()
    }

    /** Extras are not part of a pending intent's identity: the slot number alone tells two alarms apart. */
    private fun alarmIntent(): Intent = Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_SHOW)

    companion object {
        const val CHANNEL_ID = "event-reminders"
        private const val CHANNEL_NAME = "Event reminders"
        private const val REFRESH_WORK = "reminder-refresh"

        /** The shortest interval WorkManager allows. */
        private const val REFRESH_MINUTES = 15L
        private val FIRING_GRACE = 1.minutes

        /** The slot after the last one used for real reminders. */
        private const val TEST_SLOT = ReminderScheduler.MAX_REMINDERS

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Shown before an event that you wrote a note for"
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
