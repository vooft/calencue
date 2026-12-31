package io.github.vooft.calencue.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.Duration.Companion.hours

class WeekTest : FunSpec({
    // 2026-12-29 is a Tuesday.
    val tuesday = LocalDate(2026, 12, 29)

    test("week containing a date honours the first day of the week") {
        Week.containing(tuesday, DayOfWeek.MONDAY).firstDay shouldBe LocalDate(2026, 12, 28)
        Week.containing(tuesday, DayOfWeek.SUNDAY).firstDay shouldBe LocalDate(2026, 12, 27)
        Week.containing(tuesday, DayOfWeek.SATURDAY).firstDay shouldBe LocalDate(2026, 12, 26)
    }

    test("a date on the first day of the week starts its own week") {
        Week.containing(LocalDate(2026, 12, 28), DayOfWeek.MONDAY).firstDay shouldBe LocalDate(2026, 12, 28)
        Week.containing(LocalDate(2026, 12, 27), DayOfWeek.MONDAY).firstDay shouldBe LocalDate(2026, 12, 21)
    }

    test("days, next and previous") {
        val week = Week(LocalDate(2026, 12, 28))
        week.days.size shouldBe 7
        week.days.first() shouldBe LocalDate(2026, 12, 28)
        week.lastDay shouldBe LocalDate(2027, 1, 3)
        week.next().firstDay shouldBe LocalDate(2027, 1, 4)
        week.previous().firstDay shouldBe LocalDate(2026, 12, 21)
        (LocalDate(2027, 1, 3) in week) shouldBe true
        (LocalDate(2027, 1, 4) in week) shouldBe false
    }

    test("title within one month, across months and across years") {
        Week(LocalDate(2026, 12, 14)).title() shouldBe "December 2026"
        Week(LocalDate(2026, 11, 30)).title() shouldBe "Nov – Dec 2026"
        Week(LocalDate(2026, 12, 28)).title() shouldBe "Dec 2026 – Jan 2027"
    }

    test("instant range is seven local days") {
        // Named zones are not available on every target, so daylight-saving weeks are not covered here.
        val range = Week(LocalDate(2026, 12, 14)).instantRange(TimeZone.UTC)
        (range.second - range.first) shouldBe (7 * 24).hours
        range.first.toString() shouldBe "2026-12-14T00:00:00Z"
    }
})
