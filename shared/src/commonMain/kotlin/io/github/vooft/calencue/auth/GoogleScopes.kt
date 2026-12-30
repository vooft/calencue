package io.github.vooft.calencue.auth

/** The Google OAuth scopes CalenCue requests. See docs/architecture.md, "Permissions". */
object GoogleScopes {
    const val CALENDAR_LIST = "https://www.googleapis.com/auth/calendar.calendarlist.readonly"
    const val CALENDAR_EVENTS = "https://www.googleapis.com/auth/calendar.events.readonly"
    const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"

    /** Identify the account; Google reports these back under different names, so they are not verified. */
    val identity: List<String> = listOf("openid", "email", "profile")

    /** Scopes without which the app cannot work; the user can untick each of them on the consent screen. */
    val required: List<String> = listOf(CALENDAR_LIST, CALENDAR_EVENTS, DRIVE_FILE)

    val all: List<String> = identity + required

    /** The value of the OAuth `scope` parameter. */
    val requestValue: String = all.joinToString(" ")

    /** The required scopes that are absent from [granted]. */
    fun missing(granted: Collection<String>): Set<String> = required.filterNot { it in granted }.toSet()

    /** [granted] is the space-separated `scope` value of a token response. */
    fun missing(granted: String?): Set<String> = missing(granted.orEmpty().split(' ').filter { it.isNotBlank() })

    /** A short description of [scope] for error messages. */
    fun describe(scope: String): String = when (scope) {
        CALENDAR_LIST -> "see the list of your calendars"
        CALENDAR_EVENTS -> "view events on your calendars"
        DRIVE_FILE -> "create and edit its own notes spreadsheet in your Google Drive"
        else -> scope
    }
}
