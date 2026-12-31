package io.github.vooft.calencue.google

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.TokenResult
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.coroutines.cancellation.CancellationException

/** Why a Google API call failed. Messages never contain tokens or response bodies. */
sealed class GoogleApiException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The request did not reach Google or no response came back. */
    class Offline(cause: Throwable?) : GoogleApiException("Google could not be reached", cause)

    /** The account's grant is no longer accepted; the user has to sign in again. */
    class Unauthorised : GoogleApiException("The Google account needs to sign in again")

    class Forbidden(val reason: String?) : GoogleApiException("Google denied the request (${reason ?: "forbidden"})")

    class NotFound : GoogleApiException("The requested Google resource does not exist")

    class RateLimited : GoogleApiException("Google is limiting requests; try again shortly")

    class Server(val status: Int) : GoogleApiException("Google reported a server error ($status)")

    class Unexpected(val status: Int, cause: Throwable? = null) : GoogleApiException("Unexpected response from Google ($status)", cause)
}

/** Authenticated access to Google's REST APIs for a given account. */
class GoogleHttp(
    @PublishedApi internal val client: HttpClient,
    private val accounts: AccountManager,
    private val json: Json,
) {
    /**
     * Sends a request with the account's bearer token and returns the successful response.
     * A 401 triggers one retry with a freshly refreshed token; a second 401 flags the account.
     *
     * @throws GoogleApiException for every failure.
     */
    suspend fun request(accountId: String, block: HttpRequestBuilder.() -> Unit): HttpResponse {
        var response = send(accountId, forceRefresh = false, block)
        if (response.status == HttpStatusCode.Unauthorized) {
            response = send(accountId, forceRefresh = true, block)
            if (response.status == HttpStatusCode.Unauthorized) {
                accounts.markNeedsSignIn(accountId)
                throw GoogleApiException.Unauthorised()
            }
        }
        if (!response.status.isSuccess()) throw failure(response)
        return response
    }

    /** [request], decoding the JSON body as [T]. */
    suspend inline fun <reified T> requestJson(accountId: String, noinline block: HttpRequestBuilder.() -> Unit): T {
        val response = request(accountId, block)
        return try {
            response.body<T>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw GoogleApiException.Unexpected(response.status.value, e)
        }
    }

    private suspend fun send(accountId: String, forceRefresh: Boolean, block: HttpRequestBuilder.() -> Unit): HttpResponse {
        val token = token(accountId, forceRefresh)
        return try {
            client.request {
                block()
                bearerAuth(token)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw GoogleApiException.Offline(e)
        }
    }

    private suspend fun token(accountId: String, forceRefresh: Boolean): String =
        when (val result = accounts.tokenFor(accountId, forceRefresh)) {
            is TokenResult.Token -> result.value
            TokenResult.NeedsSignIn -> throw GoogleApiException.Unauthorised()
            is TokenResult.Failed -> throw GoogleApiException.Offline(result.cause)
        }

    private suspend fun failure(response: HttpResponse): GoogleApiException {
        val status = response.status.value
        return when {
            status == NOT_FOUND -> GoogleApiException.NotFound()
            status == TOO_MANY_REQUESTS -> GoogleApiException.RateLimited()
            status == FORBIDDEN -> {
                val reason = errorReason(response)
                if (reason in RATE_LIMIT_REASONS) GoogleApiException.RateLimited() else GoogleApiException.Forbidden(reason)
            }
            status >= FIRST_SERVER_ERROR -> GoogleApiException.Server(status)
            else -> GoogleApiException.Unexpected(status)
        }
    }

    /** The machine-readable reason of a Google error body: `error.errors[0].reason`, else `error.status`. */
    private suspend fun errorReason(response: HttpResponse): String? = try {
        val error = json.decodeFromString<JsonObject>(response.bodyAsText())["error"]?.jsonObject
        error?.get("errors")?.jsonArray?.firstOrNull()?.jsonObject?.get("reason")?.jsonPrimitive?.content
            ?: error?.get("status")?.jsonPrimitive?.content
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        val RATE_LIMIT_REASONS = setOf("rateLimitExceeded", "userRateLimitExceeded", "RESOURCE_EXHAUSTED")
        const val FORBIDDEN = 403
        const val NOT_FOUND = 404
        const val TOO_MANY_REQUESTS = 429
        const val FIRST_SERVER_ERROR = 500
    }
}

/** Percent-encodes [value] for use as one URL path segment; only RFC 3986 unreserved characters are kept. */
fun encodePathSegment(value: String): String = buildString {
    for (byte in value.encodeToByteArray()) {
        val char = (byte.toInt() and BYTE_MASK).toChar()
        if (isUnreserved(char)) {
            append(char)
        } else {
            append('%')
            append((byte.toInt() and BYTE_MASK).toString(HEX_RADIX).uppercase().padStart(2, '0'))
        }
    }
}

private fun isUnreserved(char: Char): Boolean = char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char in "-._~"

private const val BYTE_MASK = 0xFF
private const val HEX_RADIX = 16
