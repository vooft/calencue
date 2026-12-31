package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Instant

/*
 * What the reminder log says about single events. A log line never carries a title or note text: an event is
 * named by a tag and by its times.
 */

/** A short tag that stays the same for an event, so that its log lines can be told apart. Shows neither title nor id. */
internal fun eventTag(eventId: String): String =
    "#" + eventId.hashCode().toUInt().toString(HEX_RADIX).padStart(HASH_HEX_DIGITS, '0').take(TAG_HEX_DIGITS)

private const val HEX_RADIX = 16
private const val HASH_HEX_DIGITS = 8
private const val TAG_HEX_DIGITS = 6

/** "16:20" for a time on the day of [now], "2026-12-31 09:00" for any other day. */
internal fun logTime(instant: Instant, now: Instant, zone: TimeZone): String {
    val local = instant.toLocalDateTime(zone)
    val time = "${local.hour.toString().padStart(2, '0')}:${local.minute.toString().padStart(2, '0')}"
    return if (local.date == now.toLocalDateTime(zone).date) time else "${local.date} $time"
}

internal fun describeReminder(reminder: Reminder, now: Instant, zone: TimeZone): String =
    "event ${eventTag(reminder.eventId)} starting ${logTime(reminder.eventStart, now, zone)}, " +
        "reminder at ${logTime(reminder.fireAt, now, zone)} (in ${(reminder.fireAt - now).inWholeMinutes} min)"

/** Why an event that has a note gets no reminder. */
internal enum class NoReminder { ALL_DAY, STARTED, WITHIN_LEAD, OVER_LIMIT }

/** The reason for [event], which has a note, when the plan holds no reminder for it. */
internal fun noReminderReason(event: CalendarEvent, lead: Duration, now: Instant): NoReminder {
    val start = (event.time as? EventTime.Timed)?.start ?: return NoReminder.ALL_DAY
    return when {
        start <= now -> NoReminder.STARTED
        start - lead <= now -> NoReminder.WITHIN_LEAD
        else -> NoReminder.OVER_LIMIT
    }
}

internal fun describeNoReminder(reason: NoReminder, event: CalendarEvent, lead: Duration, now: Instant, limit: Int): String =
    when (reason) {
        NoReminder.ALL_DAY -> "it is an all-day event"
        NoReminder.STARTED -> "it has already started"
        NoReminder.WITHIN_LEAD -> {
            val start = (event.time as EventTime.Timed).start
            "it starts in ${(start - now).inWholeMinutes} min, which is within the lead time of ${lead.inWholeMinutes} min"
        }
        NoReminder.OVER_LIMIT -> "more than $limit reminders are due before it"
    }

/** What differs between two plans, as counted and as log lines. */
internal data class ReminderChanges(val added: Int, val changed: Int, val removed: Int, val lines: List<String>)

/**
 * Compares the plan handed to the platform last time, [before], with the new one, [after].
 *
 * @param whyRemoved The reason a reminder of [before] is not part of [after].
 */
internal fun reminderChanges(
    before: Map<String, Reminder>,
    after: List<Reminder>,
    now: Instant,
    zone: TimeZone,
    whyRemoved: (Reminder) -> String,
): ReminderChanges {
    val lines = mutableListOf<String>()
    var added = 0
    var changed = 0
    for (reminder in after) {
        val old = before[reminder.eventId]
        if (old == null) {
            added++
            lines += "new reminder: ${describeReminder(reminder, now, zone)}"
        } else if (old != reminder) {
            changed++
            val what = buildList {
                if (old.eventStart != reminder.eventStart) {
                    add("the event moved from ${logTime(old.eventStart, now, zone)} to ${logTime(reminder.eventStart, now, zone)}")
                }
                if (old.fireAt != reminder.fireAt) {
                    add("the reminder moved from ${logTime(old.fireAt, now, zone)} to ${logTime(reminder.fireAt, now, zone)}")
                }
                if (old.title != reminder.title) add("the title changed")
                if (old.text != reminder.text && old.eventStart == reminder.eventStart) add("the text changed")
            }
            lines += "changed reminder for event ${eventTag(reminder.eventId)}: ${what.joinToString()}"
        }
    }
    val kept = after.mapTo(HashSet()) { it.eventId }
    val gone = before.values.filterNot { it.eventId in kept }.sortedWith(compareBy<Reminder> { it.fireAt }.thenBy { it.eventId })
    for (old in gone) {
        lines += "removed reminder for event ${eventTag(old.eventId)}, which was set for ${logTime(old.fireAt, now, zone)}: ${whyRemoved(old)}"
    }
    return ReminderChanges(added, changed, gone.size, lines)
}
