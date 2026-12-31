package io.github.vooft.calencue.state

import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.google.CalendarListEntryDto
import io.github.vooft.calencue.google.EventDateDto
import io.github.vooft.calencue.google.EventDto
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NoteRowCodec
import io.github.vooft.calencue.notes.NotesProblem
import io.github.vooft.calencue.refresh.LoadState
import io.github.vooft.calencue.testing.TestAccount
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.time.Duration.Companion.days

class WeekViewModelTest : FunSpec({
    // The fixture's clock reads Tuesday 2026-12-29.
    val thisWeek = Week(LocalDate(2026, 12, 28))

    fun StateFixture.oneCalendar() {
        calendarApi.calendars[TestAccount.id] = listOf(
            CalendarListEntryDto("main", summary = "Main", accessRole = "owner", primary = true, selected = true),
            CalendarListEntryDto("team", summary = "Team", accessRole = "reader", selected = true),
        )
        calendarApi.events["main"] = listOf(
            EventDto("m1", summary = "Standup", start = EventDateDto(dateTime = "2026-12-29T10:00:00Z"), end = EventDateDto(dateTime = "2026-12-29T10:30:00Z")),
            EventDto("m2", summary = "Trip", start = EventDateDto(date = "2026-12-30"), end = EventDateDto(date = "2027-01-01")),
        )
    }

    test("starts on the week containing today") {
        stateFixture {
            run()
            weekViewModel.state.value.week shouldBe thisWeek
            weekViewModel.state.value.title shouldBe "Dec 2026 – Jan 2027"
            weekViewModel.state.value.hasData shouldBe false
        }
    }

    test("events, calendars and note marks reach the state") {
        stateFixture {
            oneCalendar()
            drive.existing(TestAccount.id, "s", NoteRowCodec.HEADER, listOf("", "", "a note", "", "m1", "main"))
            signIn()

            val state = weekViewModel.state.value
            state.hasData shouldBe true
            state.isLoading shouldBe false
            state.layout.timed.values.flatten().map { it.segment.event.id } shouldBe listOf("m1")
            state.layout.allDay.map { it.event.id } shouldBe listOf("m2")
            state.calendars.map { it.name } shouldBe listOf("Main", "Team")
            state.visibleCalendarIds shouldBe setOf("main", "team")
            state.notedEventIds shouldBe setOf("m1")
            state.notesSheetUrl shouldBe "https://docs.google.com/spreadsheets/d/s"
            state.notesProblem shouldBe null
        }
    }

    test("navigation moves by whole weeks and Today returns") {
        stateFixture {
            oneCalendar()
            signIn()

            weekViewModel.showNext()
            run()
            weekViewModel.state.value.week shouldBe thisWeek.next()
            weekViewModel.state.value.title shouldBe "January 2027"
            weekViewModel.state.value.layout.allDay shouldBe emptyList()

            weekViewModel.showPrevious()
            weekViewModel.showPrevious()
            run()
            weekViewModel.state.value.week shouldBe thisWeek.previous()

            // Today follows the clock, not the moment the app started.
            clock.instant += 7.days
            weekViewModel.showToday()
            run()
            weekViewModel.state.value.week shouldBe thisWeek.next()
        }
    }

    test("events of the week just left are not shown under the new week") {
        stateFixture {
            oneCalendar()
            signIn()
            val gate = CompletableDeferred<Unit>()
            calendarApi.beforeEvents = { gate.await() }

            weekViewModel.showNext()
            run()

            val state = weekViewModel.state.value
            state.week shouldBe thisWeek.next()
            state.hasData shouldBe false
            state.loadState shouldBe LoadState.Loading
            state.layout.timed.values.flatten() shouldBe emptyList()
            gate.complete(Unit)
        }
    }

    test("changing the week start re-derives the week around the same day") {
        stateFixture {
            run()
            settings.setWeekStart(DayOfWeek.SUNDAY)
            run()
            weekViewModel.state.value.week shouldBe Week(LocalDate(2026, 12, 27))
            settings.setWeekStart(DayOfWeek.SATURDAY)
            run()
            weekViewModel.state.value.week shouldBe Week(LocalDate(2026, 12, 26))
        }
    }

    test("time format, failed calendars and an unusable notes sheet are surfaced") {
        stateFixture {
            oneCalendar()
            calendarApi.failingCalendars["team"] = GoogleApiException.Server(500)
            drive.existing(TestAccount.id, "s", listOf("something else"))
            signIn()
            settings.setTimeFormat(TimeFormat.H12)
            run()

            val state = weekViewModel.state.value
            state.timeFormat shouldBe TimeFormat.H12
            state.failedCalendarNames shouldBe listOf("Team")
            state.notesProblem shouldBe NotesProblem.UNRECOGNISED_LAYOUT
            state.notesSheetUrl shouldBe "https://docs.google.com/spreadsheets/d/s"
        }
    }

    test("hiding a calendar removes its events") {
        stateFixture {
            oneCalendar()
            signIn()
            weekViewModel.setCalendarVisible("main", false)
            run()
            weekViewModel.state.value.visibleCalendarIds shouldBe setOf("team")
            weekViewModel.state.value.layout.allDay shouldBe emptyList()
        }
    }
})
