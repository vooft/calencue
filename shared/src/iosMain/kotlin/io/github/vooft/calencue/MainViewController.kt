package io.github.vooft.calencue

import androidx.compose.ui.window.ComposeUIViewController
import io.github.vooft.calencue.di.initKoin

fun MainViewController() = ComposeUIViewController {
    App()
}.also { initKoin() }
