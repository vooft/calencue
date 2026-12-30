package io.github.vooft.calencue.google

import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.Serializable

@Serializable
data class DriveFileDto(val id: String, val name: String? = null, val createdTime: String? = null)

/** Access to the notes spreadsheet file in Google Drive. Limited by the `drive.file` scope to files the app created. */
interface DriveApi {
    /** The account's notes spreadsheets that are not in the trash, oldest first. Normally zero or one. */
    suspend fun findNotesFiles(accountId: String): List<DriveFileDto>

    /** Creates an empty notes spreadsheet in the root of My Drive, marked so that [findNotesFiles] finds it. */
    suspend fun createNotesFile(accountId: String): DriveFileDto

    /** Whether the file [fileId] still exists and is not in the trash. */
    suspend fun isAvailable(accountId: String, fileId: String): Boolean
}

class KtorDriveApi(private val http: GoogleHttp) : DriveApi {
    override suspend fun findNotesFiles(accountId: String): List<DriveFileDto> =
        http.requestJson<FileList>(accountId) {
            method = HttpMethod.Get
            url(FILES_URL)
            parameter("q", FIND_QUERY)
            parameter("orderBy", "createdTime")
            parameter("spaces", "drive")
            parameter("fields", "files(id,name,createdTime)")
        }.files

    override suspend fun createNotesFile(accountId: String): DriveFileDto =
        http.requestJson<DriveFileDto>(accountId) {
            method = HttpMethod.Post
            url(FILES_URL)
            parameter("fields", "id,name,createdTime")
            contentType(ContentType.Application.Json)
            setBody(CreateFile(NOTES_FILE_NAME, SPREADSHEET_MIME_TYPE, mapOf(MARKER_KEY to MARKER_VALUE, SCHEMA_KEY to SCHEMA_VERSION)))
        }

    override suspend fun isAvailable(accountId: String, fileId: String): Boolean = try {
        !http.requestJson<FileStatus>(accountId) {
            method = HttpMethod.Get
            url("$FILES_URL/${encodePathSegment(fileId)}")
            parameter("fields", "trashed")
        }.trashed
    } catch (_: GoogleApiException.NotFound) {
        false
    }

    @Serializable
    private data class FileStatus(val trashed: Boolean = false)

    @Serializable
    private data class FileList(val files: List<DriveFileDto> = emptyList())

    @Serializable
    private data class CreateFile(val name: String, val mimeType: String, val appProperties: Map<String, String>)

    companion object {
        const val FILES_URL = "https://www.googleapis.com/drive/v3/files"
        const val NOTES_FILE_NAME = "CalenCue notes"
        const val SPREADSHEET_MIME_TYPE = "application/vnd.google-apps.spreadsheet"

        /** `appProperties` are private to the OAuth project and survive renaming or moving the file. */
        const val MARKER_KEY = "calencue"
        const val MARKER_VALUE = "notes"
        const val SCHEMA_KEY = "schema"
        const val SCHEMA_VERSION = "1"

        const val FIND_QUERY =
            "appProperties has { key='$MARKER_KEY' and value='$MARKER_VALUE' } " +
                "and mimeType='$SPREADSHEET_MIME_TYPE' and trashed=false"
    }
}
