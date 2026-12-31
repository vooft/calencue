package io.github.vooft.calencue.reminders

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.AccountStatus
import io.github.vooft.calencue.calendar.CalendarRepository
import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NotesState
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.util.Logger
import kotlin.time.Clock
import kotlin.time.Duration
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
    private var lastRefreshAt: Instant? = null

    /** The plan handed to the platform last, by event id; only for telling in the log what a new plan changes. */
    private var scheduled: Map<String, Reminder> = emptyMap()

    /** Why events with a note had no reminder in the last plan; a reason is logged when it is new. */
    private var unscheduled: Map<String, NoReminder> = emptyMap()
    private var notesWithoutEvent = 0

    init {
        if (notifier.isSupported) {
            scope.launch {
                settings.remindersEnabled.collect { enabled ->
                    notifier.setBackgroundRefresh(enabled)
                    if (enabled) {
                        startRefresh("reminders are on")
                    } else {
                        refreshJob?.cancel()
                        upcoming.clear()
                        logger.info("Reminders: off, ${scheduled.size} removed")
                        scheduled = emptyMap()
                        unscheduled = emptyMap()
                        notesWithoutEvent = 0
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
                    .collect { if (settings.remindersEnabled.value) startRefresh("the signed-in accounts changed") }
            }
            scope.launch {
                // Anything that changes the plan without new calendar data: a saved note, the lead time, the clock format.
                val noteIds = accounts.state
                    .map { state -> state.accounts.map { it.id } }
                    .distinctUntilChanged()
                    .flatMapLatest { ids ->
                        if (ids.isEmpty()) flowOf(emptyList()) else combine(ids.map { id -> notes.state(id).map { notedIds(it) } }) { it.toList() }
                    }
                // The first value is the starting point: the collector at the top makes the first plan.
                var previous: PlanInputs? = null
                combine(noteIds, settings.reminderLeadMinutes, settings.timeFormat, ::PlanInputs)
                    .distinctUntilChanged()
                    .collect { inputs ->
                        val before = previous
                        previous = inputs
                        if (before != null && settings.remindersEnabled.value) replan(before, inputs)
                    }
            }
            scope.launch {
                while (isActive) {
                    delay(REFRESH_INTERVAL)
                    if (settings.remindersEnabled.value) startRefresh("${REFRESH_INTERVAL.inWholeMinutes} minutes have passed")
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
            logger.info("Reminders: asked to turn on, notifications are ${if (granted) "allowed" else "not allowed"}")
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

    /**
     * The app became visible. Notes written on another device are only found by looking, and the periodic look
     * does not run while the app is suspended, so this catches up at once.
     */
    fun onForeground() {
        scope.launch {
            if (!notifier.isSupported || !settings.remindersEnabled.value || refreshJob?.isActive == true) return@launch
            val last = lastRefreshAt
            if (last == null || clock.now() - last > STALE_AFTER) startRefresh("the app came to the foreground")
        }
    }

    /** Reloads the upcoming events and notes and reschedules; returns when that is done. For background wake-ups. */
    suspend fun refreshNow() {
        if (!notifier.isSupported) return
        scope.async { if (settings.remindersEnabled.value) startRefresh("the app was woken up in the background") else null }.await()?.join()
    }

    /** Plans again after a change that needs no new calendar data, unless a note points at an event not seen yet. */
    private suspend fun replan(before: PlanInputs, inputs: PlanInputs) {
        val added = inputs.noted.flatten().toSet() - before.noted.flatten().toSet()
        val seen = upcoming.values.flatten().mapTo(HashSet()) { it.id }
        if (added.any { it !in seen } && refreshJob?.isActive != true) {
            // The event appeared in Google Calendar after the last look; without this its reminder would wait for the next one.
            startRefresh("a note was written for an event that has not been looked up yet")
            return
        }
        val what = buildList {
            if (inputs.noted != before.noted) add("the notes changed")
            if (inputs.leadMinutes != before.leadMinutes) add("the lead time is now ${inputs.leadMinutes} min")
            if (inputs.timeFormat != before.timeFormat) add("the time format changed")
        }
        logger.info("Reminders: planning again, ${what.joinToString()}")
        apply()
    }

    private fun startRefresh(reason: String): Job {
        refreshJob?.cancel()
        return scope.launch { refresh(reason) }.also { refreshJob = it }
    }

    private suspend fun refresh(reason: String) {
        try {
            lookUpAndPlan(reason)
        } finally {
            // Also after a failure or when the time ran out: without a new request the system never wakes the app again.
            if (settings.remindersEnabled.value) notifier.setBackgroundRefresh(true)
        }
    }

    private suspend fun lookUpAndPlan(reason: String) {
        logger.info("Reminders: looking up the events of the next ${HORIZON.inWholeDays} days, $reason")
        logger.info("Reminders: the lead time is ${settings.reminderLeadMinutes.value} min")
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
        lastRefreshAt = clock.now()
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
        // The system may still hold reminders from an earlier run of the app. Until the events of every usable
        // account have been looked up once, a plan would be missing theirs and replacing would throw them away.
        val state = accounts.state.value
        val unseen = known.count { it !in upcoming && state.statusOf(it) == AccountStatus.READY }
        if (unseen > 0) {
            logger.info("Reminders: not planning yet, the events of $unseen accounts have not been looked up; what is scheduled stays")
            return
        }
        val noted = known.associateWith { notedIds(notes.state(it).value) }
        val reminders = known
            .flatMap { accountId ->
                planReminders(upcoming[accountId].orEmpty(), noted.getValue(accountId), lead, now, zone, format, MAX_REMINDERS)
            }
            .distinctBy { it.eventId }
            .sortedWith(compareBy<Reminder> { it.fireAt }.thenBy { it.eventId })
            .take(MAX_REMINDERS)
        logPlan(reminders, known, noted, now)
        scheduled = reminders.associateBy { it.eventId }
        notifier.replaceAll(reminders)
    }

    /**
     * Says what the new plan adds, changes and removes, and why an event with a note gets no reminder.
     * Tags, counts and times only: titles and note text stay out of the log.
     */
    private fun logPlan(reminders: List<Reminder>, known: List<String>, noted: Map<String, Set<String>>, now: Instant) {
        val lead = settings.reminderLeadMinutes.value.minutes
        val allNoted = noted.values.flatten().toSet()
        val notedEvents = known
            .flatMap { accountId -> upcoming[accountId].orEmpty().filter { it.id in noted.getValue(accountId) } }
            .distinctBy { it.id }
            .associateBy { it.id }

        val changes = reminderChanges(scheduled, reminders, now, zone) { old ->
            val event = notedEvents[old.eventId]
            when {
                old.fireAt <= now -> "its time has come"
                old.eventId !in allNoted -> "its event no longer has a note"
                event == null -> "its event is no longer among the upcoming events of the shown calendars"
                else -> describeNoReminder(noReminderReason(event, lead, now), event, lead, now, MAX_REMINDERS)
            }
        }
        changes.lines.forEach { logger.info("Reminders: $it") }

        logEventsWithoutReminder(reminders, notedEvents, lead, now)
        logNotesWithoutEvent(known, noted)

        val delta = if (changes.lines.isEmpty()) "no changes" else "${changes.added} new, ${changes.changed} changed, ${changes.removed} removed"
        val next = reminders.firstOrNull()?.let { ", the next in ${(it.fireAt - now).inWholeMinutes} min" }.orEmpty()
        logger.info("Reminders: ${reminders.size} scheduled ($delta)$next")
    }

    private fun logEventsWithoutReminder(
        reminders: List<Reminder>,
        notedEvents: Map<String, CalendarEvent>,
        lead: Duration,
        now: Instant,
    ) {
        val planned = reminders.mapTo(HashSet()) { it.eventId }
        val without = notedEvents.values.filterNot { it.id in planned }.associate { it.id to noReminderReason(it, lead, now) }
        for ((eventId, reason) in without) {
            // A reminder that was just removed has given its reason above.
            val alreadySaid = unscheduled[eventId] == reason || eventId in scheduled
            // Known to be too close already; that it has begun since is no news.
            val startedSince = reason == NoReminder.STARTED && eventId in unscheduled
            if (alreadySaid || startedSince) continue
            val event = notedEvents.getValue(eventId)
            val start = (event.time as? EventTime.Timed)?.start?.let { " starting ${logTime(it, now, zone)}" }.orEmpty()
            logger.info(
                "Reminders: no reminder for event ${eventTag(eventId)}$start: " +
                    describeNoReminder(reason, event, lead, now, MAX_REMINDERS),
            )
        }
        unscheduled = without
    }

    private fun logNotesWithoutEvent(known: List<String>, noted: Map<String, Set<String>>) {
        // Only for accounts whose events have been looked up; before that every note would count.
        val orphans = known.sumOf { accountId ->
            val events = upcoming[accountId] ?: return@sumOf 0
            val ids = events.mapTo(HashSet()) { it.id }
            noted.getValue(accountId).count { it !in ids }
        }
        if (orphans != notesWithoutEvent) {
            notesWithoutEvent = orphans
            logger.info(
                "Reminders: $orphans notes belong to events that are not among the upcoming events of the shown calendars " +
                    "(over, more than ${HORIZON.inWholeDays} days ahead, or in a hidden calendar)",
            )
        }
    }

    /** Everything a plan depends on apart from the calendar data. */
    private data class PlanInputs(val noted: List<Set<String>>, val leadMinutes: Int, val timeFormat: TimeFormat)

    private fun notedIds(state: NotesState): Set<String> = (state as? NotesState.Loaded)?.notes?.keys.orEmpty()

    companion object {
        /** How far ahead events are fetched. Long enough to survive days without a background refresh. */
        val HORIZON = 7.days

        /** Coming to the foreground refreshes the reminders when the last refresh is older than this. */
        val STALE_AFTER = 1.minutes

        /** How often reminders are refreshed while the app is running. */
        val REFRESH_INTERVAL = 15.minutes

        /** iOS keeps at most 64 pending notifications per app; the same cap is used everywhere. */
        const val MAX_REMINDERS = 48

        private const val MAX_PARALLEL_REQUESTS = 4
    }
}
