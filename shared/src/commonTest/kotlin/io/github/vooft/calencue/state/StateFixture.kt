package io.github.vooft.calencue.state

import com.russhwolf.settings.MapSettings
import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.FakeAuthenticator
import io.github.vooft.calencue.auth.SignInResult
import io.github.vooft.calencue.calendar.CalendarRepository
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.refresh.RefreshCoordinator
import io.github.vooft.calencue.reminders.FakeReminderNotifier
import io.github.vooft.calencue.reminders.ReminderScheduler
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.testing.FakeCalendarApi
import io.github.vooft.calencue.testing.FakeDriveApi
import io.github.vooft.calencue.testing.FakeSheetsApi
import io.github.vooft.calencue.testing.MutableClock
import io.github.vooft.calencue.testing.RecordingLogger
import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.util.NoLogger
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.datetime.TimeZone

/** The whole state layer over in-memory fakes, driven by a virtual-time scheduler. */
class StateFixture(
    now: Instant = Instant.parse("2026-12-29T10:20:00Z"),
    val scheduler: TestCoroutineScheduler = TestCoroutineScheduler(),
    dispatcher: CoroutineDispatcher = StandardTestDispatcher(scheduler),
    val storage: MapSettings = MapSettings(),
    val notifier: FakeReminderNotifier = FakeReminderNotifier(),
) {
    val zone = TimeZone.UTC
    val scope = CoroutineScope(dispatcher)
    val clock = MutableClock(now)
    val calendarApi = FakeCalendarApi()
    val sheets = FakeSheetsApi()
    val drive = FakeDriveApi(sheets)
    val authenticator = FakeAuthenticator()
    val settings = AppSettings(storage, AppJson)
    val accounts = AccountManager(authenticator, settings)
    val notes = NotesStore(drive, sheets, clock, zone)

    /** What the reminder scheduler logged. */
    val log = RecordingLogger()
    val coordinator = RefreshCoordinator(accounts, CalendarRepository(calendarApi), notes, settings, clock, zone, scope, NoLogger)
    val reminders = ReminderScheduler(accounts, CalendarRepository(calendarApi), notes, settings, notifier, clock, zone, scope, log)
    val weekViewModel = WeekViewModel(coordinator, settings, accounts, notes, clock, zone, scope)
    val panel = EventPanelViewModel(notes, accounts, clock, scope, NoLogger)
    val accountsViewModel = AccountsViewModel(accounts, scope)
    val templateViewModel = NoteTemplateViewModel(notes, accounts, scope, NoLogger)

    suspend fun signIn(account: Account = TestAccount) {
        authenticator.nextSignIn = SignInResult.Success(account)
        accounts.addAccount()
        run()
    }

    fun run() = scheduler.runCurrent()

    /** Moves both virtual time and the wall clock. */
    fun advance(duration: Duration) {
        clock.instant += duration
        scheduler.advanceTimeBy(duration)
        scheduler.runCurrent()
    }

    fun close() = scope.cancel()
}

suspend fun stateFixture(block: suspend StateFixture.() -> Unit) {
    val fixture = StateFixture()
    try {
        fixture.block()
    } finally {
        fixture.close()
    }
}
