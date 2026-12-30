package io.github.vooft.calencue.domain

enum class CalendarGroup { MINE, OTHER }

/**
 * A calendar from the account's Google Calendar list.
 *
 * @property color ARGB colour, e.g. `0xFF1A73E8`.
 * @property visibleByDefault Google's own "selected" flag, used until the user overrides it.
 * @property isFreeBusyOnly The account may only see when this calendar is busy, not event details.
 */
data class CalendarInfo(
    val id: String,
    val name: String,
    val color: Long,
    val group: CalendarGroup,
    val isPrimary: Boolean,
    val visibleByDefault: Boolean,
    val isFreeBusyOnly: Boolean = false,
)
