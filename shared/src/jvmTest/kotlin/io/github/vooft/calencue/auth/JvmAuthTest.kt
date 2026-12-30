package io.github.vooft.calencue.auth

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.net.HttpURLConnection
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

class JvmAuthTest : FunSpec({
    fun get(url: String): Pair<Int, String> {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        val status = connection.responseCode
        val body = (if (status < 400) connection.inputStream else connection.errorStream)?.readBytes()?.decodeToString().orEmpty()
        return status to body
    }

    test("PKCE challenge matches the RFC 7636 test vector") {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        PkceAuthenticator.base64Url(JvmPkceCrypto.sha256(verifier.encodeToByteArray())) shouldBe
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    }

    test("random bytes have the requested length and differ between calls") {
        JvmPkceCrypto.randomBytes(32).size shouldBe 32
        JvmPkceCrypto.randomBytes(32).toList() shouldNotBe JvmPkceCrypto.randomBytes(32).toList()
    }

    test("the loopback listener ignores unrelated requests and returns the redirect") {
        val opened = CompletableDeferred<String>()
        val browser = LoopbackAuthBrowser(openBrowser = { opened.complete(it) }, timeout = 10.seconds)

        coroutineScope {
            val result = async { browser.authorise { redirectUri -> "https://example.test/auth?redirect_uri=$redirectUri" } }
            val redirectUri = opened.await().substringAfter("redirect_uri=")

            withContext(Dispatchers.IO) {
                get("$redirectUri/favicon.ico").first shouldBe 404
                val (status, body) = get("$redirectUri/?state=abc&code=4%2F0A")
                status shouldBe 200
                body.contains("You can close this tab") shouldBe true
            }

            result.await() shouldBe AuthRedirect(redirectUri, "$redirectUri/?state=abc&code=4%2F0A")
        }
    }

    test("the loopback listener gives up after the timeout") {
        LoopbackAuthBrowser(openBrowser = {}, timeout = 600.milliseconds).authorise { "https://example.test" } shouldBe null
    }
})
