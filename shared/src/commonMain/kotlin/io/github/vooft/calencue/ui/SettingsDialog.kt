package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.vooft.calencue.domain.Note
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.WeekdayNames
import io.github.vooft.calencue.reminders.Reminder
import io.github.vooft.calencue.reminders.ReminderScheduler
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.settings.NoteEditorMode
import io.github.vooft.calencue.settings.ThemeMode
import io.github.vooft.calencue.state.NoteTemplateState
import io.github.vooft.calencue.state.NoteTemplateViewModel
import io.github.vooft.calencue.state.SaveState

/**
 * The reminder part of the settings.
 *
 * @property permissionDenied The user asked for reminders but the system does not allow notifications.
 * @property limitation What to know about reminders on this platform.
 */
data class ReminderSettingsUi(
    val enabled: Boolean,
    val leadMinutes: Int,
    val permissionDenied: Boolean = false,
    val limitation: String? = null,
)

/** Week start, time format, theme and reminders; every choice applies at once. */
@Composable
fun SettingsDialog(settings: AppSettings, reminders: ReminderScheduler, templates: NoteTemplateViewModel, onDismiss: () -> Unit) {
    val weekStart by settings.weekStart.collectAsState()
    val timeFormat by settings.timeFormat.collectAsState()
    val theme by settings.theme.collectAsState()
    val remindersEnabled by settings.remindersEnabled.collectAsState()
    val reminderLead by settings.reminderLeadMinutes.collectAsState()
    val permissionDenied by reminders.permissionDenied.collectAsState()
    val template by templates.state.collectAsState()
    val noteEditorMode by settings.noteEditorMode.collectAsState()
    var editingTemplate by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsContent(
                    weekStartLabels = AppSettings.WEEK_START_OPTIONS.map { WeekdayNames.full(it) },
                    weekStartIndex = AppSettings.WEEK_START_OPTIONS.indexOf(weekStart),
                    onWeekStart = { settings.setWeekStart(AppSettings.WEEK_START_OPTIONS[it]) },
                    timeFormat = timeFormat,
                    onTimeFormat = settings::setTimeFormat,
                    theme = theme,
                    onTheme = settings::setTheme,
                    // Hidden where the platform cannot deliver reminders.
                    reminders = if (reminders.isSupported) {
                        ReminderSettingsUi(remindersEnabled, reminderLead, permissionDenied, reminders.limitation)
                    } else {
                        null
                    },
                    onRemindersEnabled = reminders::setEnabled,
                    onReminderLead = reminders::setLeadMinutes,
                    onTestReminder = reminders::sendTest,
                    template = template,
                    onEditTemplate = { editingTemplate = true },
                )
            }
        },
    )

    if (editingTemplate) {
        NoteTemplateDialog(
            state = template,
            editorMode = noteEditorMode,
            onSave = templates::save,
            onDismiss = {
                templates.acknowledge()
                editingTemplate = false
            },
        )
    }
}

/** Edits the text that new notes start with. It closes itself once the text is stored. */
@Composable
fun NoteTemplateDialog(state: NoteTemplateState, editorMode: NoteEditorMode, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf(state.template) }
    val saving = state.saveState == SaveState.Saving
    LaunchedEffect(state.saveState) { if (state.saveState == SaveState.Saved) onDismiss() }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Note template") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                NoteEditor(
                    draft = draft,
                    onDraftChange = { draft = it.take(Note.MAX_LENGTH) },
                    mode = editorMode,
                    enabled = !saving,
                    placeholder = "What a new note starts with",
                    modifier = Modifier.fillMaxWidth(),
                    fieldModifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                )
                (state.saveState as? SaveState.Failed)?.let { Hint(it.message, isError = true) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }, enabled = !saving && draft != state.template) { Text(if (saving) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") } },
    )
}

/** The body of the settings dialog, separate from the dialog window so that it can be rendered on its own. */
@Composable
fun SettingsContent(
    weekStartLabels: List<String>,
    weekStartIndex: Int,
    onWeekStart: (Int) -> Unit,
    timeFormat: TimeFormat,
    onTimeFormat: (TimeFormat) -> Unit,
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    reminders: ReminderSettingsUi? = null,
    onRemindersEnabled: (Boolean) -> Unit = {},
    onReminderLead: (Int) -> Unit = {},
    onTestReminder: () -> Unit = {},
    template: NoteTemplateState? = null,
    onEditTemplate: () -> Unit = {},
) {
    Column {
        Group("Week starts on")
        weekStartLabels.forEachIndexed { index, label -> Option(label, selected = index == weekStartIndex) { onWeekStart(index) } }

        Group("Time format")
        Option("24-hour (13:00)", selected = timeFormat == TimeFormat.H24) { onTimeFormat(TimeFormat.H24) }
        Option("12-hour (1pm)", selected = timeFormat == TimeFormat.H12) { onTimeFormat(TimeFormat.H12) }

        Group("Theme")
        Option("Same as the system", selected = theme == ThemeMode.SYSTEM) { onTheme(ThemeMode.SYSTEM) }
        Option("Light", selected = theme == ThemeMode.LIGHT) { onTheme(ThemeMode.LIGHT) }
        Option("Dark", selected = theme == ThemeMode.DARK) { onTheme(ThemeMode.DARK) }

        if (template?.accountEmail != null) {
            Group("Note template")
            Hint(
                "A new note starts with this text. It is kept in the notes spreadsheet of ${template.accountEmail}, " +
                    "so all your devices use it.",
            )
            Text(
                template.template.ifBlank { "No template" },
                style = MaterialTheme.typography.bodyMedium,
                color = if (template.template.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            TextButton(onClick = onEditTemplate, enabled = template.canEdit) { Text(if (template.template.isBlank()) "Add a template" else "Edit the template") }
        }

        if (reminders != null) {
            Group("Reminders")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = reminders.enabled, role = Role.Switch, onValueChange = onRemindersEnabled),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Notify me before events that have a note",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Switch(checked = reminders.enabled, onCheckedChange = null)
            }
            if (reminders.permissionDenied) {
                Hint("Notifications are turned off for CalenCue. Allow them in the system settings, then try again.", isError = true)
            }
            if (reminders.enabled) {
                ReminderLeadOptions(reminders.leadMinutes, onReminderLead)
                var testSent by remember { mutableStateOf(false) }
                TextButton(
                    onClick = {
                        testSent = true
                        onTestReminder()
                    },
                ) { Text("Send a test reminder") }
                if (testSent) {
                    Hint(
                        "A test reminder appears in about ${Reminder.TEST_DELAY.inWholeSeconds} seconds. " +
                            "If nothing shows, check the notification and Focus settings of your device.",
                    )
                }
            }
            Hint("A reminder shows the event's title and time, never the text of the note.")
            reminders.limitation?.let { Hint(it) }
        }
    }
}

/** The named lead times and "Custom", which takes any whole number of minutes up to a day. */
@Composable
private fun ReminderLeadOptions(leadMinutes: Int, onReminderLead: (Int) -> Unit) {
    val presets = AppSettings.REMINDER_LEAD_PRESETS
    // Custom stays selected while the user types, also when the number happens to equal a named one.
    var custom by remember { mutableStateOf(leadMinutes !in presets) }
    var customText by remember { mutableStateOf(leadMinutes.toString()) }
    val customMinutes = parseLeadMinutes(customText)

    presets.forEach { minutes ->
        Option(leadLabel(minutes), selected = !custom && minutes == leadMinutes) {
            custom = false
            onReminderLead(minutes)
        }
    }
    Option("Custom", selected = custom) {
        custom = true
        customText = leadMinutes.toString()
    }
    if (custom) {
        OutlinedTextField(
            value = customText,
            onValueChange = { text ->
                customText = text.filter(Char::isDigit).take(MAX_LEAD_DIGITS)
                parseLeadMinutes(customText)?.let(onReminderLead)
            },
            label = { Text("Minutes before") },
            singleLine = true,
            isError = customMinutes == null,
            supportingText = if (customMinutes == null) {
                { Text("Enter a whole number from ${AppSettings.REMINDER_LEAD_RANGE.first} to ${AppSettings.REMINDER_LEAD_RANGE.last}.") }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().padding(start = 36.dp, top = 4.dp, bottom = 4.dp),
        )
    }
}

private const val MAX_LEAD_DIGITS = 4

/** The custom lead time in [text], or `null` if it is not a number in the allowed range. */
internal fun parseLeadMinutes(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in AppSettings.REMINDER_LEAD_RANGE }

internal fun leadLabel(minutes: Int): String = when (minutes) {
    1 -> "1 minute before"
    60 -> "1 hour before"
    else -> "$minutes minutes before"
}

@Composable
private fun Hint(text: String, isError: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
    )
}

@Composable
private fun Group(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Option(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(40.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}
