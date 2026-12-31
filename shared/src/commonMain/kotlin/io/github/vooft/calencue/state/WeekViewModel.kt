package io.github.vooft.calencue.state

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.domain.CalendarInfo
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.notes.NotesProblem
import io.github.vooft.calencue.notes.NotesState
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.refresh.LoadState
import io.github.vooft.calencue.refresh.RefreshCoordinator
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.ui.week.WeekLayout
import io.github.vooft.calencue.ui.week.layoutWeek
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * Everything the main screen draws.
 *
 * @property hasData A result for [week] has arrived; until then the grid is empty.
 * @property failedCalendarNames Visible calendars whose events could not be refreshed.
 * @property notesProblem Set when the notes spreadsheet cannot be used.
 * @property notesSheetUrl The notes spreadsheet, once it is known to exist.
 */
data class WeekUiState(
    val week: Week,
    val layout: WeekLayout,
    val notedEventIds: Set<String> = emptySet(),
    val loadState: LoadState = LoadState.Idle,
    val hasData: Boolean = false,
    val calendars: List<CalendarInfo> = emptyList(),
    val visibleCalendarIds: Set<String> = emptySet(),
    val failedCalendarNames: List<String> = emptyList(),
    val timeFormat: TimeFormat = TimeFormat.H24,
    val notesProblem: NotesProblem? = null,
    val notesSheetUrl: String? = null,
) {
    val title: String get() = week.title()

    val isLoading: Boolean get() = loadState == LoadState.Loading || loadState == LoadState.Refreshing
}

/** The notes of the active account, following account switches. */
@OptIn(ExperimentalCoroutinesApi::class)
fun activeNotes(accounts: AccountManager, notes: NotesStore): Flow<NotesState> =
    accounts.state.map { it.activeAccountId }.distinctUntilChanged().flatMapLatest { id ->
        if (id == null) flowOf(NotesState.NotLoaded) else notes.state(id)
    }

/** Week navigation and the state of the week screen. [scope] must execute one coroutine at a time. */
class WeekViewModel(
    private val coordinator: RefreshCoordinator,
    private val settings: AppSettings,
    accounts: AccountManager,
    notes: NotesStore,
    private val clock: Clock,
    private val zone: TimeZone,
    scope: CoroutineScope,
) {
    /** A day inside the week on screen; the week itself follows from the week-start setting. */
    private val anchor = MutableStateFlow(today())

    private val week: StateFlow<Week> =
        combine(anchor, settings.weekStart) { date, weekStart -> Week.containing(date, weekStart) }
            .stateIn(scope, SharingStarted.Eagerly, Week.containing(anchor.value, settings.weekStart.value))

    val state: StateFlow<WeekUiState> =
        combine(week, coordinator.weekData, coordinator.loadState, activeNotes(accounts, notes), settings.timeFormat) {
                week,
                data,
                loadState,
                notesState,
                timeFormat,
            ->
            // Data of a week the user has just left is not shown under the new title.
            val current = data?.takeIf { it.week == week }
            WeekUiState(
                week = week,
                layout = layoutWeek(week, current?.events.orEmpty(), zone),
                notedEventIds = (notesState as? NotesState.Loaded)?.notes?.keys.orEmpty(),
                loadState = loadState,
                hasData = current != null,
                // The calendar list belongs to the account, not the week, so it stays while weeks change.
                calendars = data?.calendars.orEmpty(),
                visibleCalendarIds = data?.visibleCalendarIds.orEmpty(),
                failedCalendarNames = current?.let { shown -> shown.calendars.filter { it.id in shown.failedCalendarIds }.map { it.name } }.orEmpty(),
                timeFormat = timeFormat,
                notesProblem = (notesState as? NotesState.Unavailable)?.reason,
                notesSheetUrl = when (notesState) {
                    is NotesState.Unavailable -> notesState.sheetUrl
                    else -> accounts.state.value.activeAccountId?.let(notes::sheetUrl)
                },
            )
        }.stateIn(scope, SharingStarted.Eagerly, WeekUiState(week.value, layoutWeek(week.value, emptyList(), zone)))

    init {
        scope.launch { week.collect(coordinator::showWeek) }
    }

    fun showToday() {
        anchor.value = today()
    }

    fun showNext() {
        anchor.update { it.plus(Week.DAYS, DateTimeUnit.DAY) }
    }

    fun showPrevious() {
        anchor.update { it.minus(Week.DAYS, DateTimeUnit.DAY) }
    }

    fun refresh() = coordinator.refresh()

    fun setCalendarVisible(calendarId: String, visible: Boolean) = coordinator.setCalendarVisible(calendarId, visible)

    private fun today(): LocalDate = clock.now().toLocalDateTime(zone).date
}
