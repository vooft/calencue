package io.github.vooft.calencue.settings

import com.russhwolf.settings.Settings
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.domain.TimeFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.DayOfWeek
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    ;

    /** Whether the app is dark, given whether the operating system currently is. */
    fun isDark(systemIsDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemIsDark
        LIGHT -> false
        DARK -> true
    }
}

/** How a note is edited: formatted as it will read, or as its Markdown source. */
enum class NoteEditorMode { FORMATTED, MARKDOWN }

/** Typed access to the app's lightweight preferences. Tokens are stored elsewhere. */
class AppSettings(private val settings: Settings, private val json: Json) {
    private val _weekStart = MutableStateFlow(readWeekStart())
    val weekStart: StateFlow<DayOfWeek> = _weekStart.asStateFlow()

    private val _timeFormat = MutableStateFlow(readEnum(KEY_TIME_FORMAT, TimeFormat.H24))
    val timeFormat: StateFlow<TimeFormat> = _timeFormat.asStateFlow()

    private val _theme = MutableStateFlow(readEnum(KEY_THEME, ThemeMode.SYSTEM))
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    private val _noteEditorMode = MutableStateFlow(readEnum(KEY_NOTE_EDITOR_MODE, NoteEditorMode.FORMATTED))
    val noteEditorMode: StateFlow<NoteEditorMode> = _noteEditorMode.asStateFlow()

    private val _remindersEnabled = MutableStateFlow(settings.getBoolean(KEY_REMINDERS_ENABLED, false))

    /** Whether to notify before events that have a note. Off until the user turns it on. */
    val remindersEnabled: StateFlow<Boolean> = _remindersEnabled.asStateFlow()

    private val _reminderLeadMinutes = MutableStateFlow(readReminderLead())

    /** How long before an event's start its reminder is shown. */
    val reminderLeadMinutes: StateFlow<Int> = _reminderLeadMinutes.asStateFlow()

    fun setRemindersEnabled(enabled: Boolean) {
        settings.putBoolean(KEY_REMINDERS_ENABLED, enabled)
        _remindersEnabled.value = enabled
    }

    fun setReminderLeadMinutes(minutes: Int) {
        require(minutes in REMINDER_LEAD_RANGE) { "Unsupported reminder lead time: $minutes" }
        settings.putInt(KEY_REMINDER_LEAD, minutes)
        _reminderLeadMinutes.value = minutes
    }

    fun setWeekStart(day: DayOfWeek) {
        require(day in WEEK_START_OPTIONS) { "Unsupported week start: $day" }
        settings.putString(KEY_WEEK_START, day.name)
        _weekStart.value = day
    }

    fun setTimeFormat(format: TimeFormat) {
        settings.putString(KEY_TIME_FORMAT, format.name)
        _timeFormat.value = format
    }

    fun setNoteEditorMode(mode: NoteEditorMode) {
        settings.putString(KEY_NOTE_EDITOR_MODE, mode.name)
        _noteEditorMode.value = mode
    }

    fun setTheme(mode: ThemeMode) {
        settings.putString(KEY_THEME, mode.name)
        _theme.value = mode
    }

    var accounts: List<Account>
        get() = settings.getStringOrNull(KEY_ACCOUNTS)
            ?.let { runCatching { json.decodeFromString(AccountsSerializer, it) }.getOrNull() }
            .orEmpty()
        set(value) = settings.putString(KEY_ACCOUNTS, json.encodeToString(AccountsSerializer, value))

    var activeAccountId: String?
        get() = settings.getStringOrNull(KEY_ACTIVE_ACCOUNT)
        set(value) = if (value == null) settings.remove(KEY_ACTIVE_ACCOUNT) else settings.putString(KEY_ACTIVE_ACCOUNT, value)

    /** The user's show/hide choices for [accountId]; calendars not listed follow Google's own setting. */
    fun calendarVisibility(accountId: String): Map<String, Boolean> =
        settings.getStringOrNull(visibilityKey(accountId))
            ?.let { runCatching { json.decodeFromString(VisibilitySerializer, it) }.getOrNull() }
            .orEmpty()

    fun setCalendarVisibility(accountId: String, visibility: Map<String, Boolean>) {
        settings.putString(visibilityKey(accountId), json.encodeToString(VisibilitySerializer, visibility))
    }

    /** Removes everything stored for [accountId]. */
    fun clearAccount(accountId: String) {
        settings.remove(visibilityKey(accountId))
    }

    private fun readWeekStart(): DayOfWeek =
        settings.getStringOrNull(KEY_WEEK_START)
            ?.let { name -> WEEK_START_OPTIONS.firstOrNull { it.name == name } }
            ?: DayOfWeek.MONDAY

    private fun readReminderLead(): Int =
        settings.getIntOrNull(KEY_REMINDER_LEAD)?.takeIf { it in REMINDER_LEAD_RANGE } ?: DEFAULT_REMINDER_LEAD

    private inline fun <reified T : Enum<T>> readEnum(key: String, default: T): T =
        settings.getStringOrNull(key)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: default

    companion object {
        val WEEK_START_OPTIONS: List<DayOfWeek> = listOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY, DayOfWeek.SATURDAY)

        /** The lead times offered by name, in minutes before the start of an event. */
        val REMINDER_LEAD_PRESETS: List<Int> = listOf(1, 5, 10, 30, 60)

        /** What a custom lead time may be: from one minute to one day. */
        val REMINDER_LEAD_RANGE: IntRange = 1..24 * 60
        const val DEFAULT_REMINDER_LEAD = 10

        private const val KEY_REMINDERS_ENABLED = "remindersEnabled"
        private const val KEY_REMINDER_LEAD = "reminderLeadMinutes"
        private const val KEY_WEEK_START = "weekStart"
        private const val KEY_TIME_FORMAT = "timeFormat"
        private const val KEY_THEME = "theme"
        private const val KEY_NOTE_EDITOR_MODE = "noteEditorMode"
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_ACTIVE_ACCOUNT = "activeAccountId"
        private val AccountsSerializer = ListSerializer(Account.serializer())
        private val VisibilitySerializer = MapSerializer(String.serializer(), Boolean.serializer())

        private fun visibilityKey(accountId: String) = "calendarVisibility.$accountId"
    }
}
