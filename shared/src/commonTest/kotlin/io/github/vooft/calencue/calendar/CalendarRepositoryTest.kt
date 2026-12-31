package io.github.vooft.calencue.calendar

import io.github.vooft.calencue.domain.CalendarGroup
import io.github.vooft.calencue.domain.CalendarInfo
import io.github.vooft.calencue.domain.DEFAULT_EVENT_COLOR
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.ResponseStatus
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.google.AttendeeDto
import io.github.vooft.calencue.google.CalendarListEntryDto
import io.github.vooft.calencue.google.EventDateDto
import io.github.vooft.calencue.google.EventDto
import io.github.vooft.calencue.testing.FakeCalendarApi
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

class CalendarRepositoryTest : FunSpec({
    val week = Week(LocalDate(2026, 12, 28))
    val calendar = CalendarInfo("cal", "Work", 0xFF16A765, CalendarGroup.MINE, isPrimary = true, visibleByDefault = true)
    val timedStart = EventDateDto(dateTime = "2026-12-29T15:00:00+01:00")
    val timedEnd = EventDateDto(dateTime = "2026-12-29T16:00:00+01:00")

    suspend fun map(vararg events: EventDto, calendarInfo: CalendarInfo = calendar) =
        CalendarRepository(FakeCalendarApi().apply { this.events[calendarInfo.id] = events.toList() })
            .events("acc", calendarInfo, week, TimeZone.UTC)

    test("calendars are filtered, grouped, named, coloured and sorted") {
        val api = FakeCalendarApi().apply {
            calendars["acc"] = listOf(
                CalendarListEntryDto("z@x", summary = "Zeta", accessRole = "owner", backgroundColor = "#16a765", selected = true),
                CalendarListEntryDto("holidays", summary = "Holidays in X", summaryOverride = "Holidays", accessRole = "reader"),
                CalendarListEntryDto("me@x", summary = "me@x", accessRole = "owner", primary = true, selected = true),
                CalendarListEntryDto("hidden", summary = "Hidden", accessRole = "owner", hidden = true),
                CalendarListEntryDto("gone", summary = "Gone", accessRole = "owner", deleted = true),
                CalendarListEntryDto("colleague@x", accessRole = "freeBusyReader", backgroundColor = "bad"),
                CalendarListEntryDto("alpha", summary = "alpha", accessRole = "owner"),
            )
        }

        CalendarRepository(api).calendars("acc") shouldBe listOf(
            CalendarInfo("me@x", "me@x", DEFAULT_EVENT_COLOR, CalendarGroup.MINE, isPrimary = true, visibleByDefault = true),
            CalendarInfo("alpha", "alpha", DEFAULT_EVENT_COLOR, CalendarGroup.MINE, isPrimary = false, visibleByDefault = false),
            CalendarInfo("z@x", "Zeta", 0xFF16A765, CalendarGroup.MINE, isPrimary = false, visibleByDefault = true),
            CalendarInfo(
                "colleague@x",
                "colleague@x",
                DEFAULT_EVENT_COLOR,
                CalendarGroup.OTHER,
                isPrimary = false,
                visibleByDefault = false,
                isFreeBusyOnly = true,
            ),
            CalendarInfo("holidays", "Holidays", DEFAULT_EVENT_COLOR, CalendarGroup.OTHER, isPrimary = false, visibleByDefault = false),
        )
    }

    test("the week is requested as its instant range") {
        val api = FakeCalendarApi()
        CalendarRepository(api).events("acc", calendar, week, TimeZone.UTC)
        api.eventRequests shouldBe listOf("cal")
    }

    test("a timed event") {
        val event = map(
            EventDto(
                id = "abc_20261229T140000Z",
                summary = "Weekly 1:1",
                location = "Room 4",
                start = timedStart,
                end = timedEnd,
                htmlLink = "https://calendar.google.com/event?eid=1",
                hangoutLink = "https://meet.google.com/abc",
            ),
        ).single()

        event.id shouldBe "abc_20261229T140000Z"
        event.calendarId shouldBe "cal"
        event.title shouldBe "Weekly 1:1"
        event.time shouldBe EventTime.Timed(Instant.parse("2026-12-29T14:00:00Z"), Instant.parse("2026-12-29T15:00:00Z"))
        event.color shouldBe 0xFF16A765
        event.location shouldBe "Room 4"
        event.htmlLink shouldBe "https://calendar.google.com/event?eid=1"
        event.meetingLink shouldBe "https://meet.google.com/abc"
        event.response shouldBe ResponseStatus.ACCEPTED
    }

    test("an all-day event keeps its exclusive end date") {
        map(EventDto("d", summary = "Trip", start = EventDateDto(date = "2026-12-30"), end = EventDateDto(date = "2027-01-02")))
            .single().time shouldBe EventTime.AllDay(LocalDate(2026, 12, 30), LocalDate(2027, 1, 2))
    }

    test("cancelled, declined and malformed events are dropped") {
        map(
            EventDto("cancelled", status = "cancelled", start = timedStart, end = timedEnd),
            EventDto("declined", start = timedStart, end = timedEnd, attendees = listOf(AttendeeDto(self = true, responseStatus = "declined"))),
            EventDto("no-time"),
            EventDto("half", start = timedStart),
            EventDto("garbage", start = EventDateDto(dateTime = "yesterday"), end = timedEnd),
            EventDto("kept", start = timedStart, end = timedEnd, attendees = listOf(AttendeeDto(self = false, responseStatus = "declined"))),
        ).map { it.id } shouldBe listOf("kept")
    }

    test("the user's own response decides the status") {
        fun withResponse(status: String?) = EventDto(
            id = status ?: "none",
            start = timedStart,
            end = timedEnd,
            attendees = listOf(AttendeeDto(self = false, responseStatus = "needsAction"), AttendeeDto(self = true, responseStatus = status)),
        )
        map(withResponse("accepted"), withResponse("tentative"), withResponse("needsAction"), withResponse(null)).map { it.response } shouldBe
            listOf(ResponseStatus.ACCEPTED, ResponseStatus.TENTATIVE, ResponseStatus.NEEDS_ACTION, ResponseStatus.ACCEPTED)
    }

    test("missing titles") {
        map(EventDto("a", start = timedStart, end = timedEnd), EventDto("b", summary = "  ", start = timedStart, end = timedEnd))
            .map { it.title } shouldBe listOf("(No title)", "(No title)")
        map(EventDto("a", start = timedStart, end = timedEnd), calendarInfo = calendar.copy(isFreeBusyOnly = true))
            .single().title shouldBe "Busy"
    }

    test("an event colour overrides the calendar colour; unknown colour ids do not") {
        map(
            EventDto("tomato", start = timedStart, end = timedEnd, colorId = "11"),
            EventDto("unknown", start = timedStart, end = timedEnd, colorId = "99"),
        ).map { it.color } shouldBe listOf(0xFFD50000, 0xFF16A765)
    }
})
