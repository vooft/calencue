package io.github.vooft.calencue.refresh

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.AccountStatus
import io.github.vooft.calencue.calendar.CalendarRepository
import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.CalendarInfo
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * What the week view shows.
 *
 * @property events Events of the visible calendars only.
 * @property failedCalendarIds Visible calendars whose events could not be loaded; older events may still be shown.
 */
data class WeekData(
    val week: Week,
    val calendars: List<CalendarInfo>,
    val visibleCalendarIds: Set<String>,
    val events: List<CalendarEvent>,
    val failedCalendarIds: Set<String>,
    val loadedAt: Instant?,
)

sealed interface LoadState {
    data object Idle : LoadState

    /** Nothing to show yet. */
    data object Loading : LoadState

    /** Showing older data while newer data is fetched. */
    data object Refreshing : LoadState

    data object Offline : LoadState

    /** The active account has to sign in again. */
    data object NeedsSignIn : LoadState

    data class Error(val message: String) : LoadState
}

/**
 * Owns the calendar data of the active account for the week on screen and keeps it fresh.
 *
 * All work runs on [scope], which must execute one coroutine at a time; the public functions only enqueue work on it.
 */
class RefreshCoordinator(
    private val accounts: AccountManager,
    private val calendars: CalendarRepository,
    private val notes: NotesStore,
    private val settings: AppSettings,
    private val clock: Clock,
    private val zone: TimeZone,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private class Snapshot(
        val calendars: List<CalendarInfo>,
        val events: Map<String, List<CalendarEvent>>,
        val failed: Set<String>,
        val loadedAt: Instant?,
    )

    private val _weekData = MutableStateFlow<WeekData?>(null)
    val weekData: StateFlow<WeekData?> = _weekData.asStateFlow()

    private val _loadState = MutableStateFlow<LoadState>(LoadState.Idle)
    val loadState: StateFlow<LoadState> = _loadState.asStateFlow()

    private val _notesLoadFailed = MutableStateFlow(false)

    /** The last attempt to read the notes spreadsheet failed; note indicators may be missing or out of date. */
    val notesLoadFailed: StateFlow<Boolean> = _notesLoadFailed.asStateFlow()

    private var accountId: String? = null
    private var knownAccountIds: Set<String> = emptySet()
    private var week: Week? = null
    private val cache = mutableMapOf<Week, Snapshot>()
    private var loadJob: Job? = null
    private val calendarJobs = mutableMapOf<String, Job>()
    private var tickerJob: Job? = null
    private var lastLoadAt: Instant? = null

    init {
        scope.launch {
            accounts.state
                .map { state -> Triple(state.activeAccountId, state.activeAccountId?.let(state::statusOf), state.accounts.map { it.id }.toSet()) }
                .distinctUntilChanged()
                .collect { (activeId, status, ids) -> onAccounts(activeId, status, ids) }
        }
        scope.launch { startTicker() }
    }

    /** Makes [week] the one on screen and loads it. A week seen earlier in this session is shown at once. */
    fun showWeek(week: Week) {
        scope.launch {
            if (this@RefreshCoordinator.week == week) return@launch
            this@RefreshCoordinator.week = week
            startLoad()
        }
    }

    /** Reloads the week on screen. */
    fun refresh() {
        scope.launch { startLoad() }
    }

    /** Remembers the choice for the active account. Showing a calendar fetches its events; hiding one does not. */
    fun setCalendarVisible(calendarId: String, visible: Boolean) {
        scope.launch {
            val accountId = accountId ?: return@launch
            settings.setCalendarVisibility(accountId, settings.calendarVisibility(accountId) + (calendarId to visible))
            publish()
            if (!visible) return@launch
            val week = week ?: return@launch
            val snapshot = cache[week] ?: return@launch
            when {
                // The running load decided what to fetch before this change.
                loadJob?.isActive == true -> startLoad()
                calendarId !in snapshot.events || calendarId in snapshot.failed -> loadCalendar(accountId, week, calendarId)
            }
        }
    }

    /** The app became visible: resume periodic refreshes and catch up if the data is old. */
    fun onForeground() {
        scope.launch {
            startTicker()
            val last = lastLoadAt
            if (last == null || clock.now() - last > STALE_AFTER) startLoad()
        }
    }

    /** The app is no longer visible: stop periodic refreshes. */
    fun onBackground() {
        scope.launch {
            tickerJob?.cancel()
            tickerJob = null
        }
    }

    private fun onAccounts(activeId: String?, status: AccountStatus?, ids: Set<String>) {
        (knownAccountIds - ids).forEach(notes::forget)
        knownAccountIds = ids
        if (activeId != accountId) {
            cancelWork()
            cache.clear()
            accountId = activeId
            lastLoadAt = null
            _weekData.value = null
            _notesLoadFailed.value = false
            _loadState.value = LoadState.Idle
            startLoad()
        } else if (status == AccountStatus.READY && _loadState.value == LoadState.NeedsSignIn) {
            // The account was re-authorised.
            startLoad()
        }
    }

    private fun startTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                delay(REFRESH_INTERVAL)
                startLoad()
            }
        }
    }

    private fun cancelWork() {
        loadJob?.cancel()
        loadJob = null
        calendarJobs.values.forEach { it.cancel() }
        calendarJobs.clear()
    }

    private fun startLoad() {
        val accountId = accountId ?: return
        val week = week ?: return
        cancelWork()
        publish()
        _loadState.value = if (cache[week] != null) LoadState.Refreshing else LoadState.Loading
        loadJob = scope.launch { load(accountId, week) }
    }

    private suspend fun load(accountId: String, week: Week) = coroutineScope {
        launch { loadNotes(accountId) }

        val list = try {
            calendars.calendars(accountId)
        } catch (e: GoogleApiException) {
            logger.warn("Could not load the calendar list", e)
            _loadState.value = stateFor(e)
            return@coroutineScope
        }

        val previous = cache[week]
        val visible = list.filter { it.id in visibleIds(accountId, list) }
        val semaphore = Semaphore(MAX_PARALLEL_REQUESTS)
        val results = visible.map { calendar ->
            async {
                semaphore.withPermit {
                    try {
                        calendar.id to Result.success(calendars.events(accountId, calendar, week, zone))
                    } catch (e: GoogleApiException) {
                        logger.warn("Could not load the events of a calendar", e)
                        calendar.id to Result.failure(e)
                    }
                }
            }
        }.awaitAll()

        val events = mutableMapOf<String, List<CalendarEvent>>()
        val failures = mutableMapOf<String, Throwable>()
        results.forEach { (calendarId, result) ->
            result.fold(
                onSuccess = { events[calendarId] = it },
                onFailure = { failure ->
                    failures[calendarId] = failure
                    // Events from an earlier load are better than a calendar that vanishes.
                    previous?.events?.get(calendarId)?.let { events[calendarId] = it }
                },
            )
        }

        val allFailed = visible.isNotEmpty() && failures.size == visible.size
        if (!allFailed) lastLoadAt = clock.now()
        cache[week] = Snapshot(list, events, failures.keys, if (allFailed) previous?.loadedAt else clock.now())
        publish()
        _loadState.value = if (allFailed) stateFor(failures.values.first()) else LoadState.Idle
    }

    private suspend fun loadNotes(accountId: String) {
        try {
            notes.load(accountId)
            _notesLoadFailed.value = false
        } catch (e: GoogleApiException) {
            logger.warn("Could not load the notes", e)
            _notesLoadFailed.value = true
        }
    }

    private fun loadCalendar(accountId: String, week: Week, calendarId: String) {
        if (calendarJobs[calendarId]?.isActive == true) return
        val calendar = cache[week]?.calendars?.firstOrNull { it.id == calendarId } ?: return
        calendarJobs[calendarId] = scope.launch {
            val result = try {
                Result.success(calendars.events(accountId, calendar, week, zone))
            } catch (e: GoogleApiException) {
                logger.warn("Could not load the events of a calendar", e)
                Result.failure(e)
            }
            val snapshot = cache[week] ?: return@launch
            cache[week] = result.fold(
                onSuccess = { Snapshot(snapshot.calendars, snapshot.events + (calendarId to it), snapshot.failed - calendarId, snapshot.loadedAt) },
                onFailure = { Snapshot(snapshot.calendars, snapshot.events, snapshot.failed + calendarId, snapshot.loadedAt) },
            )
            publish()
        }
    }

    private fun visibleIds(accountId: String, list: List<CalendarInfo>): Set<String> {
        val overrides = settings.calendarVisibility(accountId)
        return list.filter { overrides[it.id] ?: it.visibleByDefault }.map { it.id }.toSet()
    }

    private fun publish() {
        val accountId = accountId
        val week = week
        val snapshot = week?.let { cache[it] }
        if (accountId == null || week == null || snapshot == null) {
            _weekData.value = null
            return
        }
        val visible = visibleIds(accountId, snapshot.calendars)
        _weekData.value = WeekData(
            week = week,
            calendars = snapshot.calendars,
            visibleCalendarIds = visible,
            events = snapshot.calendars.filter { it.id in visible }.flatMap { snapshot.events[it.id].orEmpty() },
            failedCalendarIds = snapshot.failed intersect visible,
            loadedAt = snapshot.loadedAt,
        )
    }

    private fun stateFor(failure: Throwable): LoadState = when (failure) {
        is GoogleApiException.Offline -> LoadState.Offline
        is GoogleApiException.Unauthorised -> LoadState.NeedsSignIn
        is GoogleApiException.RateLimited -> LoadState.Error("Google is limiting requests. Try again in a minute.")
        is GoogleApiException.Forbidden -> LoadState.Error("Google Calendar denied access. Sign out and sign in again to grant it.")
        else -> LoadState.Error("Google Calendar could not be loaded.")
    }

    companion object {
        val REFRESH_INTERVAL = 5.minutes
        val STALE_AFTER = 1.minutes
        private const val MAX_PARALLEL_REQUESTS = 4
    }
}
