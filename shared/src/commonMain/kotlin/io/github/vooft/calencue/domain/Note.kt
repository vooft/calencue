package io.github.vooft.calencue.domain

import kotlin.time.Instant

/** A private plain-text note attached to the event occurrence with id [eventId]. */
data class Note(
    val eventId: String,
    val text: String,
    val updatedAt: Instant?,
) {
    companion object {
        /** Google Sheets stores at most this many characters in one cell. */
        const val MAX_LENGTH = 50_000
    }
}
