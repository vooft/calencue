package io.github.vooft.calencue.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.WeekdayNames
import io.github.vooft.calencue.settings.AppSettings
import io.github.vooft.calencue.settings.ThemeMode

/** Week start, time format and theme; every choice applies at once. */
@Composable
fun SettingsDialog(settings: AppSettings, onDismiss: () -> Unit) {
    val weekStart by settings.weekStart.collectAsState()
    val timeFormat by settings.timeFormat.collectAsState()
    val theme by settings.theme.collectAsState()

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
                )
            }
        },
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
    }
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
