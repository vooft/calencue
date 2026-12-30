package io.github.vooft.calencue.google

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpMethod
import io.ktor.serialization.kotlinx.json.json
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json

/** JSON configuration shared by API clients and settings. */
val AppJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    isLenient = true
}

private val RETRIED_STATUSES = setOf(429, 500, 502, 503, 504)
private const val MAX_RETRIES = 3

/**
 * The single HTTP client used for all Google calls.
 *
 * @param retryBaseDelayMs First retry delay; tests pass 0 to avoid waiting.
 */
fun createHttpClient(engine: HttpClientEngine, json: Json = AppJson, retryBaseDelayMs: Long = 500): HttpClient =
    HttpClient(engine) {
        expectSuccess = false
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 10_000
        }
        install(HttpRequestRetry) {
            maxRetries = MAX_RETRIES
            retryIf { _, response -> response.status.value in RETRIED_STATUSES }
            // Only requests that are safe to repeat are retried after a transport failure.
            retryOnExceptionIf { request, cause -> request.method == HttpMethod.Get && cause !is CancellationException }
            if (retryBaseDelayMs <= 0) {
                delayMillis { 0 }
            } else {
                exponentialDelay(baseDelayMs = retryBaseDelayMs, maxDelayMs = 8_000, randomizationMs = retryBaseDelayMs)
            }
        }
    }
