package io.github.vooft.calencue

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import io.github.vooft.calencue.di.initKoin
import io.github.vooft.calencue.reminders.DesktopNotifications
import io.github.vooft.calencue.reminders.sendTestReminder
import io.github.vooft.calencue.util.PrintLogger
import org.jetbrains.skia.Image
import java.awt.Dimension
import kotlin.time.Clock

private object Resources

/** The window icon shown by Windows and Linux; macOS takes the icon from the packaged application. */
private fun loadWindowIcon(): Painter? =
    Resources::class.java.getResourceAsStream("/icon.png")?.use { stream ->
        BitmapPainter(Image.makeFromEncoded(stream.readBytes()).toComposeImageBitmap())
    }

/**
 * An icon in the menu bar or notification area. It exists so that reminders are shown by the operating system
 * under the app's own name and icon; a notification can only be sent through a tray icon.
 */
@Composable
private fun ApplicationScope.ReminderTray(icon: Painter, onQuit: () -> Unit) {
    val trayState = rememberTrayState()
    DisposableEffect(trayState) {
        DesktopNotifications.presenter = { title, text -> trayState.sendNotification(Notification(title, text)) }
        onDispose { DesktopNotifications.presenter = null }
    }
    Tray(icon = icon, state = trayState, tooltip = "CalenCue", menu = { Item("Quit CalenCue", onClick = onQuit) })
}

/** Start the app with this argument to get one made-up reminder a few seconds later, without any calendar event. */
private const val TEST_REMINDER_ARGUMENT = "--test-reminder"

fun main(args: Array<String>) {
    initKoin()
    val windowIcon = loadWindowIcon()
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "CalenCue",
            icon = windowIcon,
            state = rememberWindowState(size = DpSize(1280.dp, 860.dp)),
        ) {
            window.minimumSize = Dimension(MIN_WINDOW_WIDTH, MIN_WINDOW_HEIGHT)
            App()
        }
        if (windowIcon != null && isTraySupported && DesktopNotifications.prefersTray) ReminderTray(windowIcon, onQuit = ::exitApplication)
        if (TEST_REMINDER_ARGUMENT in args) LaunchedEffect(Unit) { sendTestReminder(Clock.System, PrintLogger) }
    }
}

private const val MIN_WINDOW_WIDTH = 360
private const val MIN_WINDOW_HEIGHT = 480
