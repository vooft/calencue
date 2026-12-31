package io.github.vooft.calencue.ui.theme

import androidx.compose.runtime.Composable
import io.github.vooft.calencue.settings.ThemeMode

/** Nothing to do: the app fills the page, and the browser's own frame is not the page's to colour. */
@Composable
internal actual fun PlatformThemeEffect(mode: ThemeMode, dark: Boolean) = Unit
