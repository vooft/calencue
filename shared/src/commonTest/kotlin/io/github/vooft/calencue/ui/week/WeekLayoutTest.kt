package io.github.vooft.calencue.ui.week

import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.Week
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn

class WeekLayoutTest : FunSpec({
    val zone = TimeZone.UTC
    val week = Week(LocalDate(2026, 12, 28))
    val monday = LocalDate(2026, 12, 28)
    val tuesday = LocalDate(2026, 12, 29)

    fun at(date: LocalDate, hour: Int, minute: Int = 0) = date.atStartOfDayIn(zone) + hour.hours + minute.minutes

    fun timed(id: String, startDate: LocalDate, startHour: Int, startMinute: Int, endDate: LocalDate, endHour: Int, endMinute: Int) =
        CalendarEvent(
            id = id,
            calendarId = "cal",
            title = id,
            time = EventTime.Timed(at(startDate, startHour, startMinute), at(endDate, endHour, endMinute)),
            color = 0xFF039BE5,
        )

    fun onMonday(id: String, start: String, end: String): CalendarEvent {
        val (sh, sm) = start.split(":").map { it.toInt() }
        val (eh, em) = end.split(":").map { it.toInt() }
        return timed(id, monday, sh, sm, monday, eh, em)
    }

    fun allDay(id: String, start: LocalDate, endExclusive: LocalDate) =
        CalendarEvent(id = id, calendarId = "cal", title = id, time = EventTime.AllDay(start, endExclusive), color = 0xFF039BE5)

    /** id -> "lane/laneCount/laneSpan" for Monday. */
    fun mondayLanes(vararg events: CalendarEvent): Map<String, String> =
        layoutWeek(week, events.toList(), zone).timed.getValue(monday)
            .associate { it.segment.event.id to "${it.lane}/${it.laneCount}/${it.laneSpan}" }

    test("a single event fills the column") {
        mondayLanes(onMonday("a", "09:00", "10:00")) shouldBe mapOf("a" to "0/1/1")
    }

    test("back-to-back events do not overlap") {
        mondayLanes(onMonday("a", "09:00", "10:00"), onMonday("b", "10:00", "11:00")) shouldBe
            mapOf("a" to "0/1/1", "b" to "0/1/1")
    }

    test("two overlapping events share the column") {
        mondayLanes(onMonday("a", "09:00", "10:00"), onMonday("b", "09:30", "10:30")) shouldBe
            mapOf("a" to "0/2/1", "b" to "1/2/1")
    }

    test("a chain where the first and last do not overlap reuses the first lane") {
        mondayLanes(
            onMonday("a", "09:00", "10:00"),
            onMonday("b", "09:30", "10:30"),
            onMonday("c", "10:00", "11:00"),
        ) shouldBe mapOf("a" to "0/2/1", "b" to "1/2/1", "c" to "0/2/1")
    }

    test("short events nested in a long one") {
        mondayLanes(
            onMonday("long", "09:00", "12:00"),
            onMonday("x", "09:00", "09:30"),
            onMonday("y", "10:00", "10:30"),
            onMonday("z", "11:00", "11:30"),
        ) shouldBe mapOf("long" to "0/2/1", "x" to "1/2/1", "y" to "1/2/1", "z" to "1/2/1")
    }

    test("an event expands into free lanes to its right") {
        // a and b and c overlap pairwise at 09:00 (three lanes); d overlaps only a.
        mondayLanes(
            onMonday("a", "09:00", "12:00"),
            onMonday("b", "09:00", "10:00"),
            onMonday("c", "09:00", "09:30"),
            onMonday("d", "10:30", "11:30"),
        ) shouldBe mapOf("a" to "0/3/1", "b" to "1/3/1", "c" to "2/3/1", "d" to "1/3/2")
    }

    test("the minimum duration makes close short events collide") {
        mondayLanes(onMonday("a", "09:00", "09:05"), onMonday("b", "09:10", "09:40")) shouldBe
            mapOf("a" to "0/2/1", "b" to "1/2/1")
        val segment = layoutWeek(week, listOf(onMonday("a", "09:00", "09:05")), zone).timed.getValue(monday).single().segment
        segment.startMinute shouldBe 9 * 60
        segment.endMinute shouldBe 9 * 60 + MIN_EVENT_MINUTES
    }

    test("a zero-length event gets the minimum duration") {
        val segment = layoutWeek(week, listOf(onMonday("a", "15:00", "15:00")), zone).timed.getValue(monday).single().segment
        (segment.endMinute - segment.startMinute) shouldBe MIN_EVENT_MINUTES
    }

    test("a short event just before midnight stays inside its day") {
        val segment = layoutWeek(week, listOf(onMonday("a", "23:55", "23:58")), zone).timed.getValue(monday).single().segment
        segment.startMinute shouldBe MINUTES_PER_DAY - MIN_EVENT_MINUTES
        segment.endMinute shouldBe MINUTES_PER_DAY
    }

    test("an event crossing midnight is split into two segments") {
        val layout = layoutWeek(week, listOf(timed("a", monday, 23, 0, tuesday, 1, 0)), zone)
        val first = layout.timed.getValue(monday).single().segment
        val second = layout.timed.getValue(tuesday).single().segment
        first.startMinute shouldBe 23 * 60
        first.endMinute shouldBe MINUTES_PER_DAY
        first.continuesBefore shouldBe false
        first.continuesAfter shouldBe true
        second.startMinute shouldBe 0
        second.endMinute shouldBe 60
        second.continuesBefore shouldBe true
        second.continuesAfter shouldBe false
    }

    test("an event ending exactly at midnight stays on one day") {
        val layout = layoutWeek(week, listOf(timed("a", monday, 22, 0, tuesday, 0, 0)), zone)
        val segment = layout.timed.getValue(monday).single().segment
        segment.endMinute shouldBe MINUTES_PER_DAY
        segment.continuesAfter shouldBe false
        layout.timed.getValue(tuesday).shouldBeEmpty()
    }

    test("an event starting before the week only shows its part inside the week") {
        val sunday = LocalDate(2026, 12, 27)
        val layout = layoutWeek(week, listOf(timed("a", sunday, 23, 0, monday, 2, 0)), zone)
        val segment = layout.timed.getValue(monday).single().segment
        segment.startMinute shouldBe 0
        segment.endMinute shouldBe 120
        segment.continuesBefore shouldBe true
    }

    test("a timed event of 24 hours or more goes to the all-day area") {
        val layout = layoutWeek(week, listOf(timed("a", monday, 10, 0, tuesday, 16, 0)), zone)
        layout.timed.values.flatten().shouldBeEmpty()
        val bar = layout.allDay.single()
        bar.firstColumn shouldBe 0
        bar.lastColumn shouldBe 1
    }

    test("all-day events are clipped to the week and flagged when they continue") {
        val layout = layoutWeek(
            week,
            listOf(
                allDay("single", tuesday, LocalDate(2026, 12, 30)),
                allDay("before", LocalDate(2026, 12, 25), LocalDate(2026, 12, 29)),
                allDay("after", LocalDate(2027, 1, 2), LocalDate(2027, 1, 10)),
                allDay("outside", LocalDate(2026, 12, 20), LocalDate(2026, 12, 28)),
            ),
            zone,
        )
        val bars = layout.allDay.associateBy { it.event.id }
        bars.keys shouldBe setOf("single", "before", "after")
        bars.getValue("single").let { (it.firstColumn to it.lastColumn) shouldBe (1 to 1) }
        bars.getValue("before").let {
            (it.firstColumn to it.lastColumn) shouldBe (0 to 0)
            it.continuesBefore shouldBe true
            it.continuesAfter shouldBe false
        }
        bars.getValue("after").let {
            (it.firstColumn to it.lastColumn) shouldBe (5 to 6)
            it.continuesBefore shouldBe false
            it.continuesAfter shouldBe true
        }
    }

    test("all-day bars are packed into rows") {
        val layout = layoutWeek(
            week,
            listOf(
                allDay("a", monday, LocalDate(2026, 12, 31)),
                allDay("b", monday, LocalDate(2026, 12, 30)),
                allDay("c", tuesday, LocalDate(2026, 12, 30)),
                allDay("d", LocalDate(2026, 12, 31), LocalDate(2027, 1, 1)),
            ),
            zone,
        )
        layout.allDay.associate { it.event.id to it.row } shouldBe mapOf("a" to 0, "b" to 1, "c" to 2, "d" to 0)
        layout.allDayRowCount shouldBe 3
    }

    test("an empty week has no rows") {
        val layout = layoutWeek(week, emptyList(), zone)
        layout.allDayRowCount shouldBe 0
        layout.days shouldBe week.days
        layout.timed.keys shouldBe week.days.toSet()
    }

    test("the result does not depend on input order") {
        val events = listOf(
            onMonday("a", "09:00", "12:00"),
            onMonday("b", "09:00", "10:00"),
            onMonday("c", "09:00", "09:30"),
            onMonday("d", "10:30", "11:30"),
            allDay("e", monday, LocalDate(2026, 12, 31)),
            allDay("f", monday, LocalDate(2026, 12, 30)),
        )
        val expected = layoutWeek(week, events, zone)
        layoutWeek(week, events.reversed(), zone) shouldBe expected.copy(
            timed = expected.timed,
            allDay = expected.allDay,
        )
    }
})
