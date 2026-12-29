package io.github.vooft.calencue.di

import io.github.vooft.calencue.config.BuildConfig
import io.github.vooft.calencue.config.RequiredConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.java.Java
import org.koin.core.module.Module
import org.koin.dsl.module

actual val platformModule: Module = module {
    single<HttpClientEngine> { Java.create() }
    single {
        RequiredConfig.of(
            RequiredConfig.KEY_DESKTOP_CLIENT_ID to BuildConfig.DESKTOP_CLIENT_ID,
            RequiredConfig.KEY_DESKTOP_CLIENT_SECRET to BuildConfig.DESKTOP_CLIENT_SECRET,
        )
    }
}
