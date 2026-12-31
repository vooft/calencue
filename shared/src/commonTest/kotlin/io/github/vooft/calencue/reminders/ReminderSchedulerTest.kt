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
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.async
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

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
                TestAccount,
                "main",
                true,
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
                TestAccount,
                "main",
                true,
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

    test("a start without a successful lookup leaves alone what the system still holds") {
        val first = StateFixture()
        try {
            first.signIn()
            first.settings.setRemindersEnabled(true)
        } finally {
            first.close()
        }
        val held =
            Reminder(
                "review",
                "Design review",
                "Starts at 14:00 · You have a note",
                Instant.parse("2026-12-29T13:50:00Z"),
                Instant.parse("2026-12-29T14:00:00Z"),
            )
        val restarted = StateFixture(storage = first.storage)
        try {
            restarted.calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z", title = "Design review"))
            restarted.notesFor(TestAccount, "review")
            restarted.notifier.reminders = listOf(held)
            restarted.calendarApi.calendarListFailure = GoogleApiException.Offline(null)
            restarted.run()

            restarted.notifier.replaceCalls shouldBe 0
            restarted.notifier.reminders shouldBe listOf(held)
            restarted.notifier.backgroundRefreshOn shouldBe true
            restarted.log.messages shouldContain
                "Reminders: not planning yet, the events of 1 accounts have not been looked up; what is scheduled stays"

            restarted.calendarApi.calendarListFailure = null
            restarted.advance(ReminderScheduler.REFRESH_INTERVAL)
            restarted.notifier.reminders shouldBe listOf(held)
            restarted.notifier.replaceCalls shouldBe 1
        } finally {
            restarted.close()
        }
    }

    test("coming to the foreground finds a note written on another device, on any account") {
        stateFixture {
            calendar(TestAccount, "main", true, event("personal", "2026-12-29T15:00:00Z"))
            calendar(OtherAccount, "work", true, event("standup", "2026-12-29T11:00:00Z"))
            notesFor(TestAccount, "personal")
            signIn(OtherAccount)
            signIn(TestAccount)
            enable()
            scheduled() shouldBe listOf("personal")

            // Fresh data: nothing to catch up on.
            val requests = lookups().size
            reminders.onForeground()
            run()
            lookups().size shouldBe requests

            // Written on the laptop for the account that is not shown, while the phone was asleep.
            notesFor(OtherAccount, "standup")
            clock.instant += 2.minutes
            reminders.onForeground()
            run()

            scheduled() shouldBe listOf("standup", "personal")
            log.messages shouldContain "Reminders: looking up the events of the next 7 days, the app came to the foreground"
        }
    }

    test("coming to the foreground does nothing while reminders are off") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()

            reminders.onForeground()
            run()

            lookups() shouldBe emptyList()
            notifier.reminders shouldBe emptyList()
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

    test("the log names a new reminder by a tag and its times, never by its title") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z", title = "Design review"))
            notesFor(TestAccount, "review")
            signIn()
            enable()

            log.messages shouldContain "Reminders: asked to turn on, notifications are allowed"
            log.messages shouldContain "Reminders: looking up the events of the next 7 days, reminders are on"
            log.messages shouldContain "Reminders: new reminder: event ${eventTag("review")} starting 14:00, reminder at 13:50 (in 210 min)"
            log.messages.last() shouldBe "Reminders: 1 scheduled (1 new, 0 changed, 0 removed), the next in 210 min"
            log.messages.forEach {
                it shouldNotContain "Design review"
                it shouldNotContain "Private text"
                it shouldNotContain "review"
            }
        }
    }

    test("a refresh that changes nothing says so") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()
            enable()
            log.messages.clear()

            advance(ReminderScheduler.REFRESH_INTERVAL)

            log.messages.first() shouldBe "Reminders: looking up the events of the next 7 days, 15 minutes have passed"
            log.messages.last() shouldBe "Reminders: 1 scheduled (no changes), the next in 195 min"
            log.messages.none { "new reminder" in it || "changed reminder" in it || "removed reminder" in it } shouldBe true
        }
    }

    test("the log says what moved a reminder and why one was removed") {
        stateFixture {
            calendar(
                TestAccount,
                "main",
                true,
                event("review", "2026-12-29T14:00:00Z"),
                event("retro", "2026-12-29T16:00:00Z"),
            )
            notesFor(TestAccount, "review", "retro")
            signIn()
            enable()
            log.messages.clear()

            reminders.setLeadMinutes(30)
            run()
            log.messages shouldBe listOf(
                "Reminders: planning again, the lead time is now 30 min",
                "Reminders: changed reminder for event ${eventTag("review")}: the reminder moved from 13:50 to 13:30",
                "Reminders: changed reminder for event ${eventTag("retro")}: the reminder moved from 15:50 to 15:30",
                "Reminders: 2 scheduled (0 new, 2 changed, 0 removed), the next in 190 min",
            )
            log.messages.clear()

            notes.save(TestAccount.id, timedEvent("review", "2026-12-29T14:00:00Z", "2026-12-29T14:30:00Z"), "")
            run()
            log.messages shouldBe listOf(
                "Reminders: planning again, the notes changed",
                "Reminders: removed reminder for event ${eventTag("review")}, which was set for 13:30: its event no longer has a note",
                "Reminders: 1 scheduled (0 new, 0 changed, 1 removed), the next in 310 min",
            )
            log.messages.clear()

            calendarApi.events["main"] = listOf(event("retro", "2026-12-30T09:00:00Z"))
            advance(ReminderScheduler.REFRESH_INTERVAL)
            log.messages shouldContain "Reminders: changed reminder for event ${eventTag("retro")}: " +
                "the event moved from 16:00 to 2026-12-30 09:00, the reminder moved from 15:30 to 2026-12-30 08:30"
            log.messages.clear()

            calendarApi.events["main"] = emptyList()
            advance(ReminderScheduler.REFRESH_INTERVAL)
            log.messages shouldContain "Reminders: removed reminder for event ${eventTag("retro")}, which was set for 2026-12-30 08:30: " +
                "its event is no longer among the upcoming events of the shown calendars"
            log.messages.last() shouldBe "Reminders: 0 scheduled (0 new, 0 changed, 1 removed)"
        }
    }

    test("the log says once why an event with a note gets no reminder") {
        stateFixture {
            calendar(
                TestAccount,
                "main",
                true,
                event("soon", "2026-12-29T10:25:00Z"),
                event("running", "2026-12-29T10:00:00Z"),
                EventDto(id = "holiday", summary = "holiday", start = EventDateDto(date = "2026-12-30"), end = EventDateDto(date = "2026-12-31")),
            )
            notesFor(TestAccount, "soon", "running", "holiday", "long-gone")
            signIn()
            enable()

            scheduled() shouldBe emptyList()
            log.messages shouldContain "Reminders: no reminder for event ${eventTag("soon")} starting 10:25: " +
                "it starts in 5 min, which is within the lead time of 10 min"
            log.messages shouldContain "Reminders: no reminder for event ${eventTag("running")} starting 10:00: it has already started"
            log.messages shouldContain "Reminders: no reminder for event ${eventTag("holiday")}: it is an all-day event"
            log.messages shouldContain "Reminders: 1 notes belong to events that are not among the upcoming events of the shown calendars " +
                "(over, more than 7 days ahead, or in a hidden calendar)"
            log.messages.last() shouldBe "Reminders: 0 scheduled (no changes)"
            log.messages.clear()

            advance(ReminderScheduler.REFRESH_INTERVAL)
            log.messages.last() shouldBe "Reminders: 0 scheduled (no changes)"
            log.messages.none { "no reminder for" in it || "notes belong" in it } shouldBe true
        }
    }

    test("a reminder whose time has come leaves the plan with that reason") {
        stateFixture {
            calendar(TestAccount, "main", true, event("standup", "2026-12-29T10:40:00Z"))
            notesFor(TestAccount, "standup")
            signIn()
            enable()
            scheduled() shouldBe listOf("standup")
            log.messages.clear()

            advance(ReminderScheduler.REFRESH_INTERVAL)

            scheduled() shouldBe emptyList()
            log.messages shouldContain "Reminders: removed reminder for event ${eventTag("standup")}, which was set for 10:30: its time has come"
            log.messages.none { "no reminder for" in it } shouldBe true
        }
    }

    test("a note for an event that appeared after the last look gets its reminder at once") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()
            enable()
            scheduled() shouldBe listOf("review")

            // Created in Google Calendar just now; the scheduler last looked before that.
            calendarApi.events["main"] = listOf(event("review", "2026-12-29T14:00:00Z"), event("fresh", "2026-12-29T11:00:00Z"))
            notes.save(TestAccount.id, timedEvent("fresh", "2026-12-29T11:00:00Z", "2026-12-29T11:30:00Z"), "Ask about the budget")
            run()

            scheduled() shouldBe listOf("fresh", "review")
            log.messages shouldContain
                "Reminders: looking up the events of the next 7 days, a note was written for an event that has not been looked up yet"
            log.messages shouldContain "Reminders: new reminder: event ${eventTag("fresh")} starting 11:00, reminder at 10:50 (in 30 min)"
        }
    }

    test("turning off says how many reminders were removed") {
        stateFixture {
            calendar(TestAccount, "main", true, event("review", "2026-12-29T14:00:00Z"))
            notesFor(TestAccount, "review")
            signIn()
            enable()

            reminders.setEnabled(false)
            run()

            log.messages.last() shouldBe "Reminders: off, 1 removed"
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
