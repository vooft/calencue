package io.github.vooft.calencue.auth

import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Tokens of one account.
 *
 * @property expiresAtEpochSeconds When [accessToken] stops being valid.
 */
@Serializable
data class StoredTokens(
    val refreshToken: String? = null,
    val accessToken: String? = null,
    val expiresAtEpochSeconds: Long = 0,
)

/** Persists tokens per account in the platform's token storage. */
class TokenStore(private val settings: Settings, private val json: Json) {
    fun load(accountId: String): StoredTokens? =
        settings.getStringOrNull(key(accountId))?.let { runCatching { json.decodeFromString<StoredTokens>(it) }.getOrNull() }

    fun save(accountId: String, tokens: StoredTokens) {
        settings.putString(key(accountId), json.encodeToString(StoredTokens.serializer(), tokens))
    }

    fun remove(accountId: String) {
        settings.remove(key(accountId))
    }

    private fun key(accountId: String) = "tokens.$accountId"
}
