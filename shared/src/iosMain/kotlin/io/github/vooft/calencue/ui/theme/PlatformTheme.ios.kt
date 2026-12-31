package io.github.vooft.calencue.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.uikit.LocalUIViewController
import io.github.vooft.calencue.settings.ThemeMode
import platform.UIKit.UIApplication
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIWindow

/**
 * Sets the appearance of the app's windows, which decides the colour of the status bar and of the keyboard. With
 * [ThemeMode.SYSTEM] nothing is overridden, so the windows follow the system again.
 */
@Composable
internal actual fun PlatformThemeEffect(mode: ThemeMode, dark: Boolean) {
    val controller = LocalUIViewController.current
    LaunchedEffect(controller, mode) {
        val style = when (mode) {
            ThemeMode.SYSTEM -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
            ThemeMode.LIGHT -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
            ThemeMode.DARK -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
        }
        val windows = UIApplication.sharedApplication.windows.filterIsInstance<UIWindow>() + listOfNotNull(controller.view.window)
        windows.forEach { it.overrideUserInterfaceStyle = style }
    }
}
