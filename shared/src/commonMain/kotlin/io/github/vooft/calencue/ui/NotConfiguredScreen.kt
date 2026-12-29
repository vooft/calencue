package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.vooft.calencue.config.RequiredConfig

/** Shown when the build has no Google OAuth client configured for this platform. */
@Composable
fun NotConfiguredScreen(config: RequiredConfig) {
    Column(
        modifier = Modifier.fillMaxSize().safeContentPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("CalenCue is not configured", style = MaterialTheme.typography.headlineSmall)
        Text(
            "This build has no Google OAuth client for this platform. " +
                "Add the following keys to local.properties and rebuild:",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.widthIn(max = 480.dp),
        )
        config.missingKeys.forEach { key ->
            Text(key, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        }
        Text(
            "See docs/implementation-plan.md for the Google Cloud setup.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
