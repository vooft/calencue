package io.github.vooft.calencue.ui.week

import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.Week
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours

const val MINUTES_PER_DAY = 24 * 60

/** Events shorter than this are drawn, and collide, as if they lasted this long. */
const val MIN_EVENT_MINUTES = 20

/**
 * The part of a timed event that falls on one day.
 *
 * @property startMinute Minutes after local midnight, 0..1439.
 * @property endMinute Exclusive end in minutes after local midnight, at most 1440, after applying the minimum duration.
 */
data class TimedSegment(
    val event: CalendarEvent,
    val day: LocalDate,
    val startMinute: Int,
    val endMinute: Int,
    val continuesBefore: Boolean,
    val continuesAfter: Boolean,
)

/**
 * A segment placed in a day column.
 *
 * The column is divided into [laneCount] equal lanes; the segment starts in [lane] and is [laneSpan] lanes wide.
 */
data class PositionedSegment(
    val segment: TimedSegment,
    val lane: Int,
    val laneCount: Int,
    val laneSpan: Int,
)

/** A bar in the all-day area, spanning day columns [firstColumn]..[lastColumn] (inclusive) in [row]. */
data class AllDayBar(
    val event: CalendarEvent,
    val firstColumn: Int,
    val lastColumn: Int,
    val row: Int,
    val continuesBefore: Boolean,
    val continuesAfter: Boolean,
)

data class WeekLayout(
    val days: List<LocalDate>,
    val timed: Map<LocalDate, List<PositionedSegment>>,
    val allDay: List<AllDayBar>,
    val allDayRowCount: Int,
)

/**
 * Lays out [events] for [week] as seen in [zone].
 *
 * All-day events and timed events of 24 hours or more become bars in the all-day area. Other timed events are cut at
 * local midnight into per-day segments and arranged in side-by-side lanes where they overlap. The result does not
 * depend on the order of [events].
 */
fun layoutWeek(week: Week, events: List<CalendarEvent>, zone: TimeZone): WeekLayout {
    val days = week.days
    val segments = mutableListOf<TimedSegment>()
    val spans = mutableListOf<DaySpan>()

    for (event in events) {
        when (val time = event.time) {
            is EventTime.AllDay -> {
                val last = time.endExclusive.minus(1, DateTimeUnit.DAY)
                spans += DaySpan(event, time.start, if (last < time.start) time.start else last)
            }
            is EventTime.Timed -> {
                val end = if (time.end < time.start) time.start else time.end
                val startLocal = time.start.toLocalDateTime(zone)
                val endLocal = end.toLocalDateTime(zone)
                if (end - time.start >= 24.hours) {
                    spans += DaySpan(event, startLocal.date, lastOccupiedDate(startLocal, endLocal))
                } else {
                    segments += splitIntoSegments(event, startLocal, endLocal, week)
                }
            }
        }
    }

    val timed = days.associateWith { day -> positionSegments(segments.filter { it.day == day }) }
    val bars = packAllDayBars(spans, week)
    return WeekLayout(
        days = days,
        timed = timed,
        allDay = bars,
        allDayRowCount = (bars.maxOfOrNull { it.row } ?: -1) + 1,
    )
}

private class DaySpan(val event: CalendarEvent, val first: LocalDate, val last: LocalDate)

private val LocalDateTime.minuteOfDay: Int get() = hour * 60 + minute

private val LocalDateTime.isMidnight: Boolean get() = minuteOfDay == 0 && second == 0 && nanosecond == 0

/** The last date an interval touches; an interval ending exactly at midnight does not touch that day. */
private fun lastOccupiedDate(start: LocalDateTime, end: LocalDateTime): LocalDate =
    if (end.date > start.date && end.isMidnight) {
        end.date.minus(1, DateTimeUnit.DAY)
    } else {
        end.date
    }

private fun splitIntoSegments(
    event: CalendarEvent,
    start: LocalDateTime,
    end: LocalDateTime,
    week: Week,
): List<TimedSegment> {
    val firstDate = start.date
    val lastDate = lastOccupiedDate(start, end)
    val result = mutableListOf<TimedSegment>()
    var day = firstDate
    while (day <= lastDate) {
        if (day in week) {
            val rawStart = if (day == firstDate) start.minuteOfDay else 0
            val rawEnd = when {
                day < end.date -> MINUTES_PER_DAY
                else -> end.minuteOfDay
            }
            // Guard against zero-length events and wall-clock inversions on daylight-saving days.
            val boundedEnd = maxOf(rawEnd, rawStart)
            val startMinute = minOf(rawStart, MINUTES_PER_DAY - MIN_EVENT_MINUTES)
            val endMinute = minOf(MINUTES_PER_DAY, maxOf(boundedEnd, startMinute + MIN_EVENT_MINUTES))
            result += TimedSegment(
                event = event,
                day = day,
                startMinute = startMinute,
                endMinute = endMinute,
                continuesBefore = day > firstDate,
                continuesAfter = day < lastDate,
            )
        }
        day = day.plus(1, DateTimeUnit.DAY)
    }
    return result
}

private val segmentOrder: Comparator<TimedSegment> =
    compareBy<TimedSegment> { it.startMinute }
        .thenByDescending { it.endMinute }
        .thenBy { it.event.id }
        .thenBy { it.event.calendarId }

private fun TimedSegment.overlaps(other: TimedSegment): Boolean =
    startMinute < other.endMinute && other.startMinute < endMinute

private fun positionSegments(daySegments: List<TimedSegment>): List<PositionedSegment> {
    val result = mutableListOf<PositionedSegment>()
    val cluster = mutableListOf<TimedSegment>()
    var clusterEnd = 0
    for (segment in daySegments.sortedWith(segmentOrder)) {
        if (cluster.isNotEmpty() && segment.startMinute >= clusterEnd) {
            result += positionCluster(cluster)
            cluster.clear()
            clusterEnd = 0
        }
        cluster += segment
        clusterEnd = maxOf(clusterEnd, segment.endMinute)
    }
    if (cluster.isNotEmpty()) result += positionCluster(cluster)
    return result
}

/** [cluster] is sorted by [segmentOrder] and its segments overlap transitively. */
private fun positionCluster(cluster: List<TimedSegment>): List<PositionedSegment> {
    val lanes = mutableListOf<MutableList<TimedSegment>>()
    val laneOf = mutableListOf<Int>()
    for (segment in cluster) {
        var lane = lanes.indexOfFirst { it.last().endMinute <= segment.startMinute }
        if (lane == -1) {
            lanes += mutableListOf<TimedSegment>()
            lane = lanes.lastIndex
        }
        lanes[lane] += segment
        laneOf += lane
    }
    return cluster.mapIndexed { index, segment ->
        val lane = laneOf[index]
        var span = 1
        while (lane + span < lanes.size && lanes[lane + span].none { it.overlaps(segment) }) span++
        PositionedSegment(segment, lane = lane, laneCount = lanes.size, laneSpan = span)
    }
}

private fun packAllDayBars(spans: List<DaySpan>, week: Week): List<AllDayBar> {
    class Clipped(val span: DaySpan, val firstColumn: Int, val lastColumn: Int)

    val first = week.firstDay
    val last = week.lastDay
    val clipped = spans
        .filter { it.first <= last && it.last >= first }
        .map { span ->
            val from = if (span.first < first) first else span.first
            val to = if (span.last > last) last else span.last
            Clipped(span, (from.toEpochDays() - first.toEpochDays()).toInt(), (to.toEpochDays() - first.toEpochDays()).toInt())
        }
        .sortedWith(
            compareBy<Clipped> { it.firstColumn }
                .thenByDescending { it.lastColumn }
                .thenBy { it.span.event.id }
                .thenBy { it.span.event.calendarId },
        )

    val rowLastColumn = mutableListOf<Int>()
    return clipped.map { bar ->
        var row = rowLastColumn.indexOfFirst { it < bar.firstColumn }
        if (row == -1) {
            rowLastColumn += bar.lastColumn
            row = rowLastColumn.lastIndex
        } else {
            rowLastColumn[row] = bar.lastColumn
        }
        AllDayBar(
            event = bar.span.event,
            firstColumn = bar.firstColumn,
            lastColumn = bar.lastColumn,
            row = row,
            continuesBefore = bar.span.first < first,
            continuesAfter = bar.span.last > last,
        )
    }
}
