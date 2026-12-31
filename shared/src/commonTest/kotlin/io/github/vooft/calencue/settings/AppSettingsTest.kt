package io.github.vooft.calencue.settings

import com.russhwolf.settings.MapSettings
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.google.AppJson
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.datetime.DayOfWeek

class AppSettingsTest : FunSpec({
    test("defaults") {
        val settings = AppSettings(MapSettings(), AppJson)
        settings.weekStart.value shouldBe DayOfWeek.MONDAY
        settings.timeFormat.value shouldBe TimeFormat.H24
        settings.theme.value shouldBe ThemeMode.SYSTEM
        settings.noteEditorMode.value shouldBe NoteEditorMode.FORMATTED
        settings.accounts shouldBe emptyList()
        settings.activeAccountId shouldBe null
        settings.calendarVisibility("a") shouldBe emptyMap()
        settings.remindersEnabled.value shouldBe false
        settings.reminderLeadMinutes.value shouldBe 10
    }

    test("the theme follows the system only when it is set to") {
        ThemeMode.SYSTEM.isDark(systemIsDark = true) shouldBe true
        ThemeMode.SYSTEM.isDark(systemIsDark = false) shouldBe false
        ThemeMode.LIGHT.isDark(systemIsDark = true) shouldBe false
        ThemeMode.DARK.isDark(systemIsDark = false) shouldBe true
    }

    test("the note editor mode is kept") {
        val storage = MapSettings()
        AppSettings(storage, AppJson).setNoteEditorMode(NoteEditorMode.MARKDOWN)
        AppSettings(storage, AppJson).noteEditorMode.value shouldBe NoteEditorMode.MARKDOWN
    }

    test("reminder settings are kept, and an unsupported lead time is rejected") {
        val storage = MapSettings()
        AppSettings(storage, AppJson).apply {
            setRemindersEnabled(true)
            setReminderLeadMinutes(30)
            shouldThrow<IllegalArgumentException> { setReminderLeadMinutes(0) }
            shouldThrow<IllegalArgumentException> { setReminderLeadMinutes(24 * 60 + 1) }
        }
        val reloaded = AppSettings(storage, AppJson)
        reloaded.remindersEnabled.value shouldBe true
        reloaded.reminderLeadMinutes.value shouldBe 30

        // A custom value, such as the 15 minutes that used to be offered by name, is kept.
        AppSettings(storage, AppJson).apply { setReminderLeadMinutes(1) }
        AppSettings(storage, AppJson).apply { setReminderLeadMinutes(24 * 60) }
        storage.putInt("reminderLeadMinutes", 15)
        AppSettings(storage, AppJson).reminderLeadMinutes.value shouldBe 15

        storage.putInt("reminderLeadMinutes", 0)
        AppSettings(storage, AppJson).reminderLeadMinutes.value shouldBe 10
    }

    test("values survive a new instance over the same storage") {
        val storage = MapSettings()
        AppSettings(storage, AppJson).apply {
            setWeekStart(DayOfWeek.SUNDAY)
            setTimeFormat(TimeFormat.H12)
            setTheme(ThemeMode.DARK)
            accounts = listOf(Account("1", "a@example.com", "A", null))
            activeAccountId = "1"
            setCalendarVisibility("1", mapOf("cal" to false))
        }
        val reloaded = AppSettings(storage, AppJson)
        reloaded.weekStart.value shouldBe DayOfWeek.SUNDAY
        reloaded.timeFormat.value shouldBe TimeFormat.H12
        reloaded.theme.value shouldBe ThemeMode.DARK
        reloaded.accounts shouldBe listOf(Account("1", "a@example.com", "A", null))
        reloaded.activeAccountId shouldBe "1"
        reloaded.calendarVisibility("1") shouldBe mapOf("cal" to false)
    }

    test("clearing an account removes its visibility choices only") {
        val settings = AppSettings(MapSettings(), AppJson)
        settings.setCalendarVisibility("1", mapOf("cal" to false))
        settings.setCalendarVisibility("2", mapOf("cal" to true))
        settings.clearAccount("1")
        settings.calendarVisibility("1") shouldBe emptyMap()
        settings.calendarVisibility("2") shouldBe mapOf("cal" to true)
    }

    test("unsupported week start is rejected and corrupt values fall back to defaults") {
        val storage = MapSettings("weekStart" to "FRIDAY", "timeFormat" to "nonsense", "accounts" to "{broken")
        val settings = AppSettings(storage, AppJson)
        settings.weekStart.value shouldBe DayOfWeek.MONDAY
        settings.timeFormat.value shouldBe TimeFormat.H24
        settings.accounts shouldBe emptyList()
        shouldThrow<IllegalArgumentException> { settings.setWeekStart(DayOfWeek.FRIDAY) }
    }
})
