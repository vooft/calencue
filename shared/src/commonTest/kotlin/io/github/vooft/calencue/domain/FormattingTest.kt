package io.github.vooft.calencue.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalTime

class FormattingTest : FunSpec({
    test("event times for the panel") {
        val zone = kotlinx.datetime.TimeZone.UTC
        fun timed(start: String, end: String) = EventTime.Timed(kotlin.time.Instant.parse(start), kotlin.time.Instant.parse(end))
        fun allDay(start: String, end: String) = EventTime.AllDay(kotlinx.datetime.LocalDate.parse(start), kotlinx.datetime.LocalDate.parse(end))

        formatEventWhen(timed("2026-12-29T10:00:00Z", "2026-12-29T10:30:00Z"), zone, TimeFormat.H24) shouldBe
            "Tuesday, 29 December · 10:00 – 10:30"
        formatEventWhen(timed("2026-12-29T09:00:00Z", "2026-12-29T13:15:00Z"), zone, TimeFormat.H12) shouldBe
            "Tuesday, 29 December · 9am – 1:15pm"
        formatEventWhen(timed("2026-12-29T22:00:00Z", "2026-12-30T02:00:00Z"), zone, TimeFormat.H24) shouldBe
            "29 Dec, 22:00 – 30 Dec, 02:00"
        formatEventWhen(allDay("2026-12-30", "2026-12-31"), zone, TimeFormat.H24) shouldBe "Wednesday, 30 December · All day"
        formatEventWhen(allDay("2026-12-30", "2027-01-02"), zone, TimeFormat.H24) shouldBe "30 Dec – 1 Jan · All day"
        formatEventWhen(allDay("2026-12-30", "2026-12-30"), zone, TimeFormat.H24) shouldBe "Wednesday, 30 December · All day"
    }

    test("hex colours are parsed to opaque ARGB") {
        parseHexColor("#1a73e8") shouldBe 0xFF1A73E8
        parseHexColor("FFFFFF") shouldBe 0xFFFFFFFF
        parseHexColor("#fff") shouldBe null
        parseHexColor("#zzzzzz") shouldBe null
        parseHexColor(null) shouldBe null
    }

    test("text colour follows the background luminance") {
        prefersDarkText(0xFFFFFFFF) shouldBe true
        prefersDarkText(0xFFF6BF26) shouldBe true
        prefersDarkText(0xFF000000) shouldBe false
        prefersDarkText(0xFF3F51B5) shouldBe false
        prefersDarkText(0xFF039BE5) shouldBe false
    }

    test("24-hour times") {
        formatTime(LocalTime(0, 0), TimeFormat.H24) shouldBe "00:00"
        formatTime(LocalTime(9, 5), TimeFormat.H24) shouldBe "09:05"
        formatTime(LocalTime(12, 0), TimeFormat.H24) shouldBe "12:00"
        formatTimeRange(LocalTime(9, 0), LocalTime(10, 30), TimeFormat.H24) shouldBe "09:00 – 10:30"
        formatHourLabel(9, TimeFormat.H24) shouldBe "09:00"
    }

    test("12-hour times") {
        formatTime(LocalTime(0, 0), TimeFormat.H12) shouldBe "12am"
        formatTime(LocalTime(9, 5), TimeFormat.H12) shouldBe "9:05am"
        formatTime(LocalTime(12, 0), TimeFormat.H12) shouldBe "12pm"
        formatTime(LocalTime(23, 30), TimeFormat.H12) shouldBe "11:30pm"
        formatTimeRange(LocalTime(9, 0), LocalTime(13, 15), TimeFormat.H12) shouldBe "9am – 1:15pm"
        formatHourLabel(0, TimeFormat.H12) shouldBe "12 AM"
        formatHourLabel(13, TimeFormat.H12) shouldBe "1 PM"
    }
})
