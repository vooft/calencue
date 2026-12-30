package io.github.vooft.calencue.testing

import io.github.vooft.calencue.auth.PkceCrypto
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.google.createHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.github.vooft.calencue.util.Logger
import kotlin.time.Clock
import kotlin.time.Instant

class MutableClock(var instant: Instant = Instant.parse("2026-12-29T10:00:00Z")) : Clock {
    override fun now(): Instant = instant
}

/** Keeps what was logged, warnings with a "WARN " prefix. */
class RecordingLogger : Logger {
    val messages = mutableListOf<String>()

    override fun info(message: String) {
        messages += message
    }

    override fun warn(message: String, cause: Throwable?) {
        messages += "WARN $message"
    }
}

/** Deterministic stand-in for platform crypto: counting bytes and an identity "hash". */
object FakeCrypto : PkceCrypto {
    override fun randomBytes(count: Int): ByteArray = ByteArray(count) { (it + count).toByte() }

    override fun sha256(input: ByteArray): ByteArray = input.reversedArray()
}

fun MockRequestHandleScope.respondJson(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

/** A real client over a mock engine, with retries that do not wait. */
fun mockClient(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): HttpClient =
    createHttpClient(MockEngine { request -> handler(request) }, AppJson, retryBaseDelayMs = 0)

/** The request body as text, for form and JSON bodies. */
fun HttpRequestData.bodyText(): String = when (val content = body) {
    is TextContent -> content.text
    is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
    else -> ""
}

/** Decoded `application/x-www-form-urlencoded` body. */
fun HttpRequestData.formFields(): Map<String, String> =
    io.github.vooft.calencue.auth.PkceAuthenticator.parseQuery("?" + bodyText())
