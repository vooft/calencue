package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import io.github.vooft.calencue.domain.FakeData
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.ui.theme.CalenCueTheme
import io.github.vooft.calencue.ui.week.WeekView
import io.github.vooft.calencue.ui.week.layoutWeek
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeGreaterThan
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn

/** Renders the week view with sample data; the images are for visual review, the assertions only guard rendering. */
class WeekViewScreenshotTest : FunSpec({
    val zone = TimeZone.UTC
    val week = Week(LocalDate(2026, 12, 28))
    val now = LocalDate(2026, 12, 29).atStartOfDayIn(zone) + 10.hours + 20.minutes
    val events = FakeData.events(week, zone)
    val layout = layoutWeek(week, events, zone)

    fun render(name: String, width: Int, height: Int, dark: Boolean, timeFormat: TimeFormat) =
        renderScreenshot(name, width, height) {
            CalenCueTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        TopBar(
                            title = week.title(),
                            isLoading = false,
                            onMenu = {},
                            onToday = {},
                            onPrevious = {},
                            onNext = {},
                            onRefresh = {},
                        )
                        WeekView(
                            layout = layout,
                            now = now,
                            zone = zone,
                            timeFormat = timeFormat,
                            notedEventIds = FakeData.notedEventIds,
                            selectedEvent = events.first { it.id == "review" },
                            onEventClick = {},
                            onBackgroundClick = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

    test("week view renders on a wide light screen") {
        render("week-wide-light", 1280, 860, dark = false, timeFormat = TimeFormat.H24).length() shouldBeGreaterThan 10_000
    }

    test("week view renders on a wide dark screen") {
        render("week-wide-dark", 1280, 860, dark = true, timeFormat = TimeFormat.H12).length() shouldBeGreaterThan 10_000
    }

    test("week view renders on a phone-sized screen") {
        render("week-compact-light", 390, 800, dark = false, timeFormat = TimeFormat.H24).length() shouldBeGreaterThan 10_000
    }
})
