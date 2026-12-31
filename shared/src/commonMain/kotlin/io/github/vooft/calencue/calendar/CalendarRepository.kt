package io.github.vooft.calencue.calendar

import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.CalendarGroup
import io.github.vooft.calencue.domain.CalendarInfo
import io.github.vooft.calencue.domain.DEFAULT_EVENT_COLOR
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.ResponseStatus
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.domain.parseHexColor
import io.github.vooft.calencue.google.CalendarApi
import io.github.vooft.calencue.google.CalendarListEntryDto
import io.github.vooft.calencue.google.EventDateDto
import io.github.vooft.calencue.google.EventDto
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** Turns Google Calendar data into the app's domain model. */
class CalendarRepository(private val api: CalendarApi) {
    /** The account's calendars, grouped and sorted: primary first, then by name. */
    suspend fun calendars(accountId: String): List<CalendarInfo> =
        api.listCalendars(accountId)
            .filterNot { it.hidden || it.deleted }
            .map(::toCalendar)
            .sortedWith(compareBy<CalendarInfo> { it.group }.thenByDescending { it.isPrimary }.thenBy { it.name.lowercase() })

    /** Events of [calendar] in [week] as seen in [zone]. Cancelled and declined events are left out. */
    suspend fun events(accountId: String, calendar: CalendarInfo, week: Week, zone: TimeZone): List<CalendarEvent> {
        val (from, to) = week.instantRange(zone)
        return events(accountId, calendar, from, to)
    }

    /** Events of [calendar] overlapping [from]..[to]. Cancelled and declined events are left out. */
    suspend fun events(accountId: String, calendar: CalendarInfo, from: Instant, to: Instant): List<CalendarEvent> =
        api.listEvents(accountId, calendar.id, from, to).mapNotNull { toEvent(it, calendar) }

    private fun toCalendar(entry: CalendarListEntryDto): CalendarInfo = CalendarInfo(
        id = entry.id,
        name = entry.summaryOverride?.takeIf { it.isNotBlank() } ?: entry.summary?.takeIf { it.isNotBlank() } ?: entry.id,
        color = parseHexColor(entry.backgroundColor) ?: DEFAULT_EVENT_COLOR,
        group = if (entry.accessRole == "owner") CalendarGroup.MINE else CalendarGroup.OTHER,
        isPrimary = entry.primary,
        visibleByDefault = entry.selected,
        isFreeBusyOnly = entry.accessRole == "freeBusyReader",
    )

    private fun toEvent(dto: EventDto, calendar: CalendarInfo): CalendarEvent? {
        if (dto.status == "cancelled") return null
        val ownResponse = dto.attendees?.firstOrNull { it.self }?.responseStatus
        if (ownResponse == "declined") return null
        val time = toEventTime(dto.start, dto.end) ?: return null
        return CalendarEvent(
            id = dto.id,
            calendarId = calendar.id,
            title = dto.summary?.takeIf { it.isNotBlank() } ?: if (calendar.isFreeBusyOnly) TITLE_BUSY else TITLE_UNTITLED,
            time = time,
            color = dto.colorId?.let { EVENT_COLORS[it] } ?: calendar.color,
            location = dto.location?.takeIf { it.isNotBlank() },
            htmlLink = dto.htmlLink,
            meetingLink = dto.hangoutLink,
            response = when (ownResponse) {
                "tentative" -> ResponseStatus.TENTATIVE
                "needsAction" -> ResponseStatus.NEEDS_ACTION
                else -> ResponseStatus.ACCEPTED
            },
        )
    }

    private fun toEventTime(start: EventDateDto?, end: EventDateDto?): EventTime? = try {
        when {
            start?.dateTime != null && end?.dateTime != null -> EventTime.Timed(Instant.parse(start.dateTime), Instant.parse(end.dateTime))
            start?.date != null && end?.date != null -> EventTime.AllDay(LocalDate.parse(start.date), LocalDate.parse(end.date))
            else -> null
        }
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        const val TITLE_BUSY = "Busy"
        const val TITLE_UNTITLED = "(No title)"

        /** Google Calendar's event colours by `colorId`. */
        val EVENT_COLORS: Map<String, Long> = mapOf(
            "1" to 0xFF7986CB, // Lavender
            "2" to 0xFF33B679, // Sage
            "3" to 0xFF8E24AA, // Grape
            "4" to 0xFFE67C73, // Flamingo
            "5" to 0xFFF6BF26, // Banana
            "6" to 0xFFF4511E, // Tangerine
            "7" to 0xFF039BE5, // Peacock
            "8" to 0xFF616161, // Graphite
            "9" to 0xFF3F51B5, // Blueberry
            "10" to 0xFF0B8043, // Basil
            "11" to 0xFFD50000, // Tomato
        )
    }
}
