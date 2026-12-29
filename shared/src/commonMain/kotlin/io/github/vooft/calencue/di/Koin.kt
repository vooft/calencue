package io.github.vooft.calencue.di

import io.github.vooft.calencue.util.Logger
import io.github.vooft.calencue.util.PrintLogger
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.mp.KoinPlatform

/** Platform-specific bindings: HTTP engine, settings backends, authenticator. */
expect val platformModule: Module

val commonModule: Module = module {
    single<Logger> { PrintLogger }
}

/** Starts Koin once per process; later calls are ignored. */
fun initKoin() {
    if (KoinPlatform.getKoinOrNull() != null) return
    startKoin {
        modules(commonModule, platformModule)
    }
}
