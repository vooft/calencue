package io.github.vooft.calencue

import androidx.compose.ui.window.ComposeUIViewController
import io.github.vooft.calencue.di.initKoin

/** The entry point that the Swift app calls; named like the view controller it returns. */
@Suppress("FunctionName")
fun MainViewController() = ComposeUIViewController {
    App()
}.also { initKoin() }
