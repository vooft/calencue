package io.github.vooft.calencue.google

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpMethod
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException

/** JSON configuration shared by API clients and settings. */
val AppJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    isLenient = true
}

private const val TOO_MANY_REQUESTS = 429
private const val REQUEST_TIMEOUT_MS = 30_000L
private const val CONNECT_TIMEOUT_MS = 10_000L
private val SERVER_ERRORS = setOf(500, 502, 503, 504)

/** Methods whose requests can be sent twice without a second effect. */
private val REPEATABLE_METHODS = setOf(HttpMethod.Get, HttpMethod.Put)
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
            requestTimeoutMillis = REQUEST_TIMEOUT_MS
            connectTimeoutMillis = CONNECT_TIMEOUT_MS
        }
        install(HttpRequestRetry) {
            maxRetries = MAX_RETRIES
            // A 429 means the request was rejected, so any request is retried. A server error can arrive after
            // Google has applied the request; repeating a POST then could, for example, create a second notes file.
            retryIf { request, response ->
                val status = response.status.value
                status == TOO_MANY_REQUESTS || (status in SERVER_ERRORS && request.method in REPEATABLE_METHODS)
            }
            // Only requests that are safe to repeat are retried after a transport failure.
            retryOnExceptionIf { request, cause -> request.method == HttpMethod.Get && cause !is CancellationException }
            if (retryBaseDelayMs <= 0) {
                delayMillis { 0 }
            } else {
                exponentialDelay(baseDelayMs = retryBaseDelayMs, maxDelayMs = 8_000, randomizationMs = retryBaseDelayMs)
            }
        }
    }
