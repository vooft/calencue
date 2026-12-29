package io.github.vooft.calencue.domain

import kotlin.time.Instant
import kotlinx.datetime.LocalDate

sealed interface EventTime {
    /** An event with a start and end instant. */
    data class Timed(val start: Instant, val end: Instant) : EventTime

    /** An all-day event. [endExclusive] is the day after the last day, as in the Calendar API. */
    data class AllDay(val start: LocalDate, val endExclusive: LocalDate) : EventTime
}

/** The signed-in user's answer to an invitation. Declined events are never loaded. */
enum class ResponseStatus { ACCEPTED, TENTATIVE, NEEDS_ACTION }

/**
 * One occurrence of a calendar event.
 *
 * @property id Occurrence id from Google Calendar; this is the note key.
 * @property color ARGB colour: the event's own colour, or its calendar's.
 */
data class CalendarEvent(
    val id: String,
    val calendarId: String,
    val title: String,
    val time: EventTime,
    val color: Long,
    val location: String? = null,
    val htmlLink: String? = null,
    val meetingLink: String? = null,
    val response: ResponseStatus = ResponseStatus.ACCEPTED,
)
