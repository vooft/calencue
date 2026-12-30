package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.di.initKoin
import io.github.vooft.calencue.util.PrintLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform
import platform.BackgroundTasks.BGTask
import platform.BackgroundTasks.BGTaskScheduler
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue

/** Listed under `BGTaskSchedulerPermittedIdentifiers` in the app's `Info.plist`. */
internal const val REFRESH_TASK_ID = "io.github.vooft.calencue.reminder-refresh"

/** Whether iOS accepted the launch handler; without it no refresh may be requested. */
internal var backgroundRefreshRegistered: Boolean = false
    private set

/** Without a delegate iOS stays silent about a notification that comes due while the app is on screen. */
private class ForegroundPresenter : NSObject(), UNUserNotificationCenterDelegateProtocol {
    override fun userNotificationCenter(
        center: UNUserNotificationCenter,
        willPresentNotification: UNNotification,
        withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
    ) {
        PrintLogger.info("iOS: a reminder came due while the app is open; showing it as a banner")
        withCompletionHandler(
            UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or UNNotificationPresentationOptionSound,
        )
    }
}

/** The notification centre does not keep its delegate alive. */
private val foregroundPresenter = ForegroundPresenter()
private val backgroundScope = MainScope()

/**
 * Sets up what reminders need from the app's launch. Call it from the Swift `App` initialiser: iOS only accepts
 * background task handlers until the app has finished launching.
 */
fun registerReminderBackground() {
    UNUserNotificationCenter.currentNotificationCenter().delegate = foregroundPresenter
    // On the main queue, where the user interface starts Koin as well.
    backgroundRefreshRegistered = BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(
        identifier = REFRESH_TASK_ID,
        usingQueue = dispatch_get_main_queue(),
    ) { task -> if (task != null) runBackgroundRefresh(task) }
    if (!backgroundRefreshRegistered) PrintLogger.warn("iOS did not accept the handler for background refreshes")
}

private fun runBackgroundRefresh(task: BGTask) {
    PrintLogger.info("iOS: woken up for a background refresh")
    initKoin()
    val scheduler = KoinPlatform.getKoin().get<ReminderScheduler>()
    val job = backgroundScope.launch {
        try {
            // Ends by asking iOS for the next wake-up, if reminders are still on.
            scheduler.refreshNow()
            PrintLogger.info("iOS: the background refresh is done")
            task.setTaskCompletedWithSuccess(true)
        } catch (e: CancellationException) {
            PrintLogger.warn("iOS: the background refresh ran out of time")
            task.setTaskCompletedWithSuccess(false)
            throw e
        } catch (e: Exception) {
            PrintLogger.warn("iOS: the background refresh failed", e)
            task.setTaskCompletedWithSuccess(false)
        }
    }
    task.expirationHandler = { job.cancel() }
}
