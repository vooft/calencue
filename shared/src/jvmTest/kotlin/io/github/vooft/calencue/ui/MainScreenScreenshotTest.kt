package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.domain.FakeData
import io.github.vooft.calencue.domain.ResponseStatus
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.Week
import io.github.vooft.calencue.google.AttendeeDto
import io.github.vooft.calencue.google.CalendarListEntryDto
import io.github.vooft.calencue.google.EventDateDto
import io.github.vooft.calencue.google.EventDto
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NoteRowCodec
import io.github.vooft.calencue.settings.NoteEditorMode
import io.github.vooft.calencue.settings.ThemeMode
import io.github.vooft.calencue.state.NoteTemplateState
import io.github.vooft.calencue.state.SignInUiState
import io.github.vooft.calencue.state.StateFixture
import io.github.vooft.calencue.testing.OtherAccount
import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.ui.theme.CalenCueTheme
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDate

/** Renders whole screens over the in-memory fakes; the images are for visual review. */
class MainScreenScreenshotTest : FunSpec({
    val week = Week(LocalDate(2026, 12, 28))

    fun colorHex(color: Long) = "#" + (color and 0xFFFFFF).toString(16).padStart(6, '0')

    /** The sample week, served through the fake Calendar API so that the real mapping and layout run. */
    suspend fun fixture(): StateFixture = StateFixture(dispatcher = Dispatchers.Unconfined).apply {
        val calendars = FakeData.calendars
        calendarApi.calendars[TestAccount.id] = calendars.mapIndexed { index, calendar ->
            CalendarListEntryDto(
                id = calendar.id,
                summary = calendar.name,
                backgroundColor = colorHex(calendar.color),
                accessRole = if (index < 2) "owner" else "reader",
                primary = index == 0,
                selected = true,
            )
        }
        FakeData.events(week, zone).groupBy { it.calendarId }.forEach { (calendarId, events) ->
            calendarApi.events[calendarId] = events.map { event ->
                val (start, end) = when (val time = event.time) {
                    is EventTime.Timed -> EventDateDto(dateTime = time.start.toString()) to EventDateDto(dateTime = time.end.toString())
                    is EventTime.AllDay -> EventDateDto(date = time.start.toString()) to EventDateDto(date = time.endExclusive.toString())
                }
                EventDto(
                    id = event.id,
                    summary = event.title,
                    location = if (event.id == "review") "Room 4, second floor" else null,
                    start = start,
                    end = end,
                    htmlLink = "https://calendar.google.com/calendar/event?eid=${event.id}",
                    hangoutLink = if (event.id == "review") "https://meet.google.com/abc-defg-hij" else null,
                    attendees = when (event.response) {
                        ResponseStatus.TENTATIVE -> listOf(AttendeeDto(self = true, responseStatus = "tentative"))
                        ResponseStatus.NEEDS_ACTION -> listOf(AttendeeDto(self = true, responseStatus = "needsAction"))
                        ResponseStatus.ACCEPTED -> null
                    },
                )
            }
        }
        val noteRows = FakeData.notedEventIds.map { listOf("", "", "Ask about the budget and the hiring plan.\nBring last quarter's numbers.", "", it, "") }
        drive.existing(TestAccount.id, "sheet", NoteRowCodec.HEADER, *noteRows.toTypedArray())
        signIn(OtherAccount)
        signIn(TestAccount)
    }

    fun StateFixture.render(
        name: String,
        width: Int,
        height: Int,
        dark: Boolean = false,
        drawerOpen: Boolean? = null,
        panelWide: Boolean = false,
    ) =
        renderScreenshot(name, width, height) {
            CalenCueTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize()) {
                    MainScreen(
                        weekViewModel = weekViewModel,
                        panelViewModel = panel,
                        accountsViewModel = accountsViewModel,
                        templateViewModel = templateViewModel,
                        settings = settings,
                        reminders = reminders,
                        notesLoadFailed = coordinator.notesLoadFailed,
                        clock = clock,
                        zone = zone,
                        initialDrawerOpen = drawerOpen,
                        initialPanelWide = panelWide,
                    )
                }
            }
        }

    fun StateFixture.event(id: String) = checkNotNull(coordinator.weekData.value).events.first { it.id == id }

    test("wide: drawer, week and the panel with a saved note") {
        val f = fixture()
        try {
            f.weekViewModel.state.value.hasData shouldBe true
            f.panel.select(f.event("review"))
            f.render("main-wide-panel", 1440, 900).length() shouldBeGreaterThan 10_000
        } finally {
            f.close()
        }
    }

    test("wide: a Markdown note, formatted and as source") {
        val f = fixture()
        try {
            f.panel.select(f.event("review"))
            f.panel.updateDraft(
                "# Agenda\n\nAsk about the **budget** and the *hiring plan*, see `Q3.xlsx`.\n\n" +
                    "- [x] Bring last quarter's numbers\n- [ ] Book the room\n\n1. Costs\n2. People\n\n> Keep it short\n\n<https://example.com/plan>",
            )
            f.render("main-wide-note-formatted", 1440, 900).length() shouldBeGreaterThan 10_000
            f.render("main-wide-note-wide-panel", 1440, 900, panelWide = true).length() shouldBeGreaterThan 10_000
            f.panel.state.value?.draft?.startsWith("# Agenda") shouldBe true
            f.settings.setNoteEditorMode(NoteEditorMode.MARKDOWN)
            f.render("main-wide-note-markdown", 1440, 900).length() shouldBeGreaterThan 10_000
        } finally {
            f.close()
        }
    }

    test("wide dark: unsaved draft and a partial failure banner") {
        val f = fixture()
        try {
            f.settings.setTimeFormat(TimeFormat.H12)
            f.settings.setTheme(ThemeMode.DARK)
            f.calendarApi.failingCalendars[FakeData.calendars.last().id] = GoogleApiException.Server(500)
            f.coordinator.refresh()
            f.panel.select(f.event("standup-1"))
            f.panel.updateDraft("Mention the release date")
            f.render("main-wide-dark-draft", 1440, 900, dark = true).length() shouldBeGreaterThan 10_000
        } finally {
            f.close()
        }
    }

    test("medium: panel from the bottom") {
        val f = fixture()
        try {
            f.panel.select(f.event("review"))
            f.render("main-medium-panel", 720, 900).length() shouldBeGreaterThan 10_000
        } finally {
            f.close()
        }
    }

    test("medium: drawer over the week") {
        val f = fixture()
        try {
            f.accounts.markNeedsSignIn(TestAccount.id)
            f.render("main-medium-drawer", 720, 900, drawerOpen = true).length() shouldBeGreaterThan 10_000
        } finally {
            f.close()
        }
    }

    test("compact: week, then the panel full screen") {
        val f = fixture()
        try {
            f.render("main-compact-week", 390, 800).length() shouldBeGreaterThan 10_000
            f.panel.select(f.event("review"))
            f.render("main-compact-panel", 390, 800).length() shouldBeGreaterThan 5_000
        } finally {
            f.close()
        }
    }

    test("offline before anything was loaded") {
        val f = StateFixture(dispatcher = Dispatchers.Unconfined)
        try {
            f.calendarApi.calendarListFailure = GoogleApiException.Offline(null)
            f.signIn(TestAccount)
            f.render("main-offline", 1280, 800).length() shouldBeGreaterThan 10_000
        } finally {
            f.close()
        }
    }

    test("sign-in screen and settings") {
        renderScreenshot("sign-in", 900, 700) {
            CalenCueTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { SignInScreen(SignInUiState(), onSignIn = {}, onCancel = {}) }
            }
        }.length() shouldBeGreaterThan 5_000
        renderScreenshot("sign-in-error", 390, 700) {
            CalenCueTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    SignInScreen(
                        SignInUiState(
                            error = "CalenCue cannot work without permission to view events on your calendars. Sign in again and leave every box ticked.",
                        ),
                        onSignIn = {},
                        onCancel = {},
                    )
                }
            }
        }.length() shouldBeGreaterThan 5_000
        renderScreenshot("settings", 420, 520) {
            CalenCueTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(24.dp).width(360.dp)) {
                        SettingsContent(
                            weekStartLabels = listOf("Monday", "Sunday", "Saturday"),
                            weekStartIndex = 0,
                            onWeekStart = {},
                            timeFormat = TimeFormat.H24,
                            onTimeFormat = {},
                            theme = ThemeMode.SYSTEM,
                            onTheme = {},
                        )
                    }
                }
            }
        }.length() shouldBeGreaterThan 5_000
        renderScreenshot("settings-template", 420, 720) {
            CalenCueTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(24.dp).width(360.dp)) {
                        SettingsContent(
                            weekStartLabels = listOf("Monday", "Sunday", "Saturday"),
                            weekStartIndex = 0,
                            onWeekStart = {},
                            timeFormat = TimeFormat.H24,
                            onTimeFormat = {},
                            theme = ThemeMode.SYSTEM,
                            onTheme = {},
                            template = NoteTemplateState("me@example.com", "## Agenda\n\n- \n\n## Questions\n\n- ", canEdit = true),
                        )
                    }
                }
            }
        }.length() shouldBeGreaterThan 5_000
        renderScreenshot("settings-reminders", 420, 900) {
            CalenCueTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(24.dp).width(360.dp)) {
                        SettingsContent(
                            weekStartLabels = listOf("Monday", "Sunday", "Saturday"),
                            weekStartIndex = 0,
                            onWeekStart = {},
                            timeFormat = TimeFormat.H24,
                            onTimeFormat = {},
                            theme = ThemeMode.SYSTEM,
                            onTheme = {},
                            reminders = ReminderSettingsUi(
                                enabled = true,
                                leadMinutes = 10,
                                permissionDenied = true,
                                limitation = "Reminders appear only while CalenCue is running.",
                            ),
                        )
                    }
                }
            }
        }.length() shouldBeGreaterThan 5_000
        renderScreenshot("settings-reminders-custom", 420, 980) {
            CalenCueTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(24.dp).width(360.dp)) {
                        SettingsContent(
                            weekStartLabels = listOf("Monday", "Sunday", "Saturday"),
                            weekStartIndex = 0,
                            onWeekStart = {},
                            timeFormat = TimeFormat.H24,
                            onTimeFormat = {},
                            theme = ThemeMode.SYSTEM,
                            onTheme = {},
                            reminders = ReminderSettingsUi(enabled = true, leadMinutes = 45),
                        )
                    }
                }
            }
        }.length() shouldBeGreaterThan 5_000
    }
})
