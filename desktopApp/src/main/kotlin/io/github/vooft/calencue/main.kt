package io.github.vooft.calencue

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.vooft.calencue.di.initKoin
import java.awt.Dimension
import org.jetbrains.skia.Image

private object Resources

/** The window icon shown by Windows and Linux; macOS takes the icon from the packaged application. */
private fun loadWindowIcon(): Painter? =
    Resources::class.java.getResourceAsStream("/icon.png")?.use { stream ->
        BitmapPainter(Image.makeFromEncoded(stream.readBytes()).toComposeImageBitmap())
    }

fun main() {
    initKoin()
    val windowIcon = loadWindowIcon()
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "CalenCue",
            icon = windowIcon,
            state = rememberWindowState(size = DpSize(1280.dp, 860.dp)),
        ) {
            window.minimumSize = Dimension(360, 480)
            App()
        }
    }
}
