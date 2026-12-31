package io.github.vooft.calencue.ui.theme

import androidx.compose.runtime.Composable
import io.github.vooft.calencue.settings.ThemeMode

/**
 * Makes what the operating system draws around the app, such as the status bar and the keyboard, match the theme.
 * Left alone it follows the system setting, which differs from the app once [mode] is light or dark.
 *
 * @param dark Whether the app is dark right now.
 */
@Composable
internal expect fun PlatformThemeEffect(mode: ThemeMode, dark: Boolean)
