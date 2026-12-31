package io.github.vooft.calencue.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.vooft.calencue.settings.ThemeMode

/** The scrims that `enableEdgeToEdge` itself puts behind a navigation bar with buttons. */
private val LightScrim = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DarkScrim = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

/** Gives the status and navigation bars icons that can be seen on the app's background. */
@Composable
internal actual fun PlatformThemeEffect(mode: ThemeMode, dark: Boolean) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    LaunchedEffect(activity, dark) {
        if (dark) {
            activity.enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(DarkScrim))
        } else {
            activity.enableEdgeToEdge(SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT), SystemBarStyle.light(LightScrim, DarkScrim))
        }
    }
}
