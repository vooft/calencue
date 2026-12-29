package io.github.vooft.calencue

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview

/**
 * Root composable for CalenCue.
 *
 * This is a placeholder shell. The real navigation host (sign-in -> calendar ->
 * event detail -> note editor -> conflict -> settings) is built in Phase 7,
 * hosting the custom calendar component from Phase 6.
 */
@Composable
@Preview
fun App() {
    MaterialTheme {
        Column(
            modifier = Modifier
                .safeContentPadding()
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("CalenCue — ${getPlatform().name}")
        }
    }
}
