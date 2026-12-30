package io.github.vooft.calencue.auth

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

@OptIn(ExperimentalForeignApi::class)
object IosPkceCrypto : PkceCrypto {
    override fun randomBytes(count: Int): ByteArray {
        val bytes = ByteArray(count)
        if (count == 0) return bytes
        val status = bytes.usePinned { pinned -> SecRandomCopyBytes(kSecRandomDefault, count.convert(), pinned.addressOf(0)) }
        check(status == errSecSuccess) { "The system random number generator failed ($status)" }
        return bytes
    }

    override fun sha256(input: ByteArray): ByteArray {
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        // An empty array has no element to take the address of; one unused byte stands in for it.
        val source = if (input.isEmpty()) ByteArray(1) else input
        source.usePinned { data ->
            digest.usePinned { out -> CC_SHA256(data.addressOf(0), input.size.convert(), out.addressOf(0)) }
        }
        return digest.asByteArray()
    }
}
