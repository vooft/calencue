package io.github.vooft.calencue.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1A73E8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD2E3FC),
    onPrimaryContainer = Color(0xFF174EA6),
    secondary = Color(0xFF5F6368),
    onSecondary = Color.White,
    background = Color.White,
    onBackground = Color(0xFF202124),
    surface = Color.White,
    onSurface = Color(0xFF202124),
    surfaceVariant = Color(0xFFF1F3F4),
    onSurfaceVariant = Color(0xFF5F6368),
    outline = Color(0xFFDADCE0),
    outlineVariant = Color(0xFFE8EAED),
    error = Color(0xFFD93025),
    onError = Color.White,
)

/**
 * Every role is set. One that is left out falls back to Material's own purple-tinted dark colours, which showed
 * in the drawer, the notices, the dialogs and the selected rows.
 */
private val DarkColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF202124),
    primaryContainer = Color(0xFF174EA6),
    onPrimaryContainer = Color(0xFFD2E3FC),
    inversePrimary = Color(0xFF1A73E8),
    secondary = Color(0xFF9AA0A6),
    onSecondary = Color(0xFF202124),
    secondaryContainer = Color(0xFF2A3B57),
    onSecondaryContainer = Color(0xFFD2E3FC),
    tertiary = Color(0xFF8AB4F8),
    onTertiary = Color(0xFF202124),
    tertiaryContainer = Color(0xFF174EA6),
    onTertiaryContainer = Color(0xFFD2E3FC),
    background = Color(0xFF202124),
    onBackground = Color(0xFFE8EAED),
    surface = Color(0xFF202124),
    onSurface = Color(0xFFE8EAED),
    surfaceVariant = Color(0xFF303134),
    onSurfaceVariant = Color(0xFF9AA0A6),
    surfaceTint = Color(0xFF9AA0A6),
    inverseSurface = Color(0xFFE8EAED),
    inverseOnSurface = Color(0xFF303134),
    outline = Color(0xFF5F6368),
    outlineVariant = Color(0xFF3C4043),
    error = Color(0xFFF28B82),
    onError = Color(0xFF202124),
    errorContainer = Color(0xFF5C1F1B),
    onErrorContainer = Color(0xFFFAD2CF),
    surfaceBright = Color(0xFF3C4043),
    surfaceDim = Color(0xFF202124),
    surfaceContainerLowest = Color(0xFF17181B),
    surfaceContainerLow = Color(0xFF25262A),
    surfaceContainer = Color(0xFF292A2D),
    surfaceContainerHigh = Color(0xFF303134),
    surfaceContainerHighest = Color(0xFF3C4043),
)

/** Colour of the current-time line and of today's marker accents. */
val NowIndicatorColor = Color(0xFFEA4335)

@Composable
fun CalenCueTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
