package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.testing.MutableClock
import io.github.vooft.calencue.util.NoLogger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DesktopReminderNotifierTest : FunSpec({
    class Fixture {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler))
        val clock = MutableClock(Instant.parse("2026-12-29T10:00:00Z"))
        val shown = mutableListOf<String>()
        val notifier = DesktopReminderNotifier(clock, NoLogger, scope) { title, text -> shown += "$title | $text" }

        fun reminder(id: String, fireAfter: Duration, startsAfter: Duration = fireAfter + 10.minutes) =
            Reminder(id, title = id, text = "text", fireAt = clock.instant + fireAfter, eventStart = clock.instant + startsAfter)

        /** Moves the wall clock and the timers together, in small steps as real time would. */
        fun advance(duration: Duration) {
            var left = duration
            while (left > Duration.ZERO) {
                val step = minOf(left, 5.seconds)
                clock.instant += step
                scheduler.advanceTimeBy(step)
                scheduler.runCurrent()
                left -= step
            }
        }

        /** The wall clock moves while timers do not, as when the computer sleeps. */
        fun sleep(duration: Duration) {
            clock.instant += duration
        }
    }

    suspend fun fixture(block: suspend Fixture.() -> Unit) {
        val fixture = Fixture()
        try {
            fixture.block()
        } finally {
            fixture.scope.cancel()
        }
    }

    test("a reminder is shown when its time comes, once") {
        fixture {
            notifier.replaceAll(listOf(reminder("review", 30.minutes), reminder("retro", 2.hours)))
            advance(29.minutes)
            shown shouldBe emptyList()

            advance(1.minutes)
            shown shouldBe listOf("review | text")

            advance(2.hours)
            shown shouldBe listOf("review | text", "retro | text")
        }
    }

    test("a new plan replaces the old one") {
        fixture {
            notifier.replaceAll(listOf(reminder("old", 30.minutes)))
            notifier.replaceAll(listOf(reminder("new", 40.minutes)))
            advance(1.hours)
            shown shouldBe listOf("new | text")

            notifier.replaceAll(listOf(reminder("never", 30.minutes)))
            notifier.replaceAll(emptyList())
            advance(1.hours)
            shown shouldBe listOf("new | text")
        }
    }

    test("a reminder that came due while the computer slept is shown on wake-up, unless the event has started") {
        fixture {
            notifier.replaceAll(listOf(reminder("soon", 30.minutes, startsAfter = 40.minutes), reminder("later", 60.minutes, startsAfter = 3.hours)))
            sleep(65.minutes)
            advance(20.seconds)

            shown shouldBe listOf("later | text")
        }
    }

    test("a reminder that is due at the moment the plan is replaced is not lost") {
        fixture {
            notifier.replaceAll(listOf(reminder("due", 30.minutes)))
            sleep(30.minutes)
            // The new plan no longer contains it, because its time is not ahead any more.
            notifier.replaceAll(emptyList())

            shown shouldBe listOf("due | text")
        }
    }

    test("a failure to show one reminder does not stop the next") {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(StandardTestDispatcher(scheduler))
        val clock = MutableClock(Instant.parse("2026-12-29T10:00:00Z"))
        val shown = mutableListOf<String>()
        val notifier = DesktopReminderNotifier(clock, NoLogger, scope) { title, _ ->
            if (title == "broken") error("no notification service")
            shown += title
        }
        try {
            notifier.replaceAll(
                listOf(
                    Reminder("broken", "broken", "text", clock.instant + 10.minutes, clock.instant + 20.minutes),
                    Reminder("fine", "fine", "text", clock.instant + 30.minutes, clock.instant + 40.minutes),
                ),
            )
            repeat(360) {
                clock.instant += 5.seconds
                scheduler.advanceTimeBy(5.seconds)
                scheduler.runCurrent()
            }
            shown shouldBe listOf("fine")
        } finally {
            scope.cancel()
        }
    }
})
