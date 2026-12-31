package io.github.vooft.calencue.state

import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.notes.NotesState
import io.github.vooft.calencue.notes.NotesStore
import io.github.vooft.calencue.notes.NotesUnavailableException
import io.github.vooft.calencue.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The text that new notes of the active account start with.
 *
 * @property accountEmail The account whose spreadsheet holds the template; null when nobody is signed in.
 * @property template The stored template; empty if there is none.
 * @property canEdit `false` until the notes spreadsheet has been read, and while it cannot be used.
 */
data class NoteTemplateState(
    val accountEmail: String? = null,
    val template: String = "",
    val canEdit: Boolean = false,
    val saveState: SaveState = SaveState.Idle,
)

/** Shows and stores the note template of the active account. [scope] must execute one coroutine at a time. */
class NoteTemplateViewModel(
    private val notes: NotesStore,
    private val accounts: AccountManager,
    private val scope: CoroutineScope,
    private val logger: Logger,
) {
    private val _state = MutableStateFlow(NoteTemplateState())
    val state: StateFlow<NoteTemplateState> = _state.asStateFlow()

    init {
        scope.launch {
            combine(accounts.state, activeNotes(accounts, notes)) { accountsState, notesState ->
                val loaded = notesState as? NotesState.Loaded
                NoteTemplateState(
                    accountEmail = accountsState.activeAccount?.email,
                    template = loaded?.template.orEmpty(),
                    canEdit = accountsState.activeAccount != null && loaded != null,
                )
            }.collect { latest ->
                // The outcome of a save belongs to the account it was made for.
                _state.update { latest.copy(saveState = if (it.accountEmail == latest.accountEmail) it.saveState else SaveState.Idle) }
            }
        }
    }

    /** Stores [text] as the template; blank text removes it. */
    fun save(text: String) {
        val accountId = accounts.state.value.activeAccountId ?: return
        if (!_state.value.canEdit || _state.value.saveState == SaveState.Saving) return
        _state.update { it.copy(saveState = SaveState.Saving) }
        scope.launch {
            val outcome: SaveState = try {
                notes.saveTemplate(accountId, text)
                SaveState.Saved
            } catch (e: GoogleApiException) {
                logger.warn("Could not save the note template", e)
                SaveState.Failed(
                    when (e) {
                        is GoogleApiException.Offline -> "You appear to be offline. The template was not saved."
                        is GoogleApiException.Unauthorised -> "Sign in again to save the template."
                        else -> "The template could not be saved. Try again."
                    },
                )
            } catch (_: NotesUnavailableException) {
                SaveState.Failed("The notes spreadsheet has an unexpected layout, so the template was not saved.")
            }
            _state.update { it.copy(saveState = outcome) }
        }
    }

    /** Forgets the outcome of the last save. */
    fun acknowledge() {
        _state.update { if (it.saveState == SaveState.Saving) it else it.copy(saveState = SaveState.Idle) }
    }
}
