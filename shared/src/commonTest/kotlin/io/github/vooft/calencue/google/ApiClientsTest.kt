package io.github.vooft.calencue.google

import io.github.vooft.calencue.testing.TestAccount
import io.github.vooft.calencue.testing.accountManagerWith
import io.github.vooft.calencue.testing.bodyText
import io.github.vooft.calencue.testing.mockClient
import io.github.vooft.calencue.testing.respondJson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Instant

class ApiClientsTest : FunSpec({
    val id = TestAccount.id

    suspend fun http(requests: MutableList<HttpRequestData>, handler: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        GoogleHttp(
            mockClient { request ->
                requests += request
                handler(request)
            },
            accountManagerWith(TestAccount),
            AppJson,
        )

    test("the calendar list is read across pages") {
        val requests = mutableListOf<HttpRequestData>()
        val api = KtorCalendarApi(
            http(requests) { request ->
                if (request.url.parameters["pageToken"] == null) {
                    respondJson("""{"items":[{"id":"a","summary":"A","accessRole":"owner","primary":true,"selected":true}],"nextPageToken":"p2"}""")
                } else {
                    respondJson("""{"items":[{"id":"b","summaryOverride":"B","backgroundColor":"#16a765","unknownField":1}]}""")
                }
            },
        )

        api.listCalendars(id) shouldBe listOf(
            CalendarListEntryDto(id = "a", summary = "A", accessRole = "owner", primary = true, selected = true),
            CalendarListEntryDto(id = "b", summaryOverride = "B", backgroundColor = "#16a765"),
        )
        requests.size shouldBe 2
        requests[0].url.encodedPath shouldBe "/calendar/v3/users/me/calendarList"
        requests[1].url.parameters["pageToken"] shouldBe "p2"
    }

    test("events are requested as expanded occurrences for the range, across pages") {
        val requests = mutableListOf<HttpRequestData>()
        val api = KtorCalendarApi(
            http(requests) { request ->
                if (request.url.parameters["pageToken"] == null) {
                    respondJson(
                        """{"items":[{"id":"e1","summary":"One","start":{"dateTime":"2026-12-29T15:00:00+01:00"},""" +
                            """"end":{"dateTime":"2026-12-29T16:00:00+01:00"},"attendees":[{"self":true,"responseStatus":"accepted"}]}],""" +
                            """"nextPageToken":"next"}""",
                    )
                } else {
                    respondJson("""{"items":[{"id":"e2","start":{"date":"2026-12-30"},"end":{"date":"2026-12-31"}}]}""")
                }
            },
        )

        val events =
            api.listEvents(id, "en.usa#holiday@group.v.calendar.google.com", Instant.parse("2026-12-28T00:00:00Z"), Instant.parse("2027-01-04T00:00:00Z"))

        events.map { it.id } shouldBe listOf("e1", "e2")
        events[0].start shouldBe EventDateDto(dateTime = "2026-12-29T15:00:00+01:00")
        events[0].attendees shouldBe listOf(AttendeeDto(self = true, responseStatus = "accepted"))
        events[1].end shouldBe EventDateDto(date = "2026-12-31")

        val first = requests[0].url
        first.encodedPath shouldBe "/calendar/v3/calendars/en.usa%23holiday%40group.v.calendar.google.com/events"
        first.parameters["timeMin"] shouldBe "2026-12-28T00:00:00Z"
        first.parameters["timeMax"] shouldBe "2027-01-04T00:00:00Z"
        first.parameters["singleEvents"] shouldBe "true"
        first.parameters["orderBy"] shouldBe "startTime"
        first.parameters.getAll("eventTypes") shouldBe KtorCalendarApi.EVENT_TYPES
        requests[1].url.parameters["pageToken"] shouldBe "next"
    }

    test("a file is available unless it is in the trash or gone") {
        val requests = mutableListOf<HttpRequestData>()
        val api = KtorDriveApi(
            http(requests) { request ->
                when (request.url.encodedPath.substringAfterLast('/')) {
                    "present" -> respondJson("""{"trashed":false}""")
                    "binned" -> respondJson("""{"trashed":true}""")
                    else -> respondJson("{}", HttpStatusCode.NotFound)
                }
            },
        )

        api.isAvailable(id, "present") shouldBe true
        api.isAvailable(id, "binned") shouldBe false
        api.isAvailable(id, "gone") shouldBe false
        requests[0].url.toString() shouldBe "https://www.googleapis.com/drive/v3/files/present?fields=trashed"
    }

    test("the notes file is found by its app properties and created with them") {
        val requests = mutableListOf<HttpRequestData>()
        val api = KtorDriveApi(
            http(requests) { request ->
                if (request.method == HttpMethod.Get) {
                    respondJson("""{"files":[{"id":"old","name":"CalenCue notes","createdTime":"2026-01-01T00:00:00Z"},{"id":"new"}]}""")
                } else {
                    respondJson("""{"id":"created","name":"CalenCue notes"}""")
                }
            },
        )

        api.findNotesFiles(id).map { it.id } shouldBe listOf("old", "new")
        requests[0].url.parameters["q"] shouldBe
            "appProperties has { key='calencue' and value='notes' } and mimeType='application/vnd.google-apps.spreadsheet' and trashed=false"
        requests[0].url.parameters["orderBy"] shouldBe "createdTime"

        api.createNotesFile(id).id shouldBe "created"
        val body = AppJson.decodeFromString<JsonObject>(requests[1].bodyText())
        body.getValue("name").jsonPrimitive.content shouldBe "CalenCue notes"
        body.getValue("mimeType").jsonPrimitive.content shouldBe "application/vnd.google-apps.spreadsheet"
        body.getValue("appProperties").jsonObject.mapValues { it.value.jsonPrimitive.content } shouldBe mapOf("calencue" to "notes", "schema" to "1")
    }

    test("sheet values are read as text whatever their JSON type") {
        val requests = mutableListOf<HttpRequestData>()
        val api = KtorSheetsApi(http(requests) { respondJson("""{"range":"Notes!A1:F3","values":[["a",1,true],[],["x",null,2.5]]}""") })

        api.readRange(id, "sheet/1", "Notes!A1:F") shouldBe listOf(listOf("a", "1", "true"), emptyList(), listOf("x", "", "2.5"))
        requests[0].url.encodedPath shouldBe "/v4/spreadsheets/sheet%2F1/values/Notes%21A1%3AF"
        requests[0].url.parameters["valueRenderOption"] shouldBe "UNFORMATTED_VALUE"
        requests[0].url.parameters["majorDimension"] shouldBe "ROWS"
    }

    test("an empty sheet has no values") {
        val api = KtorSheetsApi(http(mutableListOf()) { respondJson("""{"range":"Notes!A1:F1000"}""") })
        api.readRange(id, "s", "Notes!A1:F") shouldBe emptyList()
    }

    test("rows are written and appended raw") {
        val requests = mutableListOf<HttpRequestData>()
        val api = KtorSheetsApi(http(requests) { respondJson("{}") })

        api.writeRow(id, "s", "Notes!A5:F5", listOf("=1+1", "b"))
        api.appendRow(id, "s", "Notes!A:F", listOf("c"))

        requests[0].method shouldBe HttpMethod.Put
        requests[0].url.encodedPath shouldBe "/v4/spreadsheets/s/values/Notes%21A5%3AF5"
        requests[0].url.parameters["valueInputOption"] shouldBe "RAW"
        requests[0].bodyText() shouldBe """{"values":[["=1+1","b"]]}"""

        requests[1].method shouldBe HttpMethod.Post
        requests[1].url.encodedPath shouldBe "/v4/spreadsheets/s/values/Notes%21A%3AF:append"
        requests[1].url.parameters["valueInputOption"] shouldBe "RAW"
        requests[1].url.parameters["insertDataOption"] shouldBe "INSERT_ROWS"
        requests[1].bodyText() shouldBe """{"values":[["c"]]}"""
    }

    test("batch updates and the first sheet id") {
        val requests = mutableListOf<HttpRequestData>()
        val api = KtorSheetsApi(
            http(requests) { request ->
                if (request.method == HttpMethod.Get) respondJson("""{"sheets":[{"properties":{"sheetId":42,"title":"Лист1"}}]}""") else respondJson("{}")
            },
        )

        api.firstSheetId(id, "s") shouldBe 42
        api.batchUpdate(id, "s", listOf(buildJsonObject { put("x", 1) }))

        requests[1].url.encodedPath shouldBe "/v4/spreadsheets/s:batchUpdate"
        AppJson.decodeFromString<JsonObject>(requests[1].bodyText()).getValue("requests").jsonArray.size shouldBe 1
    }
})
