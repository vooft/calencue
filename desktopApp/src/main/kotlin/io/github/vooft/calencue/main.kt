package io.github.vooft.calencue

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "calencue",
    ) {
        App()
    }
}