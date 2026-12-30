package io.github.vooft.calencue.reminders

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.vooft.calencue.shared.R
import io.github.vooft.calencue.util.PrintLogger

/** Shows the notification of a reminder when its alarm goes off. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SHOW) return
        val eventId = intent.getStringExtra(EXTRA_EVENT_ID) ?: return
        val title = intent.getStringExtra(EXTRA_TITLE) ?: return
        val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        // The device was off or asleep for too long: a reminder after the start is of no use.
        val eventStart = intent.getLongExtra(EXTRA_EVENT_START, Long.MAX_VALUE)
        val tag = eventTag(eventId)
        if (System.currentTimeMillis() >= eventStart) {
            PrintLogger.info("Android: the alarm for event $tag went off after the event had started; nothing shown")
            return
        }

        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) {
            PrintLogger.warn("Android: the alarm for event $tag went off, but notifications are not allowed for the app")
            return
        }
        AndroidReminderNotifier.ensureChannel(context)

        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(context, AndroidReminderNotifier.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setWhen(eventStart)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            manager.notify(eventId.hashCode(), notification)
            PrintLogger.info("Android: the alarm for event $tag went off; reminder shown")
        } catch (e: SecurityException) {
            // The permission was withdrawn after the check above.
            PrintLogger.warn("Android: could not show the reminder for event $tag", e)
        }
    }

    companion object {
        const val ACTION_SHOW = "io.github.vooft.calencue.reminders.SHOW"
        const val EXTRA_EVENT_ID = "eventId"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        const val EXTRA_EVENT_START = "eventStart"
    }
}
