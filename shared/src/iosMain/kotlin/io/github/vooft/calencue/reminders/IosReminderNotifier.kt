package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.util.Logger
import kotlin.coroutines.resume
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.TimeZoneContext
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.timeIntervalSince1970
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusDenied
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter

/**
 * Hands reminders to iOS as local notifications, which it delivers whether or not the app is running.
 *
 * iOS keeps the pending notifications, with the event titles, in its own storage until they are delivered or removed.
 */
class IosReminderNotifier(private val clock: Clock, private val logger: Logger) : ReminderNotifier {
    private val center: UNUserNotificationCenter get() = UNUserNotificationCenter.currentNotificationCenter()

    /** Deliveries already mentioned in the log, as identifier and time. */
    private val reportedDeliveries = mutableSetOf<Pair<String, Long>>()

    override val isSupported: Boolean = true
    override val limitation: String =
        "iOS decides how often CalenCue may check for changes in the background, and stops it when you swipe the app away in the " +
            "app switcher. Open the app now and then to keep reminders up to date."

    override suspend fun requestPermission(): Boolean = suspendCancellableCoroutine { continuation ->
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { granted, _ ->
            if (continuation.isActive) continuation.resume(granted)
        }
    }

    override suspend fun replaceAll(reminders: List<Reminder>) {
        logDeliveries()
        // Only what is no longer wanted is removed; a request with a known identifier replaces the pending one.
        val wanted = reminders.map { it.eventId }.toSet()
        val pending = pendingIdentifiers()
        val obsolete = pending.filterNot { it in wanted || it == Reminder.TEST_ID }
        if (obsolete.isNotEmpty()) center.removePendingNotificationRequestsWithIdentifiers(obsolete)
        reminders.forEach { add(it) }
        logger.info(
            "iOS: ${pending.size} notifications were pending, ${obsolete.size} removed, ${reminders.size} handed over; " +
                "the system now holds ${pendingIdentifiers().size}",
        )
        if (reminders.isNotEmpty() && !notificationsAllowed()) logger.warn("iOS: notifications are not allowed for the app; reminders will not appear")
    }

    override suspend fun showTest(reminder: Reminder) = add(reminder)

    /** Returns when iOS has taken the request or refused it. */
    private suspend fun add(reminder: Reminder) {
        val content = UNMutableNotificationContent().apply {
            setTitle(reminder.title)
            setBody(reminder.text)
            setSound(UNNotificationSound.defaultSound)
        }
        val seconds = ((reminder.fireAt - clock.now()).inWholeMilliseconds / MILLIS_PER_SECOND).coerceAtLeast(MIN_INTERVAL_SECONDS)
        val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(seconds, repeats = false)
        val request = UNNotificationRequest.requestWithIdentifier(reminder.eventId, content, trigger)
        val tag = eventTag(reminder.eventId)
        val errorCode = suspendCancellableCoroutine { continuation ->
            center.addNotificationRequest(request) { error ->
                if (continuation.isActive) continuation.resume(error?.code)
            }
        }
        if (errorCode != null) logger.warn("iOS did not accept the reminder for event $tag (code $errorCode)")
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    override fun setBackgroundRefresh(enabled: Boolean) {
        // Submitting for an identifier without a launch handler is a programming error that iOS answers with a crash.
        if (!backgroundRefreshRegistered) {
            if (enabled) logger.warn("iOS: no background refresh, the task handler is not registered")
            return
        }
        val scheduler = BGTaskScheduler.sharedScheduler
        if (!enabled) {
            scheduler.cancelTaskRequestWithIdentifier(REFRESH_TASK_ID)
            return
        }
        val request = BGAppRefreshTaskRequest(REFRESH_TASK_ID).apply {
            earliestBeginDate = NSDate.dateWithTimeIntervalSinceNow(REFRESH_INTERVAL_SECONDS)
        }
        // Fails on the simulator and when background refresh is switched off for the app; nothing can be done then.
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            if (!scheduler.submitTaskRequest(request, error.ptr)) {
                logger.warn("iOS did not accept the request for a background refresh (code ${error.value?.code})")
            }
        }
    }

    private suspend fun notificationsAllowed(): Boolean = suspendCancellableCoroutine { continuation ->
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            if (continuation.isActive) continuation.resume(status != UNAuthorizationStatusDenied && status != UNAuthorizationStatusNotDetermined)
        }
    }

    /**
     * Says which reminders iOS has shown and still lists in Notification Centre. The app does not run when a
     * reminder comes due in the background, so this is the only trace of a delivery; one that the user has opened
     * or cleared is gone from the list.
     */
    private suspend fun logDeliveries() {
        val delivered = suspendCancellableCoroutine { continuation ->
            center.getDeliveredNotificationsWithCompletionHandler { notifications ->
                val seen = notifications.orEmpty().mapNotNull { it as? UNNotification }
                    .map { it.request.identifier to (it.date.timeIntervalSince1970 * MILLIS_PER_SECOND).toLong() }
                if (continuation.isActive) continuation.resume(seen)
            }
        }
        val now = clock.now()
        for (delivery in delivered) {
            if (!reportedDeliveries.add(delivery)) continue
            val at = logTime(Instant.fromEpochMilliseconds(delivery.second), now, TimeZoneContext.System.currentTimeZone())
            logger.info("iOS: the reminder for event ${eventTag(delivery.first)} was delivered at $at and is in Notification Centre")
        }
    }

    private suspend fun pendingIdentifiers(): List<String> = suspendCancellableCoroutine { continuation ->
        center.getPendingNotificationRequestsWithCompletionHandler { requests ->
            val identifiers = requests.orEmpty().mapNotNull { (it as? UNNotificationRequest)?.identifier }
            if (continuation.isActive) continuation.resume(identifiers)
        }
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1000.0
        const val MIN_INTERVAL_SECONDS = 1.0
        const val REFRESH_INTERVAL_SECONDS = 15 * 60.0
    }
}
