package io.github.vooft.calencue.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

enum class TimeFormat { H24, H12 }

private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

/** "09:05" in 24-hour form; "9:05am" or "9am" in 12-hour form. */
fun formatTime(time: LocalTime, format: TimeFormat): String = when (format) {
    TimeFormat.H24 -> "${twoDigits(time.hour)}:${twoDigits(time.minute)}"
    TimeFormat.H12 -> {
        val hour = if (time.hour % 12 == 0) 12 else time.hour % 12
        val suffix = if (time.hour < 12) "am" else "pm"
        if (time.minute == 0) "$hour$suffix" else "$hour:${twoDigits(time.minute)}$suffix"
    }
}

/** "09:00 – 10:30" or "9am – 10:30am". */
fun formatTimeRange(start: LocalTime, end: LocalTime, format: TimeFormat): String =
    "${formatTime(start, format)} – ${formatTime(end, format)}"

/** Gutter label for the hour line at [hour] (0..23): "09:00" or "9 AM". */
fun formatHourLabel(hour: Int, format: TimeFormat): String = when (format) {
    TimeFormat.H24 -> "${twoDigits(hour)}:00"
    TimeFormat.H12 -> {
        val display = if (hour % HALF_DAY_HOURS == 0) HALF_DAY_HOURS else hour % HALF_DAY_HOURS
        "$display ${if (hour < HALF_DAY_HOURS) "AM" else "PM"}"
    }
}

/** "Tuesday, 29 December". */
fun formatLongDate(date: LocalDate): String = "${WeekdayNames.full(date.dayOfWeek)}, ${date.day} ${MonthNames.full(date)}"

/** "29 Dec". */
fun formatShortDate(date: LocalDate): String = "${date.day} ${MonthNames.short(date)}"

/**
 * When an event takes place, for the event panel:
 * "Tuesday, 29 December · 10:00 – 10:30", "29 Dec, 22:00 – 30 Dec, 02:00",
 * "Wednesday, 30 December · All day" or "30 Dec – 1 Jan · All day".
 */
fun formatEventWhen(time: EventTime, zone: TimeZone, format: TimeFormat): String = when (time) {
    is EventTime.AllDay -> {
        val last = maxOf(time.start, time.endExclusive.minus(1, DateTimeUnit.DAY))
        if (last == time.start) "${formatLongDate(time.start)} · All day" else "${formatShortDate(time.start)} – ${formatShortDate(last)} · All day"
    }
    is EventTime.Timed -> {
        val start = time.start.toLocalDateTime(zone)
        val end = time.end.toLocalDateTime(zone)
        if (start.date == end.date) {
            "${formatLongDate(start.date)} · ${formatTimeRange(start.time, end.time, format)}"
        } else {
            "${formatShortDate(start.date)}, ${formatTime(start.time, format)} – ${formatShortDate(end.date)}, ${formatTime(end.time, format)}"
        }
    }
}

private const val HALF_DAY_HOURS = 12
