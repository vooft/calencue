package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.util.Logger
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shows reminders from a timer inside the app, so they appear only while the app is running.
 *
 * A reminder goes to [DesktopNotifications.presenter] when the app has set one, and otherwise to `osascript` on
 * macOS, `notify-send` on Linux and a short-lived notification-area icon on Windows.
 *
 * @param show Puts a notification on screen; replaced in tests.
 */
class DesktopReminderNotifier(
    private val clock: Clock,
    private val logger: Logger,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val show: (title: String, text: String) -> Unit = { title, text -> showInBackground(title, text, logger) },
) : ReminderNotifier {
    private val lock = Any()
    private var pending: List<Reminder> = emptyList()
    private var timer: Job? = null

    override val isSupported: Boolean = true
    override val limitation: String = "On a computer, reminders appear only while CalenCue is running."

    /** The operating system decides whether notifications are shown; there is nothing to ask for from here. */
    override suspend fun requestPermission(): Boolean = true

    override suspend fun replaceAll(reminders: List<Reminder>) {
        synchronized(lock) {
            // A reminder that has just come due is no longer part of the new plan and must not be lost with the old one.
            fireDue()
            pending = reminders.sortedBy { it.fireAt }
            timer?.cancel()
            timer = if (pending.isEmpty()) null else scope.launch { run() }
        }
    }

    /** On a timer of its own, so that replacing the real reminders cannot drop it. */
    override suspend fun showTest(reminder: Reminder) {
        DesktopReminderNotifier(clock, logger, scope, show).replaceAll(listOf(reminder))
    }

    override fun setBackgroundRefresh(enabled: Boolean) = Unit

    private suspend fun run() {
        while (true) {
            val wait = synchronized(lock) {
                fireDue()
                pending.firstOrNull()?.let { it.fireAt - clock.now() }
            } ?: return
            // Short steps against the wall clock: a long delay does not advance while the computer sleeps.
            delay(wait.coerceIn(Duration.ZERO, POLL))
        }
    }

    /** Shows and removes every pending reminder whose time has come. One whose event has started is dropped unseen. */
    private fun fireDue() {
        val now = clock.now()
        val (due, later) = pending.partition { it.fireAt <= now }
        pending = later
        due.forEach { reminder ->
            if (now >= reminder.eventStart) {
                logger.info("Reminder for event ${eventTag(reminder.eventId)} came due after the event had started; not shown")
                return@forEach
            }
            logger.info("Reminder for event ${eventTag(reminder.eventId)} is due")
            try {
                show(reminder.title, reminder.text)
            } catch (e: Exception) {
                logger.warn("Could not show a reminder", e)
            }
        }
    }

    private companion object {
        val POLL = 20.seconds
    }
}

/**
 * Where the desktop app plugs in its own way of showing a notification: the Compose tray, which makes the
 * operating system present it under the app's name and icon.
 */
object DesktopNotifications {
    /** `null` while the app has no tray icon; reminders then go through the operating system's helper programs. */
    @Volatile
    var presenter: ((title: String, text: String) -> Unit)? = null

    /**
     * Whether a tray icon gives better notifications than the helper programs here. On macOS that needs the
     * packaged app: started any other way, the system shows nothing for it. Windows has no helper program at all.
     */
    val prefersTray: Boolean
        get() {
            val os = System.getProperty("os.name").orEmpty().lowercase()
            return when {
                "mac" in os -> System.getProperty("jpackage.app-path") != null
                else -> "win" in os
            }
        }
}

/**
 * Sends one made-up reminder through the real desktop path a few seconds from now, to check that the operating
 * system shows it, without any event. The same as the "Send a test reminder" button in the settings.
 */
suspend fun sendTestReminder(clock: Clock, logger: Logger) {
    logger.info("Test reminder: due in ${Reminder.TEST_DELAY.inWholeSeconds} s")
    DesktopReminderNotifier(clock, logger).showTest(Reminder.test(clock.now()))
}

private const val APP_NAME = "CalenCue"
private const val COMMAND_TIMEOUT_SECONDS = 10L
private const val TRAY_ICON_LIFETIME_MS = 15_000L

/** The helper programs can take a moment; the timer and the state layer must not wait for them. */
private fun showInBackground(title: String, text: String, logger: Logger) {
    thread(isDaemon = true, name = "calencue-reminder") {
        try {
            showSystemNotification(title, text, logger)
        } catch (e: Exception) {
            logger.warn("Could not show a reminder", e)
        }
    }
}

/** Hands the notification to the operating system. Titles are passed as arguments, never as part of a script. */
private fun showSystemNotification(title: String, text: String, logger: Logger) {
    DesktopNotifications.presenter?.let { present ->
        logger.info("Showing a reminder through the tray icon")
        present(title, text)
        return
    }
    val os = System.getProperty("os.name").orEmpty().lowercase()
    logger.info("Showing a reminder through the system's helper program")
    when {
        "mac" in os -> runCommand(
            logger,
            "osascript",
            "-e", "on run argv",
            "-e", "display notification (item 2 of argv) with title (item 1 of argv)",
            "-e", "end run",
            "--", title, text,
        )
        "win" in os -> showTrayMessage(title, text, logger)
        else -> runCommand(logger, "notify-send", "--app-name=$APP_NAME", "--", title, text)
    }
}

private fun runCommand(logger: Logger, vararg command: String) {
    val process = ProcessBuilder(*command)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    process.outputStream.close()
    if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        logger.warn("The notification helper did not finish in time")
    } else if (process.exitValue() != 0) {
        logger.warn("The notification helper failed with exit code ${process.exitValue()}")
    }
}

/** Windows shows a balloon only for an icon in the notification area, so one is added for the length of the message. */
private fun showTrayMessage(title: String, text: String, logger: Logger) {
    if (!SystemTray.isSupported()) {
        logger.warn("Reminders need the notification area, which is not available")
        return
    }
    val image = DesktopReminderNotifier::class.java.getResourceAsStream("/icon.png")?.use(ImageIO::read)
        ?: BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
    val icon = TrayIcon(image, APP_NAME).apply { isImageAutoSize = true }
    val tray = SystemTray.getSystemTray()
    tray.add(icon)
    icon.displayMessage(title, text, TrayIcon.MessageType.NONE)
    Thread {
        Thread.sleep(TRAY_ICON_LIFETIME_MS)
        tray.remove(icon)
    }.apply { isDaemon = true }.start()
}
