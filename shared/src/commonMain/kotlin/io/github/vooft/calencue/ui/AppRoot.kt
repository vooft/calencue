package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.vooft.calencue.config.RequiredConfig
import org.koin.compose.koinInject

/** Top-level switch between the not-configured, signed-out and main states. */
@Composable
fun AppRoot() {
    val config = koinInject<RequiredConfig>()
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (!config.isComplete) {
            NotConfiguredScreen(config)
        } else {
            Box(Modifier.fillMaxSize().safeContentPadding(), contentAlignment = Alignment.Center) {
                Text("CalenCue")
            }
        }
    }
}
