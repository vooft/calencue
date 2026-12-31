package io.github.vooft.calencue.testing

import com.russhwolf.settings.MapSettings
import io.github.vooft.calencue.auth.AccountManager
import io.github.vooft.calencue.auth.FakeAuthenticator
import io.github.vooft.calencue.auth.SignInResult
import io.github.vooft.calencue.domain.Account
import io.github.vooft.calencue.domain.CalendarEvent
import io.github.vooft.calencue.domain.EventTime
import io.github.vooft.calencue.google.AppJson
import io.github.vooft.calencue.google.CalendarApi
import io.github.vooft.calencue.google.CalendarListEntryDto
import io.github.vooft.calencue.google.DriveApi
import io.github.vooft.calencue.google.DriveFileDto
import io.github.vooft.calencue.google.EventDto
import io.github.vooft.calencue.google.GoogleApiException
import io.github.vooft.calencue.google.SheetsApi
import io.github.vooft.calencue.settings.AppSettings
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val TestAccount = Account("acc-1", "me@example.com", "Me")
val OtherAccount = Account("acc-2", "me@work.example", "Me at work")

/** An account manager with [accounts] signed in; the first one is active. */
suspend fun accountManagerWith(vararg accounts: Account, authenticator: FakeAuthenticator = FakeAuthenticator()): AccountManager {
    val manager = AccountManager(authenticator, AppSettings(MapSettings(), AppJson))
    accounts.forEach {
        authenticator.nextSignIn = SignInResult.Success(it)
        manager.addAccount()
    }
    accounts.firstOrNull()?.let { manager.switchTo(it.id) }
    return manager
}

fun timedEvent(id: String, start: String, end: String, calendarId: String = "cal", title: String = id) = CalendarEvent(
    id = id,
    calendarId = calendarId,
    title = title,
    time = EventTime.Timed(Instant.parse(start), Instant.parse(end)),
    color = 0xFF039BE5,
)

fun allDayEvent(id: String, start: String, endExclusive: String, calendarId: String = "cal") = CalendarEvent(
    id = id,
    calendarId = calendarId,
    title = id,
    time = EventTime.AllDay(LocalDate.parse(start), LocalDate.parse(endExclusive)),
    color = 0xFF039BE5,
)

class FakeCalendarApi : CalendarApi {
    val calendars = mutableMapOf<String, List<CalendarListEntryDto>>()
    val events = mutableMapOf<String, List<EventDto>>()
    val failingCalendars = mutableMapOf<String, Exception>()
    var calendarListFailure: Exception? = null
    val eventRequests = mutableListOf<String>()
    val eventRanges = mutableListOf<Pair<Instant, Instant>>()
    var calendarListRequests = 0

    /** Runs before each events request, e.g. to suspend the caller. */
    var beforeEvents: suspend (calendarId: String) -> Unit = {}

    override suspend fun listCalendars(accountId: String): List<CalendarListEntryDto> {
        calendarListRequests++
        calendarListFailure?.let { throw it }
        return calendars[accountId].orEmpty()
    }

    override suspend fun listEvents(accountId: String, calendarId: String, from: Instant, to: Instant): List<EventDto> {
        eventRequests += calendarId
        eventRanges += from to to
        beforeEvents(calendarId)
        failingCalendars[calendarId]?.let { throw it }
        return events[calendarId].orEmpty()
    }
}

class FakeDriveApi(private val sheets: FakeSheetsApi) : DriveApi {
    /** Per account, oldest first. */
    val files = mutableMapOf<String, MutableList<DriveFileDto>>()
    /** Ids of files moved to the trash: hidden from Drive, while the fake Sheets API goes on serving them. */
    val trashed = mutableSetOf<String>()
    var findCalls = 0
    var created = 0

    override suspend fun findNotesFiles(accountId: String): List<DriveFileDto> {
        findCalls++
        return files[accountId].orEmpty().filterNot { it.id in sheets.deleted || it.id in trashed }
    }

    override suspend fun isAvailable(accountId: String, fileId: String): Boolean =
        files[accountId].orEmpty().any { it.id == fileId } && fileId !in sheets.deleted && fileId !in trashed

    override suspend fun createNotesFile(accountId: String): DriveFileDto {
        val file = DriveFileDto(id = "sheet-${++created}", name = "CalenCue notes")
        files.getOrPut(accountId) { mutableListOf() } += file
        sheets.addSpreadsheet(file.id)
        return file
    }

    /** Registers an existing spreadsheet for [accountId]. */
    fun existing(accountId: String, id: String, vararg rows: List<String>, title: String = "Notes") {
        files.getOrPut(accountId) { mutableListOf() } += DriveFileDto(id = id)
        sheets.addSpreadsheet(id, title, rows.toList())
    }
}

/** An in-memory spreadsheet service that behaves like the Sheets API where the app depends on it. */
class FakeSheetsApi : SheetsApi {
    private val grids = mutableMapOf<String, MutableList<MutableList<String>>>()
    private val titles = mutableMapOf<String, String>()

    /** Tabs added after the first one, by spreadsheet id and tab title. */
    private val addedTabs = mutableMapOf<Pair<String, String>, MutableList<MutableList<String>>>()
    val deleted = mutableSetOf<String>()
    val batchUpdates = mutableListOf<Pair<String, List<JsonObject>>>()
    val operations = mutableListOf<String>()
    var failure: Exception? = null

    fun addSpreadsheet(id: String, title: String = "Sheet1", rows: List<List<String>> = emptyList()) {
        grids[id] = rows.map { it.toMutableList() }.toMutableList()
        titles[id] = title
    }

    fun rows(id: String): List<List<String>> = grids.getValue(id).map { it.toList() }

    fun title(id: String): String = titles.getValue(id)

    /** The rows of the tab called [title] that was added to [id], or `null` if there is none. */
    fun tabRows(id: String, title: String): List<List<String>>? = addedTabs[id to title]?.map { it.toList() }

    fun addTab(id: String, title: String, vararg rows: List<String>) {
        addedTabs[id to title] = rows.map { it.toMutableList() }.toMutableList()
    }

    private fun grid(id: String): MutableList<MutableList<String>> {
        failure?.let { throw it }
        if (id in deleted) throw GoogleApiException.NotFound()
        return grids[id] ?: throw GoogleApiException.NotFound()
    }

    override suspend fun firstSheetId(accountId: String, spreadsheetId: String): Int {
        grid(spreadsheetId)
        return FIRST_SHEET_ID
    }

    override suspend fun batchUpdate(accountId: String, spreadsheetId: String, requests: List<JsonObject>) {
        val grid = grid(spreadsheetId)
        batchUpdates += spreadsheetId to requests
        operations += "batchUpdate"
        requests.forEach { request ->
            request["updateSheetProperties"]?.jsonObject?.get("properties")?.jsonObject?.get("title")?.let {
                titles[spreadsheetId] = it.jsonPrimitive.content
            }
            request["addSheet"]?.jsonObject?.get("properties")?.jsonObject?.get("title")?.let {
                val title = it.jsonPrimitive.content
                if (title == titles[spreadsheetId] || (spreadsheetId to title) in addedTabs) throw GoogleApiException.Unexpected(400)
                addedTabs[spreadsheetId to title] = mutableListOf()
            }
            request["updateCells"]?.jsonObject?.get("rows")?.jsonArray?.firstOrNull()?.jsonObject?.get("values")?.jsonArray?.let { cells ->
                val header = cells.map { it.jsonObject.getValue("userEnteredValue").jsonObject.getValue("stringValue").jsonPrimitive.content }
                if (grid.isEmpty()) grid += header.toMutableList() else grid[0] = header.toMutableList()
            }
        }
    }

    override suspend fun readRange(accountId: String, spreadsheetId: String, range: String): List<List<String>> {
        grid(spreadsheetId)
        operations += "read $range"
        val parsed = parse(spreadsheetId, range)
        val grid = parsed.grid
        val lastRow = minOf(parsed.lastRow ?: grid.size, grid.size)
        val rows = (parsed.firstRow..lastRow).map { rowNumber ->
            val row = grid[rowNumber - 1]
            (parsed.firstColumn..parsed.lastColumn).map { row.getOrElse(it) { "" } }.dropLastWhile { it.isEmpty() }
        }
        return rows.dropLastWhile { it.isEmpty() }
    }

    override suspend fun writeRow(accountId: String, spreadsheetId: String, range: String, row: List<String>) {
        grid(spreadsheetId)
        operations += "write $range"
        val parsed = parse(spreadsheetId, range)
        val grid = parsed.grid
        while (grid.size < parsed.firstRow) grid += mutableListOf<String>()
        val target = grid[parsed.firstRow - 1]
        row.forEachIndexed { offset, value ->
            val column = parsed.firstColumn + offset
            while (target.size <= column) target += ""
            target[column] = value
        }
    }

    override suspend fun appendRow(accountId: String, spreadsheetId: String, range: String, row: List<String>) {
        grid(spreadsheetId)
        operations += "append $range"
        val grid = parse(spreadsheetId, range).grid
        while (grid.isNotEmpty() && grid.last().all { it.isEmpty() }) grid.removeAt(grid.lastIndex)
        grid += row.toMutableList()
    }

    private class ParsedRange(
        val grid: MutableList<MutableList<String>>,
        val firstColumn: Int,
        val lastColumn: Int,
        val firstRow: Int,
        val lastRow: Int?,
    )

    private fun parse(spreadsheetId: String, range: String): ParsedRange {
        val match = RANGE.matchEntire(range) ?: error("Unsupported range: $range")
        val (title, firstColumn, firstRow, lastColumn, lastRow) = match.destructured
        // The real API rejects ranges that name a tab which does not exist.
        val grid = when {
            title.isEmpty() || title == titles[spreadsheetId] -> grids.getValue(spreadsheetId)
            else -> addedTabs[spreadsheetId to title] ?: throw GoogleApiException.Unexpected(400)
        }
        return ParsedRange(
            grid = grid,
            firstColumn = firstColumn[0] - 'A',
            lastColumn = lastColumn[0] - 'A',
            firstRow = firstRow.toIntOrNull() ?: 1,
            lastRow = lastRow.toIntOrNull(),
        )
    }

    companion object {
        const val FIRST_SHEET_ID = 7
        private val RANGE = Regex("""^(?:(.+)!)?([A-Z])(\d*):([A-Z])(\d*)$""")
    }
}
