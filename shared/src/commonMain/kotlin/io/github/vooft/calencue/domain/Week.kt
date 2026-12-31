package io.github.vooft.calencue.domain

import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** Seven consecutive days starting at [firstDay]. */
data class Week(val firstDay: LocalDate) {
    val days: List<LocalDate> get() = List(DAYS) { firstDay.plus(it, DateTimeUnit.DAY) }

    val lastDay: LocalDate get() = firstDay.plus(DAYS - 1, DateTimeUnit.DAY)

    fun next(): Week = Week(firstDay.plus(DAYS, DateTimeUnit.DAY))

    fun previous(): Week = Week(firstDay.minus(DAYS, DateTimeUnit.DAY))

    operator fun contains(date: LocalDate): Boolean = date >= firstDay && date <= lastDay

    /** Local midnight of the first day up to local midnight seven days later, in [zone]. */
    fun instantRange(zone: TimeZone): Pair<Instant, Instant> =
        firstDay.atStartOfDayIn(zone) to firstDay.plus(DAYS, DateTimeUnit.DAY).atStartOfDayIn(zone)

    /** Top bar title: "December 2026", "Nov – Dec 2026" or "Dec 2026 – Jan 2027". */
    fun title(): String {
        val first = firstDay
        val last = lastDay
        return when {
            first.year != last.year ->
                "${MonthNames.short(first)} ${first.year} – ${MonthNames.short(last)} ${last.year}"
            first.month != last.month ->
                "${MonthNames.short(first)} – ${MonthNames.short(last)} ${last.year}"
            else -> "${MonthNames.full(first)} ${first.year}"
        }
    }

    companion object {
        const val DAYS = 7

        /** The week containing [date] when weeks start on [weekStart]. */
        fun containing(date: LocalDate, weekStart: DayOfWeek): Week {
            val offset = (date.dayOfWeek.isoDayNumber - weekStart.isoDayNumber + DAYS) % DAYS
            return Week(date.minus(offset, DateTimeUnit.DAY))
        }
    }
}

/** English month names; localisation is out of scope for v1. */
object MonthNames {
    private const val SHORT_LENGTH = 3

    private val FULL = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )

    fun full(date: LocalDate): String = FULL[date.month.ordinal]

    fun short(date: LocalDate): String = FULL[date.month.ordinal].take(SHORT_LENGTH)
}

/** English weekday names; localisation is out of scope for v1. */
object WeekdayNames {
    private val SHORT = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
    private val FULL = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    fun short(day: DayOfWeek): String = SHORT[day.isoDayNumber - 1]

    fun full(day: DayOfWeek): String = FULL[day.isoDayNumber - 1]
}
