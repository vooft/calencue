package io.github.vooft.calencue

import androidx.compose.runtime.Composable
import io.github.vooft.calencue.ui.AppRoot
import io.github.vooft.calencue.ui.theme.CalenCueTheme

/**
 * Root composable for CalenCue. Koin must be started with `initKoin()` before the first composition.
 */
@Composable
fun App() {
    CalenCueTheme {
        AppRoot()
    }
}
