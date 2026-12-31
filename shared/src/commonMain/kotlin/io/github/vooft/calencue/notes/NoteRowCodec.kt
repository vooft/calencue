package io.github.vooft.calencue.notes

import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.Note
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Converts between notes and rows of the notes sheet. See docs/architecture.md, "Notes Storage". */
object NoteRowCodec {
    const val SHEET_TITLE = "Notes"
    val HEADER: List<String> = listOf("Event start", "Event title", "Note", "Updated at", "Event ID", "Calendar ID")

    const val COLUMN_NOTE = 2
    const val COLUMN_UPDATED_AT = 3
    const val COLUMN_EVENT_ID = 4

    const val ALL_ROWS_RANGE = "$SHEET_TITLE!A1:F"

    /** The first row of the first tab, whatever the tab is called. */
    const val FIRST_TAB_HEADER_RANGE = "A1:F1"
    const val EVENT_ID_RANGE = "$SHEET_TITLE!E2:E"
    const val APPEND_RANGE = "$SHEET_TITLE!A:F"

    /** Sheet row number of the first data row; row 1 is the header. */
    const val FIRST_DATA_ROW = 2

    fun rowRange(rowNumber: Int): String = "$SHEET_TITLE!A$rowNumber:F$rowNumber"

    fun isHeader(row: List<String>): Boolean =
        HEADER.indices.all { index -> row.getOrElse(index) { "" }.trim().equals(HEADER[index], ignoreCase = true) }

    fun encode(event: CalendarEvent, text: String, updatedAt: Instant, zone: TimeZone): List<String> = listOf(
        formatEventStart(event.time, zone),
        event.title,
        text,
        Instant.fromEpochSeconds(updatedAt.epochSeconds).toString(),
        event.id,
        event.calendarId,
    )

    /** The note in [row], or `null` if the row has no event id or no note text. */
    fun decode(row: List<String>): Note? {
        val eventId = row.getOrElse(COLUMN_EVENT_ID) { "" }.trim()
        val text = row.getOrElse(COLUMN_NOTE) { "" }
        if (eventId.isEmpty() || text.isBlank()) return null
        return Note(eventId, text, parseInstant(row.getOrElse(COLUMN_UPDATED_AT) { "" }))
    }

    /** ISO date-time with offset for timed events, ISO date for all-day events. */
    fun formatEventStart(time: EventTime, zone: TimeZone): String = when (time) {
        is EventTime.AllDay -> time.start.toString()
        is EventTime.Timed -> {
            val local = time.start.toLocalDateTime(zone)
            val clock = listOf(local.hour, local.minute, local.second).joinToString(":") { it.toString().padStart(2, '0') }
            // The offset is the difference between the local wall-clock reading and the instant itself.
            val offsetSeconds = (local.toInstant(UtcOffset.ZERO) - time.start).inWholeSeconds.toInt()
            "${local.date}T$clock${UtcOffset(seconds = offsetSeconds)}"
        }
    }

    private fun parseInstant(value: String): Instant? = try {
        value.trim().takeIf { it.isNotEmpty() }?.let(Instant::parse)
    } catch (_: IllegalArgumentException) {
        null
    }
}
