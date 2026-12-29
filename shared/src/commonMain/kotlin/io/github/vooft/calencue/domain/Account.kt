package io.github.vooft.calencue.domain

import kotlinx.serialization.Serializable

/**
 * A signed-in Google account.
 *
 * @property id Google's stable subject identifier (`sub`).
 */
@Serializable
data class Account(
    val id: String,
    val email: String,
    val displayName: String? = null,
    val pictureUrl: String? = null,
)
