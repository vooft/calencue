package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.formatTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * A notification to show at [fireAt] for an event that has a note.
 *
 * It names the event and says that a note exists; the note's text is never part of it.
 */
data class Reminder(
    val eventId: String,
    val title: String,
    val text: String,
    val fireAt: Instant,
    val eventStart: Instant,
) {
    companion object {
        /** Never the id of a real event; platforms use it to keep the test reminder apart from real ones. */
        const val TEST_ID = "calencue-test-reminder"

        /** How long after the request the test reminder appears: enough to lock the phone or leave the app. */
        val TEST_DELAY = 10.seconds

        /** A made-up reminder for checking that the device shows notifications at all. */
        fun test(now: Instant): Reminder = Reminder(
            eventId = TEST_ID,
            title = "CalenCue test reminder",
            text = "This is what a reminder looks like",
            fireAt = now + TEST_DELAY,
            eventStart = now + TEST_DELAY + 10.minutes,
        )
    }
}

/**
 * The reminders to schedule: one per timed event in [events] that has a note and whose reminder time,
 * [lead] before its start, is still ahead of [now]. Earliest first, at most [limit].
 *
 * All-day events get no reminder: they have no start time to count back from.
 */
fun planReminders(
    events: Collection<CalendarEvent>,
    notedEventIds: Set<String>,
    lead: Duration,
    now: Instant,
    zone: TimeZone,
    timeFormat: TimeFormat,
    limit: Int,
): List<Reminder> =
    events.asSequence()
        .filter { it.id in notedEventIds }
        .distinctBy { it.id }
        .mapNotNull { event ->
            val start = (event.time as? EventTime.Timed)?.start ?: return@mapNotNull null
            val fireAt = start - lead
            if (fireAt <= now) return@mapNotNull null
            Reminder(
                eventId = event.id,
                title = event.title,
                text = "Starts at ${formatTime(start.toLocalDateTime(zone).time, timeFormat)} · You have a note",
                fireAt = fireAt,
                eventStart = start,
            )
        }
        .sortedWith(compareBy<Reminder> { it.fireAt }.thenBy { it.eventId })
        .take(limit)
        .toList()
