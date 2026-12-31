package io.github.vooft.calencue.google

import io.github.vooft.calencue.auth.AccountStatus
import io.github.vooft.calencue.auth.FakeAuthenticator
import io.github.vooft.calencue.auth.TokenResult
import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.testing.accountManagerWith
import io.github.vooft.calencue.testing.mockClient
import io.github.vooft.calencue.testing.respondJson
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode

class GoogleHttpTest : FunSpec({
    val id = TestAccount.id

    test("requests carry the account's bearer token") {
        var header: String? = null
        val http = GoogleHttp(
            mockClient { request ->
                header = request.headers[HttpHeaders.Authorization]
                respondJson("""{"ok":true}""")
            },
            accountManagerWith(TestAccount),
            AppJson,
        )
        http.request(id) { url("https://example.test/x") }.bodyAsText() shouldBe """{"ok":true}"""
        header shouldBe "Bearer token-$id"
    }

    test("a 401 is retried once with a refreshed token") {
        val authenticator = FakeAuthenticator()
        var calls = 0
        val http = GoogleHttp(
            mockClient { if (++calls == 1) respondJson("{}", HttpStatusCode.Unauthorized) else respondJson("{}") },
            accountManagerWith(TestAccount, authenticator = authenticator),
            AppJson,
        )
        http.request(id) { url("https://example.test/x") }
        calls shouldBe 2
        authenticator.tokenRequests shouldBe listOf(id to false, id to true)
    }

    test("two 401s flag the account") {
        val accounts = accountManagerWith(TestAccount)
        val http = GoogleHttp(mockClient { respondJson("{}", HttpStatusCode.Unauthorized) }, accounts, AppJson)
        shouldThrow<GoogleApiException.Unauthorised> { http.request(id) { url("https://example.test/x") } }
        accounts.state.value.statusOf(id) shouldBe AccountStatus.NEEDS_SIGN_IN
    }

    test("an account that needs sign-in fails without sending anything") {
        val authenticator = FakeAuthenticator()
        var calls = 0
        val accounts = accountManagerWith(TestAccount, authenticator = authenticator)
        authenticator.tokens[id] = TokenResult.NeedsSignIn
        val http = GoogleHttp(
            mockClient {
                calls++
                respondJson("{}")
            },
            accounts,
            AppJson,
        )
        shouldThrow<GoogleApiException.Unauthorised> { http.request(id) { url("https://example.test/x") } }
        calls shouldBe 0
    }

    test("a token that cannot be fetched and a transport failure both mean offline") {
        val authenticator = FakeAuthenticator()
        val accounts = accountManagerWith(TestAccount, authenticator = authenticator)
        authenticator.tokens[id] = TokenResult.Failed(IllegalStateException("no network"))
        shouldThrow<GoogleApiException.Offline> {
            GoogleHttp(mockClient { respondJson("{}") }, accounts, AppJson).request(id) { url("https://example.test/x") }
        }

        var attempts = 0
        val failing = GoogleHttp(
            mockClient {
                attempts++
                throw IllegalStateException("boom")
            },
            accountManagerWith(TestAccount),
            AppJson,
        )
        shouldThrow<GoogleApiException.Offline> { failing.request(id) { url("https://example.test/x") } }
        // GET requests are retried after transport failures.
        attempts shouldBe 4
        attempts = 0
        shouldThrow<GoogleApiException.Offline> {
            failing.request(id) {
                method = HttpMethod.Post
                url("https://example.test/x")
            }
        }
        attempts shouldBe 1
    }

    test("rate limiting and server errors are retried, then reported") {
        var calls = 0
        val recovering = GoogleHttp(
            mockClient { if (++calls < 3) respondJson("{}", HttpStatusCode.TooManyRequests) else respondJson("{}") },
            accountManagerWith(TestAccount),
            AppJson,
        )
        recovering.request(id) { url("https://example.test/x") }
        calls shouldBe 3

        val limited = GoogleHttp(mockClient { respondJson("{}", HttpStatusCode.TooManyRequests) }, accountManagerWith(TestAccount), AppJson)
        shouldThrow<GoogleApiException.RateLimited> { limited.request(id) { url("https://example.test/x") } }

        val broken = GoogleHttp(mockClient { respondJson("{}", HttpStatusCode.ServiceUnavailable) }, accountManagerWith(TestAccount), AppJson)
        shouldThrow<GoogleApiException.Server> { broken.request(id) { url("https://example.test/x") } }.status shouldBe 503
    }

    test("a server error is retried only for requests that are safe to repeat; rate limiting always is") {
        suspend fun attempts(requestMethod: HttpMethod, status: HttpStatusCode): Int {
            var calls = 0
            val http = GoogleHttp(
                mockClient {
                    calls++
                    respondJson("{}", status)
                },
                accountManagerWith(TestAccount),
                AppJson,
            )
            shouldThrow<GoogleApiException> {
                http.request(id) {
                    method = requestMethod
                    url("https://example.test/x")
                }
            }
            return calls
        }

        attempts(HttpMethod.Post, HttpStatusCode.ServiceUnavailable) shouldBe 1
        attempts(HttpMethod.Put, HttpStatusCode.ServiceUnavailable) shouldBe 4
        attempts(HttpMethod.Get, HttpStatusCode.ServiceUnavailable) shouldBe 4
        attempts(HttpMethod.Post, HttpStatusCode.TooManyRequests) shouldBe 4
    }

    test("403, 404 and other statuses are mapped") {
        fun http(status: HttpStatusCode, body: String = "{}") = mockClient { respondJson(body, status) }
        val accounts = accountManagerWith(TestAccount)

        shouldThrow<GoogleApiException.NotFound> {
            GoogleHttp(http(HttpStatusCode.NotFound), accounts, AppJson).request(id) { url("https://example.test/x") }
        }
        shouldThrow<GoogleApiException.Forbidden> {
            GoogleHttp(http(HttpStatusCode.Forbidden, """{"error":{"errors":[{"reason":"insufficientPermissions"}]}}"""), accounts, AppJson)
                .request(id) { url("https://example.test/x") }
        }.reason shouldBe "insufficientPermissions"
        shouldThrow<GoogleApiException.RateLimited> {
            GoogleHttp(http(HttpStatusCode.Forbidden, """{"error":{"errors":[{"reason":"rateLimitExceeded"}]}}"""), accounts, AppJson)
                .request(id) { url("https://example.test/x") }
        }
        shouldThrow<GoogleApiException.Forbidden> {
            GoogleHttp(http(HttpStatusCode.Forbidden, "not json"), accounts, AppJson).request(id) { url("https://example.test/x") }
        }.reason shouldBe null
        shouldThrow<GoogleApiException.Unexpected> {
            GoogleHttp(http(HttpStatusCode.BadRequest), accounts, AppJson).request(id) { url("https://example.test/x") }
        }.status shouldBe 400
    }

    test("a body that cannot be decoded is an unexpected response") {
        val http = GoogleHttp(mockClient { respondJson("[1,2,3]") }, accountManagerWith(TestAccount), AppJson)
        shouldThrow<GoogleApiException.Unexpected> { http.requestJson<DriveFileDto>(id) { url("https://example.test/x") } }
    }

    test("path segments are percent-encoded") {
        encodePathSegment("en.usa#holiday@group.v.calendar.google.com") shouldBe "en.usa%23holiday%40group.v.calendar.google.com"
        encodePathSegment("Notes!A2:F") shouldBe "Notes%21A2%3AF"
        encodePathSegment("a b/ü") shouldBe "a%20b%2F%C3%BC"
        encodePathSegment("AZaz09-._~") shouldBe "AZaz09-._~"
    }
})
