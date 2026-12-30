package io.github.vooft.calencue.google

import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Access to the cells of a Google Sheet. Ranges are in A1 notation, e.g. `Notes!A2:F`. */
interface SheetsApi {
    /** The numeric id of the spreadsheet's first tab. */
    suspend fun firstSheetId(accountId: String, spreadsheetId: String): Int

    /** Applies [requests] atomically. */
    suspend fun batchUpdate(accountId: String, spreadsheetId: String, requests: List<JsonObject>)

    /** Cell values as text, row by row. Trailing empty cells and rows are omitted, as by the API. */
    suspend fun readRange(accountId: String, spreadsheetId: String, range: String): List<List<String>>

    /** Overwrites the cells of [range] with [row], stored exactly as given. */
    suspend fun writeRow(accountId: String, spreadsheetId: String, range: String, row: List<String>)

    /** Appends [row] after the last row of the table found in [range]. */
    suspend fun appendRow(accountId: String, spreadsheetId: String, range: String, row: List<String>)
}

class KtorSheetsApi(private val http: GoogleHttp) : SheetsApi {
    override suspend fun firstSheetId(accountId: String, spreadsheetId: String): Int =
        http.requestJson<Spreadsheet>(accountId) {
            method = HttpMethod.Get
            url(spreadsheetUrl(spreadsheetId))
            parameter("fields", "sheets.properties(sheetId,title)")
        }.sheets.firstOrNull()?.properties?.sheetId ?: 0

    override suspend fun batchUpdate(accountId: String, spreadsheetId: String, requests: List<JsonObject>) {
        http.request(accountId) {
            method = HttpMethod.Post
            url("${spreadsheetUrl(spreadsheetId)}:batchUpdate")
            contentType(ContentType.Application.Json)
            setBody(BatchUpdate(requests))
        }
    }

    override suspend fun readRange(accountId: String, spreadsheetId: String, range: String): List<List<String>> =
        http.requestJson<ValueRange>(accountId) {
            method = HttpMethod.Get
            url(valuesUrl(spreadsheetId, range))
            parameter("majorDimension", "ROWS")
            parameter("valueRenderOption", "UNFORMATTED_VALUE")
        }.values.map { row -> row.map(::cellText) }

    override suspend fun writeRow(accountId: String, spreadsheetId: String, range: String, row: List<String>) {
        http.request(accountId) {
            method = HttpMethod.Put
            url(valuesUrl(spreadsheetId, range))
            parameter("valueInputOption", "RAW")
            contentType(ContentType.Application.Json)
            setBody(RowValues(listOf(row)))
        }
    }

    override suspend fun appendRow(accountId: String, spreadsheetId: String, range: String, row: List<String>) {
        http.request(accountId) {
            method = HttpMethod.Post
            url("${valuesUrl(spreadsheetId, range)}:append")
            parameter("valueInputOption", "RAW")
            parameter("insertDataOption", "INSERT_ROWS")
            contentType(ContentType.Application.Json)
            setBody(RowValues(listOf(row)))
        }
    }

    private fun spreadsheetUrl(spreadsheetId: String) = "$BASE_URL/${encodePathSegment(spreadsheetId)}"

    private fun valuesUrl(spreadsheetId: String, range: String) = "${spreadsheetUrl(spreadsheetId)}/values/${encodePathSegment(range)}"

    /** A hand-edited cell may come back as a number or boolean; the app treats every cell as text. */
    private fun cellText(cell: JsonElement): String = when (cell) {
        is JsonNull -> ""
        is JsonPrimitive -> cell.content
        else -> cell.toString()
    }

    @Serializable
    private data class Spreadsheet(val sheets: List<Sheet> = emptyList())

    @Serializable
    private data class Sheet(val properties: SheetProperties? = null)

    @Serializable
    private data class SheetProperties(val sheetId: Int = 0, val title: String? = null)

    @Serializable
    private data class BatchUpdate(val requests: List<JsonObject>)

    @Serializable
    private data class ValueRange(val values: List<List<JsonElement>> = emptyList())

    @Serializable
    private data class RowValues(val values: List<List<String>>)

    companion object {
        const val BASE_URL = "https://sheets.googleapis.com/v4/spreadsheets"
    }
}
