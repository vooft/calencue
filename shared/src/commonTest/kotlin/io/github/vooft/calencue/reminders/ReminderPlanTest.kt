package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.testing.allDayEvent
import io.github.vooft.calencue.testing.timedEvent
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ReminderPlanTest : FunSpec({
    val now = Instant.parse("2026-12-29T10:00:00Z")

    fun plan(
        vararg ids: String,
        events: List<io.github.vooft.calencue.domain.CalendarEvent>,
        leadMinutes: Int = 10,
        zone: TimeZone = TimeZone.UTC,
        format: TimeFormat = TimeFormat.H24,
        limit: Int = 48,
    ) = planReminders(events, ids.toSet(), leadMinutes.minutes, now, zone, format, limit)

    test("an event with a note is announced the lead time before it starts") {
        val events = listOf(timedEvent("review", "2026-12-29T14:00:00Z", "2026-12-29T15:00:00Z", title = "Design review"))
        plan("review", events = events) shouldBe listOf(
            Reminder(
                eventId = "review",
                title = "Design review",
                text = "Starts at 14:00 · You have a note",
                fireAt = Instant.parse("2026-12-29T13:50:00Z"),
                eventStart = Instant.parse("2026-12-29T14:00:00Z"),
            ),
        )
    }

    test("events without a note are left out") {
        val events = listOf(
            timedEvent("with", "2026-12-29T14:00:00Z", "2026-12-29T15:00:00Z"),
            timedEvent("without", "2026-12-29T16:00:00Z", "2026-12-29T17:00:00Z"),
        )
        plan("with", "elsewhere", events = events).map { it.eventId } shouldBe listOf("with")
    }

    test("all-day events are left out") {
        plan("day", events = listOf(allDayEvent("day", "2026-12-30", "2026-12-31"))) shouldBe emptyList()
    }

    test("a reminder whose time has come or passed is left out") {
        val events = listOf(
            timedEvent("started", "2026-12-29T09:00:00Z", "2026-12-29T11:00:00Z"),
            timedEvent("too-close", "2026-12-29T10:10:00Z", "2026-12-29T11:00:00Z"),
            timedEvent("just-ahead", "2026-12-29T10:10:01Z", "2026-12-29T11:00:00Z"),
        )
        plan("started", "too-close", "just-ahead", events = events).map { it.eventId } shouldBe listOf("just-ahead")
    }

    test("the lead time moves the reminder") {
        val events = listOf(timedEvent("e", "2026-12-29T14:00:00Z", "2026-12-29T15:00:00Z"))
        plan("e", events = events, leadMinutes = 60).single().fireAt shouldBe Instant.parse("2026-12-29T13:00:00Z")
    }

    test("the start time is written in the given zone and clock format") {
        val events = listOf(timedEvent("e", "2026-12-29T14:30:00Z", "2026-12-29T15:00:00Z"))
        val zone = UtcOffset(hours = 2).asTimeZone()
        plan("e", events = events, zone = zone).single().text shouldBe "Starts at 16:30 · You have a note"
        plan("e", events = events, zone = zone, format = TimeFormat.H12).single().text shouldBe "Starts at 4:30pm · You have a note"
    }

    test("earliest first, cut at the limit, one per event") {
        val events = listOf(
            timedEvent("c", "2026-12-29T16:00:00Z", "2026-12-29T17:00:00Z"),
            timedEvent("a", "2026-12-29T12:00:00Z", "2026-12-29T13:00:00Z"),
            timedEvent("b", "2026-12-29T14:00:00Z", "2026-12-29T15:00:00Z"),
            // The same occurrence seen through a second calendar.
            timedEvent("a", "2026-12-29T12:00:00Z", "2026-12-29T13:00:00Z", calendarId = "other"),
        )
        plan("a", "b", "c", events = events).map { it.eventId } shouldBe listOf("a", "b", "c")
        plan("a", "b", "c", events = events, limit = 2).map { it.eventId } shouldBe listOf("a", "b")
    }
})
