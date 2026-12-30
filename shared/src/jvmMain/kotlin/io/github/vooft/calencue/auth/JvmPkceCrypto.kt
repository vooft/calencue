package io.github.vooft.calencue.auth

import java.security.MessageDigest
import java.security.SecureRandom

object JvmPkceCrypto : PkceCrypto {
    private val random = SecureRandom()

    override fun randomBytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

    override fun sha256(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(input)
}
