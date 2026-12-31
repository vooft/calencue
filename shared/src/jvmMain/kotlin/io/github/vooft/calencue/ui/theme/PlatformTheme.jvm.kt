package io.github.vooft.calencue.ui.theme

import androidx.compose.runtime.Composable
import io.github.vooft.calencue.settings.ThemeMode

/**
 * Nothing to do: Java gives no way to set the appearance of one window. On macOS the title bar follows the system
 * setting (see the `apple.awt.application.appearance` option in the desktop build), also when the app is set to
 * light or dark.
 */
@Composable
internal actual fun PlatformThemeEffect(mode: ThemeMode, dark: Boolean) = Unit
