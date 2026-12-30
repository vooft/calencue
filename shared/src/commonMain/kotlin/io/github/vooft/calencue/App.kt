package io.github.vooft.calencue

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.settings.ThemeMode
import io.github.vooft.calencue.ui.AppRoot
import io.github.vooft.calencue.ui.theme.CalenCueTheme
import org.koin.compose.koinInject

/**
 * Root composable for CalenCue. Koin must be started with `initKoin()` before the first composition.
 */
@Composable
fun App() {
    val settings = koinInject<AppSettings>()
    val theme by settings.theme.collectAsState()
    val dark = when (theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CalenCueTheme(darkTheme = dark) {
        AppRoot()
    }
}
