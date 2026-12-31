package io.github.vooft.calencue.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Sample data for previews and rendering checks. Never used with a real account. */
object FakeData {
    private const val WORK = "work@example.com"
    private const val HOME = "home@example.com"
    private const val TEAM = "team@group.calendar.google.com"

    val calendars: List<CalendarInfo> = listOf(
        CalendarInfo(WORK, "Work", 0xFF039BE5, CalendarGroup.MINE, isPrimary = true, visibleByDefault = true),
        CalendarInfo(HOME, "Personal", 0xFF33B679, CalendarGroup.MINE, isPrimary = false, visibleByDefault = true),
        CalendarInfo(TEAM, "Team", 0xFF8E24AA, CalendarGroup.OTHER, isPrimary = false, visibleByDefault = true),
    )

    /** Ids of the sample events that carry a note. */
    val notedEventIds: Set<String> = setOf("standup-1", "review", "conference", "quick", "dinner")

    fun events(week: Week, zone: TimeZone): List<CalendarEvent> {
        fun day(index: Int): LocalDate = week.firstDay.plus(index, DateTimeUnit.DAY)

        fun timed(
            id: String,
            title: String,
            dayIndex: Int,
            start: String,
            end: String,
            calendar: CalendarInfo = calendars[0],
            endDayIndex: Int = dayIndex,
            color: Long = calendar.color,
            response: ResponseStatus = ResponseStatus.ACCEPTED,
        ): CalendarEvent {
            fun instant(dayOffset: Int, time: String) = time.split(":").let { (hour, minute) ->
                day(dayOffset).atStartOfDayIn(zone) + hour.toInt().hours + minute.toInt().minutes
            }
            return CalendarEvent(
                id = id,
                calendarId = calendar.id,
                title = title,
                time = EventTime.Timed(instant(dayIndex, start), instant(endDayIndex, end)),
                color = color,
                location = "Room 4",
                htmlLink = "https://calendar.google.com/",
                response = response,
            )
        }

        fun allDay(id: String, title: String, first: Int, lastInclusive: Int, calendar: CalendarInfo) = CalendarEvent(
            id = id,
            calendarId = calendar.id,
            title = title,
            time = EventTime.AllDay(day(first), day(lastInclusive + 1)),
            color = calendar.color,
        )

        return listOf(
            allDay("conference", "Kotlin conference", 1, 3, calendars[0]),
            allDay("holiday", "Public holiday", 4, 4, calendars[2]),
            allDay("trip", "Trip to Lisbon", 5, 9, calendars[1]),
            allDay("oncall", "On call", -2, 0, calendars[2]),
            allDay("birthday", "Sam's birthday", 1, 1, calendars[1]),
            allDay("release", "Release freeze", 1, 2, calendars[2]),
            timed("standup-0", "Stand-up", 0, "09:30", "09:45"),
            timed("standup-1", "Stand-up", 1, "09:30", "09:45"),
            timed("standup-2", "Stand-up", 2, "09:30", "09:45"),
            timed("standup-3", "Stand-up", 3, "09:30", "09:45"),
            timed("planning", "Sprint planning", 0, "10:00", "12:00"),
            timed("one-on-one", "Weekly 1:1", 0, "11:00", "11:30", calendars[2]),
            timed("lunch", "Lunch with Alex", 0, "12:30", "13:30", calendars[1]),
            timed("review", "Design review", 1, "10:00", "11:30", color = 0xFFF4511E),
            timed("interview", "Interview: backend engineer", 1, "10:30", "11:30", calendars[2]),
            timed("sync", "Platform sync", 1, "10:45", "11:15", response = ResponseStatus.TENTATIVE),
            timed("quick", "Quick call", 1, "14:00", "14:10"),
            timed("focus", "Focus time", 2, "13:00", "17:00", color = 0xFF616161),
            timed("retro", "Retrospective", 2, "15:00", "16:00", response = ResponseStatus.NEEDS_ACTION),
            timed("dentist", "Dentist", 3, "08:00", "09:00", calendars[1]),
            timed("workshop", "Architecture workshop", 3, "13:00", "15:30", color = 0xFFF6BF26),
            timed("dinner", "Dinner", 4, "19:00", "21:00", calendars[1]),
            timed("deploy", "Night deployment", 4, "23:00", "01:30", endDayIndex = 5, calendar = calendars[2]),
            timed("run", "Morning run", 6, "07:00", "08:00", calendars[1]),
        )
    }
}
