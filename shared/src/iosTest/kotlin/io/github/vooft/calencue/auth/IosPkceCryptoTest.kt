package io.github.vooft.calencue.auth

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class IosPkceCryptoTest : FunSpec({
    test("PKCE challenge matches the RFC 7636 test vector") {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        PkceAuthenticator.base64Url(IosPkceCrypto.sha256(verifier.encodeToByteArray())) shouldBe
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
    }

    test("SHA-256 of empty input") {
        PkceAuthenticator.base64Url(IosPkceCrypto.sha256(ByteArray(0))) shouldBe "47DEQpj8HBSa-_TImW-5JCeuQeRkm5NMpJWZG3hSuFU"
    }

    test("random bytes have the requested length and differ between calls") {
        IosPkceCrypto.randomBytes(32).size shouldBe 32
        IosPkceCrypto.randomBytes(0).size shouldBe 0
        IosPkceCrypto.randomBytes(32).toList() shouldNotBe IosPkceCrypto.randomBytes(32).toList()
    }
})
