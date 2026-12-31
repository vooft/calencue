package io.github.vooft.calencue.refresh

import com.russhwolf.settings.MapSettings
import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.FakeAuthenticator
import io.github.vooft.calencue.auth.SignInResult
import io.github.vooft.calencue.calendar.CalendarRepository
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.google.CalendarListEntryDto
import io.github.vooft.calencue.google.EventDateDto
import io.github.vooft.calencue.google.EventDto
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NoteRowCodec
import io.github.vooft.calencue.notes.NotesState
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.testing.FakeCalendarApi
import io.github.vooft.calencue.testing.FakeDriveApi
import io.github.vooft.calencue.testing.FakeSheetsApi
import io.github.vooft.calencue.testing.MutableClock
import io.github.vooft.calencue.testing.OtherAccount
import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.util.NoLogger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private fun event(id: String) = EventDto(
    id = id,
    summary = id,
    start = EventDateDto(dateTime = "2026-12-29T10:00:00Z"),
    end = EventDateDto(dateTime = "2026-12-29T11:00:00Z"),
)

class RefreshCoordinatorTest : FunSpec({
    val week = Week(LocalDate(2026, 12, 28))

    class Fixture {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler))
        val clock = MutableClock()
        val api = FakeCalendarApi().apply {
            calendars[TestAccount.id] = listOf(
                CalendarListEntryDto("main", summary = "Main", accessRole = "owner", primary = true, selected = true),
                CalendarListEntryDto("team", summary = "Team", accessRole = "reader", selected = true),
                CalendarListEntryDto("extra", summary = "Extra", accessRole = "reader", selected = false),
            )
            calendars[OtherAccount.id] = listOf(CalendarListEntryDto("work", summary = "Work", accessRole = "owner", primary = true, selected = true))
            events["main"] = listOf(event("m1"))
            events["team"] = listOf(event("t1"))
            events["extra"] = listOf(event("x1"))
            events["work"] = listOf(event("w1"))
        }
        val sheets = FakeSheetsApi()
        val drive = FakeDriveApi(sheets)
        val authenticator = FakeAuthenticator()
        val settings = AppSettings(MapSettings(), AppJson)
        val accounts = AccountManager(authenticator, settings)
        val notes = NotesStore(drive, sheets, clock, TimeZone.UTC)
        lateinit var coordinator: RefreshCoordinator

        suspend fun signIn(account: io.github.vooft.calencue.domain.Account = TestAccount) {
            authenticator.nextSignIn = SignInResult.Success(account)
            accounts.addAccount()
        }

        fun start() {
            coordinator = RefreshCoordinator(accounts, CalendarRepository(api), notes, settings, clock, TimeZone.UTC, scope, NoLogger)
            scheduler.runCurrent()
        }

        /** Moves both virtual time and the wall clock. */
        fun advance(duration: Duration) {
            clock.instant += duration
            scheduler.advanceTimeBy(duration)
            scheduler.runCurrent()
        }

        fun eventIds() = coordinator.weekData.value?.events?.map { it.id }

        fun close() = scope.cancel()
    }

    suspend fun fixture(block: suspend Fixture.() -> Unit) {
        val f = Fixture()
        try {
            f.block()
        } finally {
            f.close()
        }
    }

    test("nothing is loaded without an account or before a week is shown") {
        fixture {
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()
            coordinator.weekData.value shouldBe null
            coordinator.loadState.value shouldBe LoadState.Idle
            api.calendarListRequests shouldBe 0
        }
    }

    test("showing a week loads the visible calendars and the notes") {
        fixture {
            signIn()
            drive.existing(TestAccount.id, "s", NoteRowCodec.HEADER, listOf("", "", "a note", "", "m1", "main"))
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()

            val data = checkNotNull(coordinator.weekData.value)
            data.week shouldBe week
            data.calendars.map { it.id } shouldBe listOf("main", "extra", "team")
            data.visibleCalendarIds shouldBe setOf("main", "team")
            data.events.map { it.id } shouldBe listOf("m1", "t1")
            data.failedCalendarIds shouldBe emptySet()
            data.loadedAt shouldBe clock.now()
            coordinator.loadState.value shouldBe LoadState.Idle
            api.eventRequests.sorted() shouldBe listOf("main", "team")
            (notes.state(TestAccount.id).value as NotesState.Loaded).notes.keys shouldBe setOf("m1")
            coordinator.notesLoadFailed.value shouldBe false
        }
    }

    test("the state is Loading until the first result arrives") {
        fixture {
            signIn()
            val gate = CompletableDeferred<Unit>()
            api.beforeEvents = { gate.await() }
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()
            coordinator.loadState.value shouldBe LoadState.Loading
            coordinator.weekData.value shouldBe null

            gate.complete(Unit)
            scheduler.runCurrent()
            coordinator.loadState.value shouldBe LoadState.Idle
            eventIds() shouldBe listOf("m1", "t1")
        }
    }

    test("leaving a week cancels its load, and its late result is not applied") {
        fixture {
            signIn()
            val gate = CompletableDeferred<Unit>()
            var blocked = true
            api.beforeEvents = { if (blocked) gate.await() }
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()

            blocked = false
            api.events["main"] = listOf(event("next-week"))
            coordinator.showWeek(week.next())
            scheduler.runCurrent()
            gate.complete(Unit)
            scheduler.runCurrent()

            coordinator.weekData.value?.week shouldBe week.next()
            eventIds() shouldBe listOf("next-week", "t1")
        }
    }

    test("a week seen before is shown at once while it refreshes") {
        fixture {
            signIn()
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()
            coordinator.showWeek(week.next())
            scheduler.runCurrent()

            val gate = CompletableDeferred<Unit>()
            api.beforeEvents = { gate.await() }
            api.events["main"] = listOf(event("m2"))
            coordinator.showWeek(week)
            scheduler.runCurrent()

            coordinator.loadState.value shouldBe LoadState.Refreshing
            coordinator.weekData.value?.week shouldBe week
            eventIds() shouldBe listOf("m1", "t1")

            gate.complete(Unit)
            scheduler.runCurrent()
            coordinator.loadState.value shouldBe LoadState.Idle
            eventIds() shouldBe listOf("m2", "t1")
        }
    }

    test("one failing calendar is reported while the others load") {
        fixture {
            signIn()
            api.failingCalendars["team"] = GoogleApiException.Server(500)
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()

            eventIds() shouldBe listOf("m1")
            coordinator.weekData.value?.failedCalendarIds shouldBe setOf("team")
            coordinator.loadState.value shouldBe LoadState.Idle
        }
    }

    test("a calendar that fails on refresh keeps its earlier events") {
        fixture {
            signIn()
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()

            api.failingCalendars["team"] = GoogleApiException.Offline(null)
            coordinator.refresh()
            scheduler.runCurrent()

            eventIds() shouldBe listOf("m1", "t1")
            coordinator.weekData.value?.failedCalendarIds shouldBe setOf("team")
        }
    }

    test("when everything fails the state says why and earlier data stays") {
        fixture {
            signIn()
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()
            val loadedAt = coordinator.weekData.value?.loadedAt

            api.calendarListFailure = GoogleApiException.Offline(null)
            clock.instant += 10.seconds
            coordinator.refresh()
            scheduler.runCurrent()
            coordinator.loadState.value shouldBe LoadState.Offline
            eventIds() shouldBe listOf("m1", "t1")
            coordinator.weekData.value?.loadedAt shouldBe loadedAt

            api.calendarListFailure = null
            api.failingCalendars["main"] = GoogleApiException.Server(503)
            api.failingCalendars["team"] = GoogleApiException.Server(503)
            coordinator.refresh()
            scheduler.runCurrent()
            coordinator.loadState.value.shouldBeInstanceOf<LoadState.Error>()
            coordinator.weekData.value?.loadedAt shouldBe loadedAt

            api.calendarListFailure = GoogleApiException.Unauthorised()
            coordinator.refresh()
            scheduler.runCurrent()
            coordinator.loadState.value shouldBe LoadState.NeedsSignIn
        }
    }

    test("a failed notes load is flagged and does not fail the week") {
        fixture {
            signIn()
            drive.existing(TestAccount.id, "s", NoteRowCodec.HEADER)
            sheets.failure = GoogleApiException.Offline(null)
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()

            coordinator.notesLoadFailed.value shouldBe true
            coordinator.loadState.value shouldBe LoadState.Idle
            eventIds() shouldBe listOf("m1", "t1")

            sheets.failure = null
            coordinator.refresh()
            scheduler.runCurrent()
            coordinator.notesLoadFailed.value shouldBe false
        }
    }

    test("showing a calendar fetches only that calendar; hiding fetches nothing; choices persist") {
        fixture {
            signIn()
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()
            api.eventRequests.clear()
            api.calendarListRequests = 0

            coordinator.setCalendarVisible("extra", true)
            scheduler.runCurrent()
            api.eventRequests shouldBe listOf("extra")
            api.calendarListRequests shouldBe 0
            eventIds() shouldBe listOf("m1", "x1", "t1")

            api.eventRequests.clear()
            coordinator.setCalendarVisible("team", false)
            scheduler.runCurrent()
            api.eventRequests shouldBe emptyList()
            eventIds() shouldBe listOf("m1", "x1")
            coordinator.weekData.value?.visibleCalendarIds shouldBe setOf("main", "extra")

            // Showing it again needs no request: its events are still held for this week.
            coordinator.setCalendarVisible("team", true)
            scheduler.runCurrent()
            api.eventRequests shouldBe emptyList()
            eventIds() shouldBe listOf("m1", "x1", "t1")

            settings.calendarVisibility(TestAccount.id) shouldBe mapOf("extra" to true, "team" to true)
        }
    }

    test("stored choices override Google's own selection on the next load") {
        fixture {
            signIn()
            settings.setCalendarVisibility(TestAccount.id, mapOf("team" to false, "extra" to true))
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()
            api.eventRequests.sorted() shouldBe listOf("extra", "main")
            eventIds() shouldBe listOf("m1", "x1")
        }
    }

    test("switching the account drops the old data and loads the new account") {
        fixture {
            signIn()
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()

            signIn(OtherAccount)
            scheduler.runCurrent()
            coordinator.weekData.value?.calendars?.map { it.id } shouldBe listOf("work")
            eventIds() shouldBe listOf("w1")

            // Nothing of the other account is cached: going back loads from scratch.
            val gate = CompletableDeferred<Unit>()
            api.beforeEvents = { gate.await() }
            accounts.switchTo(TestAccount.id)
            scheduler.runCurrent()
            coordinator.weekData.value shouldBe null
            coordinator.loadState.value shouldBe LoadState.Loading
            gate.complete(Unit)
            scheduler.runCurrent()
            eventIds() shouldBe listOf("m1", "t1")
        }
    }

    test("signing out of the last account clears the screen and forgets its notes") {
        fixture {
            signIn()
            drive.existing(TestAccount.id, "s", NoteRowCodec.HEADER, listOf("", "", "a note", "", "m1", "main"))
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()

            accounts.signOut(TestAccount.id)
            scheduler.runCurrent()

            coordinator.weekData.value shouldBe null
            coordinator.loadState.value shouldBe LoadState.Idle
            notes.state(TestAccount.id).value shouldBe NotesState.NotLoaded
        }
    }

    test("re-authorising an account that needed sign-in reloads") {
        fixture {
            signIn()
            api.calendarListFailure = GoogleApiException.Unauthorised()
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()
            coordinator.loadState.value shouldBe LoadState.NeedsSignIn

            accounts.markNeedsSignIn(TestAccount.id)
            scheduler.runCurrent()
            api.calendarListFailure = null
            authenticator.nextSignIn = SignInResult.Success(TestAccount)
            accounts.reauthorise(TestAccount.id)
            scheduler.runCurrent()

            coordinator.loadState.value shouldBe LoadState.Idle
            eventIds() shouldBe listOf("m1", "t1")
        }
    }

    test("the week is refreshed every five minutes, only while in the foreground") {
        fixture {
            signIn()
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()
            api.calendarListRequests shouldBe 1

            advance(4.minutes)
            api.calendarListRequests shouldBe 1
            advance(1.minutes)
            api.calendarListRequests shouldBe 2

            coordinator.onBackground()
            scheduler.runCurrent()
            advance(20.minutes)
            api.calendarListRequests shouldBe 2
        }
    }

    test("returning to the foreground refreshes only when the data is older than a minute") {
        fixture {
            signIn()
            start()
            coordinator.showWeek(week)
            scheduler.runCurrent()

            coordinator.onBackground()
            scheduler.runCurrent()
            advance(30.seconds)
            coordinator.onForeground()
            scheduler.runCurrent()
            api.calendarListRequests shouldBe 1

            coordinator.onBackground()
            scheduler.runCurrent()
            advance(2.minutes)
            coordinator.onForeground()
            scheduler.runCurrent()
            api.calendarListRequests shouldBe 2

            // The periodic refresh is running again, and only once.
            coordinator.onForeground()
            scheduler.runCurrent()
            advance(5.minutes)
            api.calendarListRequests shouldBe 3
        }
    }
})
