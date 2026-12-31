package io.github.vooft.calencue.notes

import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.Note
import io.github.vooft.calencue.google.DriveApi
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.google.SheetsApi
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class NotesProblem {
    /** The header row is not the one the app writes; the sheet was probably restructured by hand. */
    UNRECOGNISED_LAYOUT,
}

sealed interface NotesState {
    data object NotLoaded : NotesState

    /**
     * @property notes Non-blank notes by event id.
     * @property template The text a new note starts with; empty if there is none.
     */
    data class Loaded(val notes: Map<String, Note>, val loadedAt: Instant, val template: String = "") : NotesState

    data class Unavailable(val reason: NotesProblem, val sheetUrl: String?) : NotesState
}

/** The notes sheet cannot be written because its layout is not recognised. */
class NotesUnavailableException : Exception("The notes spreadsheet has an unrecognised layout")

/** @property createdNewSheet The previous sheet had disappeared, so the note went into a newly created one. */
data class SaveResult(val createdNewSheet: Boolean)

/**
 * Reads and writes the per-account notes spreadsheet.
 *
 * Saves are last-write-wins. Rows are never deleted or moved, so a row number found just before a write stays valid.
 */
class NotesStore(
    private val drive: DriveApi,
    private val sheets: SheetsApi,
    private val clock: Clock,
    private val zone: TimeZone,
) {
    private val states = mutableMapOf<String, MutableStateFlow<NotesState>>()
    private val spreadsheetIds = mutableMapOf<String, String>()

    /** Accounts whose remembered spreadsheet has disappeared and has not been replaced yet. */
    private val lostSheets = mutableSetOf<String>()

    /** Operations on the sheet are serialised so that a load never interleaves with a save. */
    private val mutex = Mutex()

    fun state(accountId: String): StateFlow<NotesState> = stateFlow(accountId).asStateFlow()

    /** The address of the account's notes spreadsheet, once it is known to exist. */
    fun sheetUrl(accountId: String): String? = spreadsheetIds[accountId]?.let(::sheetUrlOf)

    /** Drops everything remembered about [accountId]. */
    fun forget(accountId: String) {
        spreadsheetIds.remove(accountId)
        lostSheets.remove(accountId)
        states.remove(accountId)
    }

    /** Reads all notes of [accountId]. A missing spreadsheet is an empty result; nothing is created. */
    suspend fun load(accountId: String): Unit = mutex.withLock { loadLocked(accountId) }

    /**
     * Stores [text] as the note of [event]; blank text clears the note.
     *
     * @throws GoogleApiException if Google cannot be reached or rejects the call.
     * @throws NotesUnavailableException if the sheet's layout is not recognised.
     * @throws IllegalArgumentException if [text] is longer than a cell can hold.
     */
    suspend fun save(accountId: String, event: CalendarEvent, text: String): SaveResult = mutex.withLock {
        require(text.length <= Note.MAX_LENGTH) { "A note can be at most ${Note.MAX_LENGTH} characters long" }
        // A sheet that has gone since the last load is replaced by whatever exists now before anything is written.
        if (stateFlow(accountId).value is NotesState.NotLoaded || !knownSheetAvailable(accountId)) loadLocked(accountId)
        if (stateFlow(accountId).value is NotesState.Unavailable) throw NotesUnavailableException()

        try {
            write(accountId, event, text)
        } catch (_: GoogleApiException.NotFound) {
            // The spreadsheet was deleted between the check above and the write: start over.
            spreadsheetIds.remove(accountId)
            lostSheets += accountId
            loadLocked(accountId)
            if (stateFlow(accountId).value is NotesState.Unavailable) throw NotesUnavailableException()
            write(accountId, event, text)
        }
        SaveResult(createdNewSheet = spreadsheetIds.containsKey(accountId) && lostSheets.remove(accountId))
    }

    /**
     * Stores [text] as what a new note of [accountId] starts with, for all of the account's devices; blank text
     * removes the template.
     *
     * @throws GoogleApiException if Google cannot be reached or rejects the call.
     * @throws NotesUnavailableException if the sheet's layout is not recognised.
     * @throws IllegalArgumentException if [text] is longer than a cell can hold.
     */
    suspend fun saveTemplate(accountId: String, text: String): SaveResult = mutex.withLock {
        require(text.length <= Note.MAX_LENGTH) { "A template can be at most ${Note.MAX_LENGTH} characters long" }
        if (stateFlow(accountId).value is NotesState.NotLoaded || !knownSheetAvailable(accountId)) loadLocked(accountId)
        if (stateFlow(accountId).value is NotesState.Unavailable) throw NotesUnavailableException()

        try {
            writeTemplate(accountId, text)
        } catch (_: GoogleApiException.NotFound) {
            spreadsheetIds.remove(accountId)
            lostSheets += accountId
            loadLocked(accountId)
            if (stateFlow(accountId).value is NotesState.Unavailable) throw NotesUnavailableException()
            writeTemplate(accountId, text)
        }
        SaveResult(createdNewSheet = spreadsheetIds.containsKey(accountId) && lostSheets.remove(accountId))
    }

    private suspend fun writeTemplate(accountId: String, text: String) {
        val stored = if (text.isBlank()) "" else text
        val (spreadsheetId, _) = readyForWriting(accountId, createIfMissing = stored.isNotEmpty()) ?: return
        var names = readRows(accountId, spreadsheetId, SheetSettings.NAMES_RANGE)
        if (names == null) {
            if (stored.isEmpty()) return
            sheets.batchUpdate(accountId, spreadsheetId, listOf(addSettingsTabRequest()))
            sheets.writeRow(accountId, spreadsheetId, SheetSettings.HEADER_RANGE, SheetSettings.HEADER)
            names = listOf(listOf(SheetSettings.HEADER.first()))
        }
        val rowNumber = SheetSettings.rowNumber(names, SheetSettings.NOTE_TEMPLATE)
        sheets.writeRow(accountId, spreadsheetId, SheetSettings.rowRange(rowNumber), listOf(SheetSettings.NOTE_TEMPLATE, stored))

        val flow = stateFlow(accountId)
        val current = flow.value as? NotesState.Loaded
        flow.value = NotesState.Loaded(current?.notes.orEmpty(), current?.loadedAt ?: clock.now(), stored)
    }

    /**
     * The spreadsheet of [accountId] with its "Notes" tab in place, and the event ids that tab holds. The file is
     * created if there is none and [createIfMissing] is set; otherwise the result is then `null`.
     */
    private suspend fun readyForWriting(accountId: String, createIfMissing: Boolean): Pair<String, List<List<String>>>? {
        var spreadsheetId = locate(accountId)
        var eventIds: List<List<String>>? = null
        if (spreadsheetId == null) {
            if (!createIfMissing) return null
            spreadsheetId = drive.createNotesFile(accountId).id
            // Remembered before it is initialised, so that a retry after a failure continues with this file.
            spreadsheetIds[accountId] = spreadsheetId
        } else {
            // Looked up immediately before writing; see docs/architecture.md, "Concurrency".
            eventIds = readRows(accountId, spreadsheetId, NoteRowCodec.EVENT_ID_RANGE)
        }
        if (eventIds == null) {
            // No "Notes" tab: the file is new, or an earlier save failed between creating and initialising it.
            if (!initialiseIfUntouched(accountId, spreadsheetId)) throw NotesUnavailableException()
            eventIds = emptyList()
        }
        return spreadsheetId to eventIds
    }

    private suspend fun write(accountId: String, event: CalendarEvent, text: String) {
        val blank = text.isBlank()
        val (spreadsheetId, eventIds) = readyForWriting(accountId, createIfMissing = !blank) ?: return

        val index = eventIds.indexOfLast { it.firstOrNull()?.trim() == event.id }
        val now = clock.now()
        val row = NoteRowCodec.encode(event, if (blank) "" else text, now, zone)
        when {
            index >= 0 -> sheets.writeRow(accountId, spreadsheetId, NoteRowCodec.rowRange(index + NoteRowCodec.FIRST_DATA_ROW), row)
            !blank -> sheets.appendRow(accountId, spreadsheetId, NoteRowCodec.APPEND_RANGE, row)
        }

        val flow = stateFlow(accountId)
        val current = (flow.value as? NotesState.Loaded)?.notes.orEmpty()
        val updated = if (blank) current - event.id else current + (event.id to Note(event.id, text, Instant.fromEpochSeconds(now.epochSeconds)))
        val loaded = flow.value as? NotesState.Loaded
        flow.value = NotesState.Loaded(updated, loaded?.loadedAt ?: now, loaded?.template.orEmpty())
    }

    private suspend fun loadLocked(accountId: String) {
        val flow = stateFlow(accountId)
        knownSheetAvailable(accountId)
        var spreadsheetId = locate(accountId)
        var rows: List<List<String>>? = emptyList()
        if (spreadsheetId != null) {
            try {
                rows = readRows(accountId, spreadsheetId, NoteRowCodec.ALL_ROWS_RANGE)
            } catch (_: GoogleApiException.NotFound) {
                // The spreadsheet went between the check and the read; look once more in case another one exists.
                spreadsheetIds.remove(accountId)
                lostSheets += accountId
                spreadsheetId = locate(accountId)
                rows = if (spreadsheetId != null) readRows(accountId, spreadsheetId, NoteRowCodec.ALL_ROWS_RANGE) else emptyList()
            }
        }
        if (spreadsheetId == null) {
            flow.value = NotesState.Loaded(emptyMap(), clock.now())
            return
        }
        if (rows == null) {
            if (initialiseIfUntouched(accountId, spreadsheetId)) flow.value = NotesState.Loaded(emptyMap(), clock.now())
            return
        }
        if (rows.isEmpty()) {
            // Created but never initialised, e.g. the app was closed between the two steps.
            initialise(accountId, spreadsheetId)
            flow.value = NotesState.Loaded(emptyMap(), clock.now())
            return
        }
        if (!NoteRowCodec.isHeader(rows.first())) {
            flow.value = NotesState.Unavailable(NotesProblem.UNRECOGNISED_LAYOUT, sheetUrlOf(spreadsheetId))
            return
        }
        // Later rows replace earlier ones; a later blank row clears an earlier note for the same event.
        val notes = mutableMapOf<String, Note>()
        rows.drop(1).forEach { row ->
            val eventId = row.getOrElse(NoteRowCodec.COLUMN_EVENT_ID) { "" }.trim()
            if (eventId.isNotEmpty()) {
                val note = NoteRowCodec.decode(row)
                if (note == null) notes.remove(eventId) else notes[eventId] = note
            }
        }
        val settings = readRows(accountId, spreadsheetId, SheetSettings.ALL_ROWS_RANGE).orEmpty()
        flow.value = NotesState.Loaded(notes, clock.now(), SheetSettings.value(settings, SheetSettings.NOTE_TEMPLATE))
    }

    /** The rows of [range], or `null` if the spreadsheet has no tab of the name the range starts with. */
    private suspend fun readRows(accountId: String, spreadsheetId: String, range: String): List<List<String>>? = try {
        sheets.readRange(accountId, spreadsheetId, range)
    } catch (e: GoogleApiException.Unexpected) {
        // The Sheets API answers 400 "Unable to parse range" for a tab that does not exist.
        if (e.status == BAD_REQUEST) null else throw e
    }

    /**
     * Deals with a spreadsheet that has no "Notes" tab. An untouched first tab means the file was never initialised,
     * so it is initialised now; anything else was arranged by hand, must not be overwritten and makes notes unavailable.
     *
     * @return whether the spreadsheet is now ready for notes.
     */
    private suspend fun initialiseIfUntouched(accountId: String, spreadsheetId: String): Boolean {
        if (sheets.readRange(accountId, spreadsheetId, NoteRowCodec.FIRST_TAB_HEADER_RANGE).isNotEmpty()) {
            stateFlow(accountId).value = NotesState.Unavailable(NotesProblem.UNRECOGNISED_LAYOUT, sheetUrlOf(spreadsheetId))
            return false
        }
        initialise(accountId, spreadsheetId)
        return true
    }

    /**
     * Checks that the remembered spreadsheet still exists and is not in the trash, and forgets it otherwise. Drive is
     * asked because the Sheets API is not relied on to refuse a spreadsheet that has been moved to the trash.
     *
     * @return `false` if a remembered spreadsheet has just been forgotten.
     */
    private suspend fun knownSheetAvailable(accountId: String): Boolean {
        val known = spreadsheetIds[accountId] ?: return true
        if (drive.isAvailable(accountId, known)) return true
        spreadsheetIds.remove(accountId)
        lostSheets += accountId
        return false
    }

    private suspend fun locate(accountId: String): String? {
        spreadsheetIds[accountId]?.let { return it }
        val found = drive.findNotesFiles(accountId).firstOrNull()?.id
        if (found != null) {
            spreadsheetIds[accountId] = found
            // An existing spreadsheet takes the place of the lost one, so nothing new will be created.
            lostSheets.remove(accountId)
        }
        return found
    }

    private suspend fun initialise(accountId: String, spreadsheetId: String) {
        val sheetId = sheets.firstSheetId(accountId, spreadsheetId)
        sheets.batchUpdate(accountId, spreadsheetId, initialisationRequests(sheetId))
    }

    private fun stateFlow(accountId: String): MutableStateFlow<NotesState> =
        states.getOrPut(accountId) { MutableStateFlow(NotesState.NotLoaded) }

    companion object {
        fun sheetUrlOf(spreadsheetId: String): String = "https://docs.google.com/spreadsheets/d/$spreadsheetId"

        private const val BAD_REQUEST = 400
        private val COLUMN_WIDTHS = listOf(200, 240, 480, 180, 280, 260)

        /** Adds the tab that holds what an account's devices share besides the notes. */
        fun addSettingsTabRequest(): JsonObject = buildJsonObject {
            putJsonObject("addSheet") {
                putJsonObject("properties") {
                    put("title", SheetSettings.SHEET_TITLE)
                    putJsonObject("gridProperties") { put("frozenRowCount", 1) }
                }
            }
        }

        /** One atomic batch that names the tab, writes the header and makes the sheet pleasant to read by hand. */
        fun initialisationRequests(sheetId: Int): List<JsonObject> = buildList {
            add(
                buildJsonObject {
                    putJsonObject("updateSheetProperties") {
                        putJsonObject("properties") {
                            put("sheetId", sheetId)
                            put("title", NoteRowCodec.SHEET_TITLE)
                            putJsonObject("gridProperties") { put("frozenRowCount", 1) }
                        }
                        put("fields", "title,gridProperties.frozenRowCount")
                    }
                },
            )
            add(
                buildJsonObject {
                    putJsonObject("updateCells") {
                        putJsonObject("start") {
                            put("sheetId", sheetId)
                            put("rowIndex", 0)
                            put("columnIndex", 0)
                        }
                        putJsonArray("rows") {
                            add(
                                buildJsonObject {
                                    put(
                                        "values",
                                        buildJsonArray {
                                            NoteRowCodec.HEADER.forEach { title ->
                                                add(
                                                    buildJsonObject {
                                                        putJsonObject("userEnteredValue") { put("stringValue", title) }
                                                        putJsonObject("userEnteredFormat") {
                                                            putJsonObject("textFormat") { put("bold", true) }
                                                        }
                                                    },
                                                )
                                            }
                                        },
                                    )
                                },
                            )
                        }
                        put("fields", "userEnteredValue,userEnteredFormat.textFormat.bold")
                    }
                },
            )
            add(
                buildJsonObject {
                    putJsonObject("repeatCell") {
                        putJsonObject("range") {
                            put("sheetId", sheetId)
                            put("startColumnIndex", 0)
                            put("endColumnIndex", NoteRowCodec.HEADER.size)
                        }
                        putJsonObject("cell") {
                            putJsonObject("userEnteredFormat") {
                                put("verticalAlignment", "TOP")
                                put("wrapStrategy", "WRAP")
                                putJsonObject("numberFormat") { put("type", "TEXT") }
                            }
                        }
                        put("fields", "userEnteredFormat.verticalAlignment,userEnteredFormat.wrapStrategy,userEnteredFormat.numberFormat")
                    }
                },
            )
            COLUMN_WIDTHS.forEachIndexed { column, width ->
                add(
                    buildJsonObject {
                        putJsonObject("updateDimensionProperties") {
                            putJsonObject("range") {
                                put("sheetId", sheetId)
                                put("dimension", "COLUMNS")
                                put("startIndex", column)
                                put("endIndex", column + 1)
                            }
                            putJsonObject("properties") { put("pixelSize", width) }
                            put("fields", "pixelSize")
                        }
                    },
                )
            }
            add(
                buildJsonObject {
                    putJsonObject("addProtectedRange") {
                        putJsonObject("protectedRange") {
                            putJsonObject("range") { put("sheetId", sheetId) }
                            put("description", "Managed by CalenCue. Editing by hand can misplace notes.")
                            put("warningOnly", true)
                        }
                    }
                },
            )
        }
    }
}
