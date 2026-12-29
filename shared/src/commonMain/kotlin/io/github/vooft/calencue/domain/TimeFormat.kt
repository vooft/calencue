package io.github.vooft.calencue.domain

import kotlinx.datetime.LocalTime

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
        val display = if (hour % 12 == 0) 12 else hour % 12
        "$display ${if (hour < 12) "AM" else "PM"}"
    }
}
