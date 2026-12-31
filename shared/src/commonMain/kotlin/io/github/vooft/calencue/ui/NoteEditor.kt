package io.github.vooft.calencue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.mohamedrejeb.richeditor.annotation.ExperimentalRichTextApi
import com.mohamedrejeb.richeditor.model.HeadingStyle
import com.mohamedrejeb.richeditor.model.RichTextFeature
import com.mohamedrejeb.richeditor.model.RichTextState
import com.mohamedrejeb.richeditor.ui.material3.OutlinedRichTextEditor
import io.github.vooft.calencue.notes.normalizeLinkAddress
import io.github.vooft.calencue.notes.protectLiteralMarkup
import io.github.vooft.calencue.notes.tidyEditorMarkdown
import io.github.vooft.calencue.settings.NoteEditorMode

/**
 * What the formatted editor offers: only what Markdown can say. Formulas are left out because a note with two
 * prices in dollars would read as one.
 */
@OptIn(ExperimentalRichTextApi::class)
internal val NoteFeatures: Set<RichTextFeature> = setOf(
    RichTextFeature.Bold,
    RichTextFeature.Italic,
    RichTextFeature.Strikethrough,
    RichTextFeature.Link,
    RichTextFeature.CodeSpan,
    RichTextFeature.Image,
    RichTextFeature.OrderedList,
    RichTextFeature.UnorderedList,
    RichTextFeature.TaskList,
    RichTextFeature.Heading,
    RichTextFeature.CodeBlock,
    RichTextFeature.Quote,
    RichTextFeature.Divider,
    RichTextFeature.Table,
)

/** A formatted editor state for notes, holding [markdown]. */
@OptIn(ExperimentalRichTextApi::class)
internal fun noteRichTextState(markdown: String = ""): RichTextState = RichTextState().apply {
    config.features = NoteFeatures
    config.headingTypingShortcutsEnabled = true
    config.quoteTypingShortcutsEnabled = true
    config.inlineTypingShortcutsEnabled = true
    // The editor's own heading sizes are meant for a page; a note sits in a narrow panel.
    config.headingTextStyles = mapOf(
        HeadingStyle.H1 to TextStyle(fontSize = 1.45.em),
        HeadingStyle.H2 to TextStyle(fontSize = 1.25.em),
        HeadingStyle.H3 to TextStyle(fontSize = 1.1.em),
        HeadingStyle.H4 to TextStyle(fontSize = 1.em),
    )
    setNoteMarkdown(markdown)
}

/**
 * Makes a link to [address]. With [replacesLink] the link at [range] gets the address; otherwise a chosen
 * [range] of text becomes the link, and at a cursor [text], or the address itself, is added as one.
 */
internal fun RichTextState.applyLink(range: TextRange, text: String, address: String, replacesLink: Boolean) {
    selection = range
    when {
        replacesLink -> updateLink(address)
        range.collapsed -> addLink(text = text.trim().ifEmpty { address }, url = address)
        else -> addLinkToTextRange(address, range)
    }
}

/** Turns the link at [range] back into text. */
internal fun RichTextState.removeLinkAt(range: TextRange) {
    selection = range
    removeLink()
}

/** Replaces the content with [markdown], read the way a note means it. */
internal fun RichTextState.setNoteMarkdown(markdown: String) {
    setMarkdown(protectLiteralMarkup(markdown))
}

/** The content as the Markdown source that is stored. */
internal fun RichTextState.toNoteMarkdown(): String = tidyEditorMarkdown(toMarkdown())

/** A link about to be made or changed: where, and the address it has so far. */
private class LinkRequest(val range: TextRange, val currentAddress: String?)

/** What the formatted editor currently shows, as the draft it was given or produced and as its own Markdown. */
private class EditorSync(var draft: String, var markdown: String)

/**
 * Edits a note, which is Markdown source, either formatted or as that source.
 *
 * The formatted editor writes Markdown in its own way, so the draft is only replaced once something is changed
 * there: opening a note or switching the mode leaves the text as it was saved.
 *
 * @param modifier For the whole editor, including the formatting buttons.
 * @param fieldModifier For the text field itself.
 */
@Composable
fun NoteEditor(
    draft: String,
    onDraftChange: (String) -> Unit,
    mode: NoteEditorMode,
    enabled: Boolean,
    placeholder: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
) {
    Column(modifier) {
        when (mode) {
            NoteEditorMode.MARKDOWN -> OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                enabled = enabled,
                placeholder = { Text(placeholder) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                minLines = 6,
                modifier = fieldModifier,
            )
            NoteEditorMode.FORMATTED -> FormattedNoteEditor(draft, onDraftChange, enabled, placeholder, fieldModifier)
        }
    }
}

@OptIn(ExperimentalRichTextApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun FormattedNoteEditor(
    draft: String,
    onDraftChange: (String) -> Unit,
    enabled: Boolean,
    placeholder: String,
    fieldModifier: Modifier,
) {
    val richText = remember { noteRichTextState(draft) }
    val sync = remember { EditorSync(draft, richText.toNoteMarkdown()) }
    val currentOnDraftChange by rememberUpdatedState(onDraftChange)

    val linkColor = MaterialTheme.colorScheme.primary
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    val codeStroke = MaterialTheme.colorScheme.outlineVariant
    LaunchedEffect(linkColor, codeBackground, codeStroke) {
        richText.config.linkColor = linkColor
        richText.config.codeSpanBackgroundColor = codeBackground
        richText.config.codeSpanStrokeColor = codeStroke
        richText.invalidateStyles()
    }

    // The draft was replaced from outside: saved text arrived, or the changes were discarded.
    LaunchedEffect(draft) {
        if (draft != sync.draft) {
            richText.setNoteMarkdown(draft)
            sync.markdown = richText.toNoteMarkdown()
            sync.draft = draft
        }
    }
    LaunchedEffect(richText) {
        snapshotFlow {
            richText.annotatedString
            richText.toNoteMarkdown()
        }.collect { markdown ->
            if (markdown != sync.markdown) {
                sync.markdown = markdown
                sync.draft = markdown
                currentOnDraftChange(markdown)
            }
        }
    }

    var linkRequest by remember { mutableStateOf<LinkRequest?>(null) }
    FormatBar(
        richText = richText,
        enabled = enabled,
        onLink = { linkRequest = LinkRequest(richText.selection, if (richText.isLink) richText.selectedLinkUrl.orEmpty() else null) },
    )
    linkRequest?.let { request ->
        LinkDialog(
            request = request,
            onApply = { text, address ->
                richText.applyLink(request.range, text, address, replacesLink = request.currentAddress != null)
                linkRequest = null
            },
            onRemove = {
                richText.removeLinkAt(request.range)
                linkRequest = null
            },
            onDismiss = { linkRequest = null },
        )
    }
    OutlinedRichTextEditor(
        state = richText,
        enabled = enabled,
        placeholder = { Text(placeholder) },
        textStyle = MaterialTheme.typography.bodyLarge,
        minLines = 6,
        modifier = fieldModifier,
    )
}

@OptIn(ExperimentalRichTextApi::class)
@Composable
private fun FormatBar(richText: RichTextState, enabled: Boolean, onLink: () -> Unit) {
    val style = richText.currentSpanStyle
    val heading = richText.currentHeadingStyle
    fun toggleHeading(target: HeadingStyle) = richText.setHeadingStyle(if (heading == target) HeadingStyle.Normal else target)

    // The buttons wrap onto a second line where the panel is narrow, so that none of them is out of sight.
    FlowRow(
        Modifier.padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ToggleChip("B", "Bold", style.fontWeight == FontWeight.Bold, enabled, textStyle = SpanStyle(fontWeight = FontWeight.Bold)) {
            richText.toggleSpanStyle(SpanStyle(fontWeight = FontWeight.Bold))
        }
        ToggleChip("I", "Italic", style.fontStyle == FontStyle.Italic, enabled, textStyle = SpanStyle(fontStyle = FontStyle.Italic)) {
            richText.toggleSpanStyle(SpanStyle(fontStyle = FontStyle.Italic))
        }
        ToggleChip(
            "S",
            "Strikethrough",
            style.textDecoration?.contains(TextDecoration.LineThrough) == true,
            enabled,
            textStyle = SpanStyle(textDecoration = TextDecoration.LineThrough),
        ) { richText.toggleSpanStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) }
        ToggleChip("<>", "Code", richText.isCodeSpan, enabled, textStyle = SpanStyle(fontFamily = FontFamily.Monospace)) { richText.toggleCodeSpan() }
        ToggleChip("Link", "Link", richText.isLink, enabled, textStyle = SpanStyle(textDecoration = TextDecoration.Underline), onClick = onLink)
        ToggleChip("H1", "Heading", heading == HeadingStyle.H1, enabled) { toggleHeading(HeadingStyle.H1) }
        ToggleChip("H2", "Subheading", heading == HeadingStyle.H2, enabled) { toggleHeading(HeadingStyle.H2) }
        ToggleChip("•", "Bulleted list", richText.isUnorderedList, enabled) { richText.toggleUnorderedList() }
        ToggleChip("1.", "Numbered list", richText.isOrderedList, enabled) { richText.toggleOrderedList() }
        ToggleChip("[ ]", "Checklist", richText.isTaskList, enabled) { richText.toggleTaskList() }
        ToggleChip("“ ”", "Quote", richText.isQuote, enabled) { richText.toggleQuote() }
    }
}

@Composable
private fun LinkDialog(request: LinkRequest, onApply: (text: String, address: String) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    val isChange = request.currentAddress != null
    val asksForText = !isChange && request.range.collapsed
    var text by remember { mutableStateOf("") }
    var typedAddress by remember { mutableStateOf(request.currentAddress.orEmpty()) }
    val address = normalizeLinkAddress(typedAddress)
    val addressFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { addressFocus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isChange) "Change the link" else "Add a link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = typedAddress,
                    onValueChange = { typedAddress = it },
                    label = { Text("Address") },
                    placeholder = { Text("https://") },
                    singleLine = true,
                    isError = typedAddress.isNotBlank() && address == null,
                    supportingText = if (typedAddress.isNotBlank() && address == null) {
                        { Text("Enter a web or mail address") }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(addressFocus),
                )
                if (asksForText) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Text (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { address?.let { onApply(text, it) } }, enabled = address != null) { Text(if (isChange) "Change" else "Add") }
        },
        dismissButton = {
            Row {
                if (isChange) TextButton(onClick = onRemove) { Text("Remove link", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Switches between the formatted editor and the Markdown source. */
@Composable
fun NoteEditorModeSwitch(mode: NoteEditorMode, onModeChange: (NoteEditorMode) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        ToggleChip("Formatted", "Edit the note formatted", mode == NoteEditorMode.FORMATTED, enabled = true) {
            onModeChange(NoteEditorMode.FORMATTED)
        }
        ToggleChip("Markdown", "Edit the note as Markdown", mode == NoteEditorMode.MARKDOWN, enabled = true) {
            onModeChange(NoteEditorMode.MARKDOWN)
        }
    }
}

/** A small button that shows whether it is on. It never takes the focus, so that typing stays in the note. */
@Composable
private fun ToggleChip(
    label: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    textStyle: SpanStyle = SpanStyle(),
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .focusProperties { canFocus = false }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .defaultMinSize(minWidth = 26.dp, minHeight = 28.dp)
            .padding(horizontal = 4.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.merge(textStyle),
            color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        )
    }
}

private const val DISABLED_ALPHA = 0.38f
