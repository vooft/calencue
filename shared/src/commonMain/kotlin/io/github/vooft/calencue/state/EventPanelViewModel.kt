package io.github.vooft.calencue.state

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.Note
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NotesState
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.notes.NotesUnavailableException
import io.github.vooft.calencue.util.Logger
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SaveState {
    data object Idle : SaveState

    data object Saving : SaveState

    data object Saved : SaveState

    data class Failed(val message: String) : SaveState
}

/**
 * The event panel: the selected event and the note being edited.
 *
 * @property savedText The note as stored in the spreadsheet; empty if there is none.
 * @property draft What the editor shows.
 * @property prefill The template the draft of an event without a note starts with; empty if the event has a note.
 * @property notesAvailable `false` while the notes spreadsheet cannot be used; the editor is read-only then.
 */
data class EventPanelState(
    val event: CalendarEvent,
    val savedText: String = "",
    val draft: String = "",
    val prefill: String = "",
    val saveState: SaveState = SaveState.Idle,
    val notesAvailable: Boolean = true,
) {
    /** Whether the draft holds something typed that is not stored. A template nobody has touched is not. */
    val isDirty: Boolean get() = draft != savedText.ifEmpty { prefill }

    val isSaving: Boolean get() = saveState == SaveState.Saving

    /** A template that was not touched can be saved as the note. */
    val canSave: Boolean get() = draft != savedText && !isSaving && notesAvailable

    val canDelete: Boolean get() = savedText.isNotEmpty() && !isSaving && notesAvailable
}

/** Selection, editing and saving of the note of one event. [scope] must execute one coroutine at a time. */
class EventPanelViewModel(
    private val notes: NotesStore,
    private val accounts: AccountManager,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private val _state = MutableStateFlow<EventPanelState?>(null)
    val state: StateFlow<EventPanelState?> = _state.asStateFlow()

    private val _confirmDiscard = MutableStateFlow(false)

    /** The user is being asked whether to discard unsaved changes. */
    val confirmDiscard: StateFlow<Boolean> = _confirmDiscard.asStateFlow()

    private val _sheetRecreated = MutableStateFlow(false)

    /** The notes spreadsheet had disappeared and a new one was created by the last save. */
    val sheetRecreated: StateFlow<Boolean> = _sheetRecreated.asStateFlow()

    // Set from the UI thread and cleared from the state scope when the account changes.
    @Volatile
    private var pendingAction: (() -> Unit)? = null

    /** Only touched on [scope]. */
    private var latestNotes: NotesState = NotesState.NotLoaded

    init {
        scope.launch { activeNotes(accounts, notes).collect(::onNotes) }
        scope.launch {
            // The panel shows an event of one account; it does not survive a switch.
            var previous = accounts.state.value.activeAccountId
            accounts.state.collect { state ->
                if (state.activeAccountId != previous) {
                    previous = state.activeAccountId
                    _state.value = null
                    dropConfirmation()
                }
            }
        }
    }

    /** Opens the panel for [event], asking first if the current note has unsaved changes. */
    fun select(event: CalendarEvent) {
        if (_state.value?.event?.id == event.id) return
        guard { scope.launch { open(event) } }
    }

    /** Closes the panel, asking first if the note has unsaved changes. */
    fun close() {
        if (_state.value == null) return
        guard { _state.value = null }
    }

    /** Runs [action] at once, or after the user agreed to discard unsaved changes. */
    fun guard(action: () -> Unit) {
        if (_state.value?.isDirty == true) {
            pendingAction = action
            _confirmDiscard.value = true
        } else {
            action()
        }
    }

    fun discardChanges() {
        val action = pendingAction
        dropConfirmation()
        _state.update { it?.copy(draft = it.savedText.ifEmpty { it.prefill }, saveState = SaveState.Idle) }
        action?.invoke()
    }

    fun keepEditing() = dropConfirmation()

    fun updateDraft(text: String) {
        _state.update { current ->
            if (current == null || !current.notesAvailable) current else current.copy(draft = text.take(Note.MAX_LENGTH), saveState = SaveState.Idle)
        }
    }

    /** Stores the draft. The panel closes once it is stored, unless typing went on in the meantime. */
    fun save() {
        val current = _state.value ?: return
        if (current.canSave) write(current.event, current.draft, closeWhenStored = true)
    }

    /** Clears the stored note, whatever the draft says. */
    fun delete() {
        val current = _state.value ?: return
        if (current.canDelete) write(current.event, "", closeWhenStored = false)
    }

    fun dismissSheetRecreated() {
        _sheetRecreated.value = false
    }

    private suspend fun open(event: CalendarEvent) {
        val saved = savedText(event.id)
        val prefill = if (saved.isEmpty()) template() else ""
        _state.value = EventPanelState(
            event = event,
            savedText = saved,
            draft = saved.ifEmpty { prefill },
            prefill = prefill,
            notesAvailable = latestNotes !is NotesState.Unavailable,
        )
        reloadIfStale()
    }

    private fun write(event: CalendarEvent, text: String, closeWhenStored: Boolean) {
        _state.update { if (it?.event?.id == event.id) it.copy(saveState = SaveState.Saving) else it }
        scope.launch {
            val outcome = store(event, text)
            val stored = if (text.isBlank()) "" else text
            _state.update { current ->
                when {
                    current == null || current.event.id != event.id -> current
                    outcome != SaveState.Saved -> current.copy(saveState = outcome)
                    closeWhenStored && current.draft == text -> null
                    // Typing may have continued while the save was running; such a draft is kept.
                    else -> {
                        // After a delete the old text stays as a draft; an editor that was empty gets the template again.
                        val prefill = if (stored.isEmpty()) template() else ""
                        current.copy(
                            savedText = stored,
                            draft = if (current.draft == text) stored.ifEmpty { prefill } else current.draft,
                            prefill = prefill,
                            saveState = outcome,
                        )
                    }
                }
            }
        }
    }

    private suspend fun store(event: CalendarEvent, text: String): SaveState {
        val accountId = accounts.state.value.activeAccountId
        return try {
            checkNotNull(accountId) { "No active account" }
            if (notes.save(accountId, event, text).createdNewSheet) _sheetRecreated.value = true
            SaveState.Saved
        } catch (e: GoogleApiException) {
            logger.warn("Could not save the note", e)
            SaveState.Failed(messageFor(e))
        } catch (_: NotesUnavailableException) {
            SaveState.Failed("The notes spreadsheet has an unexpected layout, so the note was not saved.")
        } catch (_: IllegalStateException) {
            SaveState.Failed("Sign in to save the note.")
        }
    }

    private fun onNotes(notesState: NotesState) {
        latestNotes = notesState
        _state.update { current ->
            when {
                current == null -> null
                notesState is NotesState.Unavailable -> current.copy(notesAvailable = false)
                notesState !is NotesState.Loaded || current.isSaving -> current.copy(notesAvailable = true)
                else -> {
                    val saved = notesState.notes[current.event.id]?.text.orEmpty()
                    // An untouched editor follows the spreadsheet; a draft in progress is never replaced.
                    if (current.isDirty) {
                        current.copy(savedText = saved, notesAvailable = true)
                    } else {
                        val prefill = if (saved.isEmpty()) notesState.template else ""
                        current.copy(savedText = saved, draft = saved.ifEmpty { prefill }, prefill = prefill, notesAvailable = true)
                    }
                }
            }
        }
    }

    /** Notes may have been edited on another device since they were read. */
    private suspend fun reloadIfStale() {
        val accountId = accounts.state.value.activeAccountId ?: return
        val loaded = latestNotes as? NotesState.Loaded
        if (loaded != null && clock.now() - loaded.loadedAt <= STALE_AFTER) return
        try {
            notes.load(accountId)
        } catch (e: GoogleApiException) {
            logger.warn("Could not re-read the notes", e)
        }
    }

    private fun savedText(eventId: String): String = (latestNotes as? NotesState.Loaded)?.notes?.get(eventId)?.text.orEmpty()

    private fun template(): String = (latestNotes as? NotesState.Loaded)?.template.orEmpty()

    private fun dropConfirmation() {
        pendingAction = null
        _confirmDiscard.value = false
    }

    private fun messageFor(failure: GoogleApiException): String = when (failure) {
        is GoogleApiException.Offline -> "You appear to be offline. The note was not saved."
        is GoogleApiException.Unauthorised -> "Sign in again to save the note."
        is GoogleApiException.RateLimited -> "Google is limiting requests. Try again in a minute."
        else -> "The note could not be saved. Try again."
    }

    companion object {
        val STALE_AFTER = 1.minutes
    }
}
