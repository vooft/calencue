package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.calendar.CalendarRepository
import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NotesState
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.util.Logger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.TimeZone

/**
 * Keeps the platform's pending notifications in step with the upcoming events that have a note.
 *
 * Covers every signed-in account, not only the active one, and only the calendars shown in the week view.
 * All work runs on [scope], which must execute one coroutine at a time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReminderScheduler(
    private val accounts: AccountManager,
    private val calendars: CalendarRepository,
    private val notes: NotesStore,
    private val settings: AppSettings,
    private val notifier: ReminderNotifier,
    private val clock: Clock,
    private val zone: TimeZone,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    val isSupported: Boolean get() = notifier.isSupported

    val limitation: String? get() = notifier.limitation

    private val _permissionDenied = MutableStateFlow(false)

    /** The user asked for reminders but the system does not let the app show notifications. */
    val permissionDenied: StateFlow<Boolean> = _permissionDenied.asStateFlow()

    /** Timed events of the coming days per account, as of the last successful refresh. */
    private val upcoming = mutableMapOf<String, List<CalendarEvent>>()
    private var refreshJob: Job? = null

    init {
        if (notifier.isSupported) {
            scope.launch {
                settings.remindersEnabled.collect { enabled ->
                    notifier.setBackgroundRefresh(enabled)
                    if (enabled) {
                        startRefresh()
                    } else {
                        refreshJob?.cancel()
                        upcoming.clear()
                        notifier.replaceAll(emptyList())
                    }
                }
            }
            scope.launch {
                // The first value is handled by the collector above.
                accounts.state
                    .map { state -> state.accounts.map { it.id to state.statusOf(it.id) } }
                    .distinctUntilChanged()
                    .drop(1)
                    .collect { if (settings.remindersEnabled.value) startRefresh() }
            }
            scope.launch {
                // Anything that changes the plan without new calendar data: a saved note, the lead time, the clock format.
                val noteIds = accounts.state
                    .map { state -> state.accounts.map { it.id } }
                    .distinctUntilChanged()
                    .flatMapLatest { ids ->
                        if (ids.isEmpty()) flowOf(emptyList()) else combine(ids.map { id -> notes.state(id).map { notedIds(it) } }) { it.toList() }
                    }
                combine(noteIds, settings.reminderLeadMinutes, settings.timeFormat) { ids, lead, format -> Triple(ids, lead, format) }
                    .distinctUntilChanged()
                    .drop(1)
                    .collect { if (settings.remindersEnabled.value) apply() }
            }
            scope.launch {
                while (isActive) {
                    delay(REFRESH_INTERVAL)
                    if (settings.remindersEnabled.value) startRefresh()
                }
            }
        }
    }

    /** Turns reminders on or off. Turning them on asks for the notification permission first. */
    fun setEnabled(enabled: Boolean) {
        scope.launch {
            if (!enabled) {
                _permissionDenied.value = false
                settings.setRemindersEnabled(false)
                return@launch
            }
            val granted = notifier.requestPermission()
            _permissionDenied.value = !granted
            settings.setRemindersEnabled(granted)
        }
    }

    /** Shows a made-up reminder shortly, so that the user can see whether notifications reach them. */
    fun sendTest() {
        scope.launch {
            if (!notifier.isSupported) return@launch
            logger.info("Reminders: sending a test reminder")
            notifier.showTest(Reminder.test(clock.now()))
        }
    }

    fun setLeadMinutes(minutes: Int) {
        scope.launch { settings.setReminderLeadMinutes(minutes) }
    }

    /** Reloads the upcoming events and notes and reschedules; returns when that is done. For background wake-ups. */
    suspend fun refreshNow() {
        if (!notifier.isSupported) return
        scope.async { if (settings.remindersEnabled.value) startRefresh() else null }.await()?.join()
    }

    private fun startRefresh(): Job {
        refreshJob?.cancel()
        return scope.launch { refresh() }.also { refreshJob = it }
    }

    private suspend fun refresh() {
        val ids = accounts.state.value.accounts.map { it.id }
        (upcoming.keys - ids.toSet()).forEach(upcoming::remove)
        val now = clock.now()
        for (accountId in ids) {
            try {
                upcoming[accountId] = loadUpcoming(accountId, now)
            } catch (e: GoogleApiException) {
                // What was scheduled from the last successful refresh stays in place.
                logger.warn("Could not refresh the reminders of an account", e)
            }
        }
        apply()
        notifier.setBackgroundRefresh(true)
    }

    private suspend fun loadUpcoming(accountId: String, now: Instant): List<CalendarEvent> = coroutineScope {
        notes.load(accountId)
        // Without notes there is nothing to remind of, and no reason to ask Google Calendar.
        val noted = notedIds(notes.state(accountId).value)
        if (noted.isEmpty()) {
            logger.info("Reminders: an account has no notes (${notes.state(accountId).value::class.simpleName})")
            return@coroutineScope emptyList()
        }

        val overrides = settings.calendarVisibility(accountId)
        val visible = calendars.calendars(accountId).filter { overrides[it.id] ?: it.visibleByDefault }
        val semaphore = Semaphore(MAX_PARALLEL_REQUESTS)
        val events = visible.map { calendar ->
            async { semaphore.withPermit { calendars.events(accountId, calendar, now, now + HORIZON) } }
        }.awaitAll().flatten()
        // Counts and minutes only: titles and note text stay out of the log.
        val starts = events.filter { it.id in noted }.distinctBy { it.id }.joinToString { event ->
            when (val time = event.time) {
                is EventTime.Timed -> "in ${(time.start - now).inWholeMinutes} min"
                is EventTime.AllDay -> "all day"
            }
        }
        logger.info(
            "Reminders: an account has ${noted.size} notes, ${visible.size} shown calendars and ${events.size} events ahead; " +
                "those with a note start: ${starts.ifEmpty { "none" }}",
        )
        events
    }

    private suspend fun apply() {
        val lead = settings.reminderLeadMinutes.value.minutes
        val format = settings.timeFormat.value
        val now = clock.now()
        val known = accounts.state.value.accounts.map { it.id }
        val reminders = known
            .flatMap { accountId ->
                planReminders(upcoming[accountId].orEmpty(), notedIds(notes.state(accountId).value), lead, now, zone, format, MAX_REMINDERS)
            }
            .distinctBy { it.eventId }
            .sortedWith(compareBy<Reminder> { it.fireAt }.thenBy { it.eventId })
            .take(MAX_REMINDERS)
        // Counts and times only: titles stay out of the log.
        val next = reminders.firstOrNull()?.let { ", the next in ${(it.fireAt - now).inWholeMinutes} min" }.orEmpty()
        logger.info("Reminders: ${reminders.size} scheduled$next")
        notifier.replaceAll(reminders)
    }

    private fun notedIds(state: NotesState): Set<String> = (state as? NotesState.Loaded)?.notes?.keys.orEmpty()

    companion object {
        /** How far ahead events are fetched. Long enough to survive days without a background refresh. */
        val HORIZON = 7.days

        /** How often reminders are refreshed while the app is running. */
        val REFRESH_INTERVAL = 15.minutes

        /** iOS keeps at most 64 pending notifications per app; the same cap is used everywhere. */
        const val MAX_REMINDERS = 48

        private const val MAX_PARALLEL_REQUESTS = 4
    }
}
