package io.github.vooft.calencue.reminders

import com.russhwolf.settings.MapSettings
import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.FakeAuthenticator
import io.github.vooft.calencue.auth.SignInResult
import io.github.vooft.calencue.calendar.CalendarRepository
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.google.CalendarListEntryDto
import io.github.vooft.calencue.google.EventDateDto
import io.github.vooft.calencue.google.EventDto
import io.github.vooft.calencue.notes.NoteRowCodec
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.testing.FakeCalendarApi
import io.github.vooft.calencue.testing.FakeDriveApi
import io.github.vooft.calencue.testing.FakeSheetsApi
import io.github.vooft.calencue.testing.MutableClock
import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.testing.timedEvent
import io.github.vooft.calencue.util.NoLogger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.datetime.TimeZone

/**
 * The whole desktop reminder path with simulated events: fake Google services, the real scheduler and the real
 * desktop timer, up to the point where the operating system would be asked to show the notification.
 */
class DesktopReminderEndToEndTest : FunSpec({
    class Fixture {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler))
        val clock = MutableClock(Instant.parse("2026-12-29T10:20:00Z"))
        val calendarApi = FakeCalendarApi().apply {
            calendars[TestAccount.id] = listOf(CalendarListEntryDto("main", summary = "Main", accessRole = "owner", primary = true, selected = true))
        }
        val sheets = FakeSheetsApi()
        val drive = FakeDriveApi(sheets)
        val authenticator = FakeAuthenticator()
        val settings = AppSettings(MapSettings(), AppJson)
        val accounts = AccountManager(authenticator, settings)
        val notes = NotesStore(drive, sheets, clock, TimeZone.UTC)

        /** What the operating system would have been asked to show. */
        val shown = mutableListOf<String>()
        val notifier = DesktopReminderNotifier(clock, NoLogger, scope) { title, text -> shown += "$title | $text" }
        val reminders = ReminderScheduler(accounts, CalendarRepository(calendarApi), notes, settings, notifier, clock, TimeZone.UTC, scope, NoLogger)

        fun event(id: String, title: String, startsIn: Duration) {
            val start = clock.instant + startsIn
            calendarApi.events["main"] = calendarApi.events["main"].orEmpty() + EventDto(
                id = id,
                summary = title,
                start = EventDateDto(dateTime = start.toString()),
                end = EventDateDto(dateTime = (start + 30.minutes).toString()),
            )
        }

        fun existingNotes(vararg eventIds: String) {
            val rows = eventIds.map { listOf("", "", "Private text", "", it, "") }
            drive.existing(TestAccount.id, "sheet", NoteRowCodec.HEADER, *rows.toTypedArray())
        }

        suspend fun start(leadMinutes: Int = 5) {
            settings.setReminderLeadMinutes(leadMinutes)
            authenticator.nextSignIn = SignInResult.Success(TestAccount)
            accounts.addAccount()
            reminders.setEnabled(true)
            scheduler.runCurrent()
        }

        /** Moves the wall clock and the timers together, in small steps as real time would. */
        fun advance(duration: Duration) {
            var left = duration
            while (left > Duration.ZERO) {
                val step = minOf(left, 5.seconds)
                clock.instant += step
                scheduler.advanceTimeBy(step)
                scheduler.runCurrent()
                left -= step
            }
        }
    }

    suspend fun fixture(block: suspend Fixture.() -> Unit) {
        val fixture = Fixture()
        try {
            fixture.block()
        } finally {
            fixture.scope.cancel()
        }
    }

    test("an event with a note is announced once, the lead time before it starts") {
        fixture {
            event("review", "Design review", startsIn = 10.minutes)
            event("lunch", "Lunch", startsIn = 20.minutes)
            existingNotes("review")
            start(leadMinutes = 5)

            advance(4.minutes + 55.seconds)
            shown shouldBe emptyList()

            advance(30.seconds)
            shown shouldBe listOf("Design review | Starts at 10:30 · You have a note")

            // Through the start of both events and two periodic refreshes: nothing more.
            advance(40.minutes)
            shown shouldBe listOf("Design review | Starts at 10:30 · You have a note")
        }
    }

    test("a note written while the app runs brings a reminder for that event") {
        fixture {
            event("retro", "Retrospective", startsIn = 20.minutes)
            existingNotes("something-old")
            start(leadMinutes = 5)
            advance(2.minutes)

            notes.save(TestAccount.id, timedEvent("retro", "2026-12-29T10:40:00Z", "2026-12-29T11:10:00Z"), "Bring the numbers")
            scheduler.runCurrent()
            advance(12.minutes)
            shown shouldBe emptyList()

            advance(1.minutes + 30.seconds)
            shown shouldBe listOf("Retrospective | Starts at 10:40 · You have a note")
        }
    }

    test("an event that starts sooner than the lead time is not announced") {
        fixture {
            event("soon", "Starts in three minutes", startsIn = 3.minutes)
            existingNotes("soon")
            start(leadMinutes = 5)

            advance(30.minutes)
            shown shouldBe emptyList()
        }
    }

    test("an event that appears in the calendar later is picked up by the periodic refresh") {
        fixture {
            existingNotes("late-addition")
            start(leadMinutes = 10)
            advance(5.minutes)
            event("late-addition", "Added later", startsIn = 40.minutes)

            // The refresh runs fifteen minutes after the start; the reminder is due at 10:55.
            advance(29.minutes)
            shown shouldBe emptyList()
            advance(1.minutes + 30.seconds)
            shown shouldBe listOf("Added later | Starts at 11:05 · You have a note")
        }
    }
})
