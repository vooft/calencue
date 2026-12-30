package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.google.CalendarListEntryDto
import io.github.vooft.calencue.google.EventDateDto
import io.github.vooft.calencue.google.EventDto
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NoteRowCodec
import io.github.vooft.calencue.state.StateFixture
import io.github.vooft.calencue.state.stateFixture
import io.github.vooft.calencue.testing.OtherAccount
import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.testing.timedEvent
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.async

private fun event(id: String, start: String, title: String = id) = EventDto(
    id = id,
    summary = title,
    start = EventDateDto(dateTime = start),
    end = EventDateDto(dateTime = Instant.parse(start).plus(30.minutes).toString()),
)

private fun noteRow(eventId: String) = listOf("", "", "Private text that must never reach a notification", "", eventId, "")

/** The fixture's clock starts at 2026-12-29T10:20:00Z. */
class ReminderSchedulerTest : FunSpec({
    fun StateFixture.calendar(account: Account, id: String, selected: Boolean = true, vararg events: EventDto) {
        calendarApi.calendars[account.id] = calendarApi.calendars[account.id].orEmpty() +
            CalendarListEntryDto(id, summary = id, accessRole = "owner", selected = selected)
        calendarApi.events[id] = events.toList()
    }

    fun StateFixture.notesFor(account: Account, vararg eventIds: String) {
        drive.existing(account.id, "sheet-${account.id}", NoteRowCodec.HEADER, *eventIds.map(::noteRow).toTypedArray())
    }

    fun StateFixture.enable() {
        reminders.setEnabled(true)
        run()
    }

    fun StateFixture.scheduled() = notifier.reminders.map { it.eventId }

    /**
     * Calendars whose events the reminder scheduler asked for. The week view asks too, for whole weeks from
     * midnight; the scheduler asks from the current time.
     */
    fun StateFixture.lookups(): List<String> =
        calendarApi.eventRequests.zip(calendarApi.eventRanges).filterNot { (_, range) -> range.first.toString().endsWith("T00:00:00Z") }.map { it.first }

    test("off by default: nothing is asked of Google and nothing is scheduled") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()

            settings.remindersEnabled.value shouldBe false
            lookups() shouldBe emptyList()
            notifier.reminders shouldBe emptyList()
            notifier.permissionRequests shouldBe 0
            notifier.backgroundRefreshOn shouldBe false
        }
    }

    test("turning on asks for permission and schedules the events that have a note") {
        stateFixture {
            calendar(
                TestAccount, "main", true,
                event("review", "2026-12-29T14:00:00Z", title = "Design review"),
                event("lunch", "2026-12-29T12:00:00Z"),
            )
            notesFor(TestAccount, "review")
            signIn()
            enable()

            notifier.permissionRequests shouldBe 1
            settings.remindersEnabled.value shouldBe true
            reminders.permissionDenied.value shouldBe false
            notifier.backgroundRefreshOn shouldBe true
            notifier.reminders shouldBe listOf(
                Reminder(
                    eventId = "review",
                    title = "Design review",
                    text = "Starts at 14:00 · You have a note",
                    fireAt = Instant.parse("2026-12-29T13:50:00Z"),
                    eventStart = Instant.parse("2026-12-29T14:00:00Z"),
                ),
            )
            // From now, seven days ahead.
            lookups() shouldBe listOf("main")
            calendarApi.eventRanges.last() shouldBe (clock.instant to clock.instant + 7.days)
        }
    }

    test("a refused permission leaves reminders off and says so") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()
            notifier.permissionGranted = false
            enable()

            settings.remindersEnabled.value shouldBe false
            reminders.permissionDenied.value shouldBe true
            notifier.reminders shouldBe emptyList()
            lookups() shouldBe emptyList()

            notifier.permissionGranted = true
            enable()
            reminders.permissionDenied.value shouldBe false
            scheduled() shouldBe listOf("review")
        }
    }

    test("every signed-in account is covered, not only the active one") {
        stateFixture {
            calendar(TestAccount, "main", true, event("personal", "2026-12-29T15:00:00Z"))
            calendar(OtherAccount, "work", true, event("standup", "2026-12-29T11:00:00Z"))
            notesFor(TestAccount, "personal")
            notesFor(OtherAccount, "standup")
            signIn(OtherAccount)
            signIn(TestAccount)
            enable()

            scheduled() shouldBe listOf("standup", "personal")
        }
    }

    test("calendars hidden in the week view are left out") {
        stateFixture {
            calendar(TestAccount, "main", true, event("shown", "2026-12-29T14:00:00Z"))
            calendar(TestAccount, "unselected", false, event("unselected-event", "2026-12-29T15:00:00Z"))
            calendar(TestAccount, "hidden", true, event("hidden-event", "2026-12-29T16:00:00Z"))
            notesFor(TestAccount, "shown", "unselected-event", "hidden-event")
            settings.setCalendarVisibility(TestAccount.id, mapOf("hidden" to false))
            signIn()
            enable()

            scheduled() shouldBe listOf("shown")
            lookups() shouldBe listOf("main")
        }
    }

    test("an account without notes is not looked up in Google Calendar") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            signIn()
            enable()

            lookups() shouldBe emptyList()
            notifier.reminders shouldBe emptyList()
        }
    }

    test("writing and clearing a note updates the reminders without asking Google Calendar again") {
        stateFixture {
            calendar(
                TestAccount, "main", true,
                event("review", "2026-12-29T14:00:00Z"),
                event("retro", "2026-12-29T16:00:00Z"),
            )
            notesFor(TestAccount, "review")
            signIn()
            enable()
            scheduled() shouldBe listOf("review")
            val requests = lookups().size

            notes.save(TestAccount.id, timedEvent("retro", "2026-12-29T16:00:00Z", "2026-12-29T16:30:00Z"), "Bring the numbers")
            run()
            scheduled() shouldBe listOf("review", "retro")

            notes.save(TestAccount.id, timedEvent("review", "2026-12-29T14:00:00Z", "2026-12-29T14:30:00Z"), "")
            run()
            scheduled() shouldBe listOf("retro")
            lookups().size shouldBe requests
        }
    }

    test("changing the lead time moves the reminders") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()
            enable()

            reminders.setLeadMinutes(30)
            run()

            settings.reminderLeadMinutes.value shouldBe 30
            notifier.reminders.single().fireAt shouldBe Instant.parse("2026-12-29T13:30:00Z")
        }
    }

    test("turning off removes what was scheduled and stops the background refresh") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()
            enable()
            scheduled() shouldBe listOf("review")

            reminders.setEnabled(false)
            run()

            settings.remindersEnabled.value shouldBe false
            notifier.reminders shouldBe emptyList()
            notifier.backgroundRefreshOn shouldBe false
            val requests = lookups().size
            advance(ReminderScheduler.REFRESH_INTERVAL)
            lookups().size shouldBe requests
        }
    }

    test("events are looked up again every fifteen minutes while the app runs") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review", "added-later")
            signIn()
            enable()
            scheduled() shouldBe listOf("review")

            calendarApi.events["main"] = listOf(event("review", "2026-12-29T14:00:00Z"), event("added-later", "2026-12-29T12:00:00Z"))
            advance(ReminderScheduler.REFRESH_INTERVAL)

            scheduled() shouldBe listOf("added-later", "review")
        }
    }

    test("a failed refresh keeps what was scheduled before") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()
            enable()

            calendarApi.calendarListFailure = GoogleApiException.Offline(null)
            advance(ReminderScheduler.REFRESH_INTERVAL)
            scheduled() shouldBe listOf("review")

            calendarApi.calendarListFailure = null
            calendarApi.failingCalendars["main"] = GoogleApiException.Server(503)
            advance(ReminderScheduler.REFRESH_INTERVAL)
            scheduled() shouldBe listOf("review")
        }
    }

    test("signing out removes the reminders of that account") {
        stateFixture {
            calendar(TestAccount, "main", true, event("personal", "2026-12-29T15:00:00Z"))
            calendar(OtherAccount, "work", true, event("standup", "2026-12-29T11:00:00Z"))
            notesFor(TestAccount, "personal")
            notesFor(OtherAccount, "standup")
            signIn(OtherAccount)
            signIn(TestAccount)
            enable()

            accounts.signOut(OtherAccount.id)
            run()
            scheduled() shouldBe listOf("personal")

            accounts.signOut(TestAccount.id)
            run()
            notifier.reminders shouldBe emptyList()
        }
    }

    test("signing in while reminders are on picks up the new account") {
        stateFixture {
            calendar(TestAccount, "main", true, event("personal", "2026-12-29T15:00:00Z"))
            calendar(OtherAccount, "work", true, event("standup", "2026-12-29T11:00:00Z"))
            notesFor(TestAccount, "personal")
            notesFor(OtherAccount, "standup")
            signIn(TestAccount)
            enable()
            scheduled() shouldBe listOf("personal")

            signIn(OtherAccount)
            scheduled() shouldBe listOf("standup", "personal")
        }
    }

    test("a background wake-up returns once the reminders are up to date") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review", "added-later")
            signIn()
            enable()

            calendarApi.events["main"] = listOf(event("added-later", "2026-12-29T12:00:00Z"))
            val wakeUp = scope.async { reminders.refreshNow() }
            run()

            wakeUp.isCompleted shouldBe true
            scheduled() shouldBe listOf("added-later")
        }
    }

    test("a background wake-up does nothing while reminders are off") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()

            val wakeUp = scope.async { reminders.refreshNow() }
            run()

            wakeUp.isCompleted shouldBe true
            lookups() shouldBe emptyList()
            notifier.reminders shouldBe emptyList()
        }
    }

    test("reminders that were on when the app last ran are scheduled at start") {
        val first = StateFixture()
        try {
            first.settings.setRemindersEnabled(true)
        } finally {
            first.close()
        }
        val restarted = StateFixture(storage = first.storage)
        try {
            restarted.calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            restarted.notesFor(TestAccount, "review")
            restarted.signIn()

            restarted.notifier.permissionRequests shouldBe 0
            restarted.notifier.backgroundRefreshOn shouldBe true
            restarted.scheduled() shouldBe listOf("review")
        } finally {
            restarted.close()
        }
    }

    test("a test reminder is due ten seconds later and leaves the real reminders alone") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()
            enable()

            reminders.sendTest()
            run()

            notifier.tests shouldBe listOf(
                Reminder(
                    eventId = Reminder.TEST_ID,
                    title = "CalenCue test reminder",
                    text = "This is what a reminder looks like",
                    fireAt = clock.instant + Reminder.TEST_DELAY,
                    eventStart = clock.instant + Reminder.TEST_DELAY + 10.minutes,
                ),
            )
            scheduled() shouldBe listOf("review")
        }
    }

    test("nothing happens where the platform has no reminders") {
        val fixture = StateFixture(notifier = FakeReminderNotifier(isSupported = false))
        try {
            fixture.reminders.isSupported shouldBe false
            fixture.settings.setRemindersEnabled(true)
            fixture.calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            fixture.notesFor(TestAccount, "review")
            fixture.signIn()
            fixture.advance(ReminderScheduler.REFRESH_INTERVAL)

            fixture.lookups() shouldBe emptyList()
            fixture.notifier.replaceCalls shouldBe 0
            fixture.reminders.sendTest()
            fixture.run()
            fixture.notifier.tests shouldBe emptyList()
        } finally {
            fixture.close()
        }
    }
})
