package io.github.vooft.calencue.google

import io.ktor.client.request.parameter
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class CalendarListEntryDto(
    val id: String,
    val summary: String? = null,
    val summaryOverride: String? = null,
    val backgroundColor: String? = null,
    val accessRole: String? = null,
    val primary: Boolean = false,
    val selected: Boolean = false,
    val hidden: Boolean = false,
    val deleted: Boolean = false,
)

@Serializable
data class EventDateDto(val date: String? = null, val dateTime: String? = null)

@Serializable
data class AttendeeDto(val self: Boolean = false, val responseStatus: String? = null)

@Serializable
data class EventDto(
    val id: String,
    val status: String? = null,
    val summary: String? = null,
    val location: String? = null,
    val start: EventDateDto? = null,
    val end: EventDateDto? = null,
    val colorId: String? = null,
    val htmlLink: String? = null,
    val hangoutLink: String? = null,
    val attendees: List<AttendeeDto>? = null,
)

/** Read-only access to Google Calendar. */
interface CalendarApi {
    suspend fun listCalendars(accountId: String): List<CalendarListEntryDto>

    /** Event occurrences of [calendarId] overlapping [from]..[to], with recurring events expanded. */
    suspend fun listEvents(accountId: String, calendarId: String, from: Instant, to: Instant): List<EventDto>
}

class KtorCalendarApi(private val http: GoogleHttp) : CalendarApi {
    override suspend fun listCalendars(accountId: String): List<CalendarListEntryDto> {
        val result = mutableListOf<CalendarListEntryDto>()
        var pageToken: String? = null
        do {
            val page = http.requestJson<CalendarListPage>(accountId) {
                method = HttpMethod.Get
                url("$BASE_URL/users/me/calendarList")
                parameter("maxResults", 250)
                parameter("fields", CALENDAR_FIELDS)
                pageToken?.let { parameter("pageToken", it) }
            }
            result += page.items
            pageToken = page.nextPageToken
        } while (pageToken != null)
        return result
    }

    override suspend fun listEvents(accountId: String, calendarId: String, from: Instant, to: Instant): List<EventDto> {
        val result = mutableListOf<EventDto>()
        var pageToken: String? = null
        do {
            val page = http.requestJson<EventsPage>(accountId) {
                method = HttpMethod.Get
                url("$BASE_URL/calendars/${encodePathSegment(calendarId)}/events")
                parameter("timeMin", from.toString())
                parameter("timeMax", to.toString())
                parameter("singleEvents", true)
                parameter("orderBy", "startTime")
                parameter("maxResults", 2500)
                EVENT_TYPES.forEach { parameter("eventTypes", it) }
                parameter("fields", EVENT_FIELDS)
                pageToken?.let { parameter("pageToken", it) }
            }
            result += page.items
            pageToken = page.nextPageToken
        } while (pageToken != null)
        return result
    }

    @Serializable
    private data class CalendarListPage(val items: List<CalendarListEntryDto> = emptyList(), val nextPageToken: String? = null)

    @Serializable
    private data class EventsPage(val items: List<EventDto> = emptyList(), val nextPageToken: String? = null)

    companion object {
        const val BASE_URL = "https://www.googleapis.com/calendar/v3"

        /** Everything except working-location entries, which are not events the user attends. */
        val EVENT_TYPES = listOf("default", "focusTime", "outOfOffice", "fromGmail", "birthday")

        private const val CALENDAR_FIELDS =
            "items(id,summary,summaryOverride,backgroundColor,accessRole,primary,selected,hidden,deleted),nextPageToken"
        private const val EVENT_FIELDS =
            "items(id,status,summary,location,start,end,colorId,htmlLink,hangoutLink,attendees(self,responseStatus)),nextPageToken"
    }
}
