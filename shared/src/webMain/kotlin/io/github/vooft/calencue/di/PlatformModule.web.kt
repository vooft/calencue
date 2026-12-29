package io.github.vooft.calencue.di

import io.github.vooft.calencue.config.BuildConfig
import io.github.vooft.calencue.config.RequiredConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.js.Js
import org.koin.core.module.Module
import org.koin.dsl.module

actual val platformModule: Module = module {
    single<HttpClientEngine> { Js.create() }
    single { RequiredConfig.of(RequiredConfig.KEY_WEB_CLIENT_ID to BuildConfig.WEB_CLIENT_ID) }
}
