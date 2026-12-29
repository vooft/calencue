package io.github.vooft.calencue.di

import io.github.vooft.calencue.config.RequiredConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import org.koin.core.module.Module
import org.koin.dsl.module

actual val platformModule: Module = module {
    single<HttpClientEngine> { OkHttp.create() }
    // Android is identified by package name and signing certificate; no client id is needed in code.
    single { RequiredConfig(emptyList()) }
}
