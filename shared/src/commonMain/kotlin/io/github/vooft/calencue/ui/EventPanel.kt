package io.github.vooft.calencue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.vooft.calencue.domain.Note
import io.github.vooft.calencue.domain.ResponseStatus
import io.github.vooft.calencue.domain.TimeFormat
import io.github.vooft.calencue.domain.formatEventWhen
import io.github.vooft.calencue.settings.NoteEditorMode
import io.github.vooft.calencue.state.EventPanelState
import io.github.vooft.calencue.state.SaveState
import io.github.vooft.calencue.ui.icons.AppIcons
import kotlinx.datetime.TimeZone

/** How tall the note field may grow where the height of the window is not taken into account. */
val DefaultEditorMaxHeight: Dp = 360.dp

/** The counter appears once the note is this close to the limit. */
private const val COUNTER_THRESHOLD = Note.MAX_LENGTH - 5_000

/**
 * Details of the selected event and the editor of its private note.
 *
 * @param calendarName Name of the calendar the event belongs to, if known.
 * @param editorMode Whether the note is edited formatted or as Markdown source.
 * @param editorMaxHeight How tall the note field may grow before it scrolls.
 * @param isWide Whether the panel currently takes the wider of its two widths.
 * @param onToggleWide Switches between the two widths; null where the panel has only one.
 * @param onEditorFocusChange Tells the screen whether typing currently goes into the note.
 */
@Composable
fun EventPanel(
    state: EventPanelState,
    calendarName: String?,
    zone: TimeZone,
    timeFormat: TimeFormat,
    editorMode: NoteEditorMode,
    onEditorModeChange: (NoteEditorMode) -> Unit,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onEditorFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    editorMaxHeight: Dp = DefaultEditorMaxHeight,
    isWide: Boolean = false,
    onToggleWide: (() -> Unit)? = null,
) {
    val event = state.event
    var confirmDelete by remember(event.id) { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 18.dp).size(14.dp).clip(RoundedCornerShape(4.dp)).background(Color(event.color)))
                Text(
                    event.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 12.dp, top = 10.dp, end = 4.dp),
                )
                if (onToggleWide != null) {
                    IconButton(onClick = onToggleWide) {
                        Icon(
                            if (isWide) AppIcons.CloseFullscreen else AppIcons.OpenInFull,
                            contentDescription = if (isWide) "Make the panel narrower" else "Make the panel wider",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                IconButton(onClick = onClose) { Icon(AppIcons.Close, contentDescription = "Close") }
            }

            Column(Modifier.padding(start = 26.dp, end = 8.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(formatEventWhen(event.time, zone, timeFormat), style = MaterialTheme.typography.bodyMedium)
                event.location?.let { Detail(it) }
                calendarName?.let { Detail(it) }
                when (event.response) {
                    ResponseStatus.TENTATIVE -> Detail("You answered maybe")
                    ResponseStatus.NEEDS_ACTION -> Detail("You have not answered")
                    ResponseStatus.ACCEPTED -> Unit
                }
            }

            if (event.meetingLink != null || event.htmlLink != null) {
                Row(Modifier.padding(start = 14.dp, top = 4.dp)) {
                    event.meetingLink?.let { link -> TextButton(onClick = { onOpenUrl(link) }) { Text("Join meeting") } }
                    event.htmlLink?.let { link -> TextButton(onClick = { onOpenUrl(link) }) { Text("Open in Google Calendar") } }
                }
            }

            Row(Modifier.padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Note, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "Private note",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                NoteEditorModeSwitch(editorMode, onEditorModeChange, Modifier.padding(end = 8.dp))
            }

            // Keyed by the event, so that the formatted editor's undo history does not reach into another note.
            key(event.id) {
                NoteEditor(
                    draft = state.draft,
                    onDraftChange = onDraftChange,
                    mode = editorMode,
                    enabled = state.notesAvailable,
                    placeholder = if (state.notesAvailable) "Only you can see this" else "Notes are turned off",
                    modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                    fieldModifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = editorMaxHeight)
                        .onFocusChanged { onEditorFocusChange(it.hasFocus) }
                        .onPreviewKeyEvent { key ->
                            val isSaveShortcut = key.type == KeyEventType.KeyDown && key.key == Key.Enter && (key.isCtrlPressed || key.isMetaPressed)
                            if (isSaveShortcut) onSave()
                            isSaveShortcut
                        },
                )
            }

            Row(Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val status = state.saveState
                    when {
                        !state.notesAvailable -> StatusText("The notes spreadsheet has an unexpected layout.", isError = true)
                        status is SaveState.Failed -> StatusText(status.message, isError = true)
                        status == SaveState.Saving -> StatusText("Saving…")
                        state.isDirty -> StatusText("Not saved")
                        status == SaveState.Saved -> StatusText("Saved")
                    }
                    if (state.draft.length >= COUNTER_THRESHOLD) {
                        StatusText("${state.draft.length} / ${Note.MAX_LENGTH}", isError = state.draft.length >= Note.MAX_LENGTH)
                    }
                }
                if (state.canDelete) {
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.width(4.dp))
                }
                Button(onClick = onSave, enabled = state.canSave) { Text("Save") }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this note?") },
            text = { Text("The note will be removed from the event. This cannot be undone here.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StatusText(text: String, isError: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
