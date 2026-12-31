# CalenCue Components

Component-level specification for CalenCue v1. It turns the decisions in
[`architecture.md`](./architecture.md) into concrete modules, interfaces,
Google API calls and UI behaviour. Build order is in
[`implementation-plan.md`](./implementation-plan.md).

Code blocks are interface sketches that fix responsibilities and names. Exact
signatures may change during implementation.

---

## 1. Modules and Source Sets

| Gradle module | Role |
|---|---|
| `:shared` | Everything: UI, state, domain, Google clients, notes, auth logic |
| `:androidApp` | `MainActivity`, manifest, Koin start |
| `:desktopApp` | `main()`, window, Koin start |
| `:webApp` | `main()`, `index.html`, Koin start (Wasm) |
| `iosApp/` | Xcode project hosting the shared view controller |

Source sets in `:shared`:

| Source set | Contents |
|---|---|
| `commonMain` | All shared code |
| `androidMain` | Play services authenticator, Android settings factory, OkHttp engine, reminder alarms, receiver and worker |
| `iosMain` | `ASWebAuthenticationSession` adapter, Keychain settings, crypto primitives, Darwin engine, reminder notifications and background task |
| `jvmMain` | Loopback authenticator pieces, Preferences settings, crypto primitives, Java engine, reminder timer |
| `webMain` | Google Identity Services interop, `localStorage` settings (the `wasmJs` target) |
| `commonTest` | Kotest specs for everything in `commonMain` |

Base package: `io.github.vooft.calencue`.

| Package | Contents |
|---|---|
| `config` | Generated build configuration (OAuth client ids) |
| `domain` | Pure models: account, calendar, event, note, week |
| `auth` | Account manager, authenticator contract, PKCE flow, token store |
| `google` | HTTP client, API clients, DTOs, error mapping |
| `calendar` | Calendar repository (DTO to domain mapping, colours) |
| `notes` | Notes store, row codec, sheet initialisation |
| `refresh` | Refresh coordinator |
| `reminders` | Reminder plan, scheduler and the platform notifier contract |
| `settings` | Typed preferences |
| `ui` | Theme, icons, screens, view models |
| `ui.week` | Week layout engine and week view composables |
| `di` | Koin modules |

---

## 2. Library Stack

Versions are managed in `gradle/libs.versions.toml`.

| Area | Choice | Notes |
|---|---|---|
| Language and build | Kotlin 2.5, AGP 9.4, Gradle 9.9 | AGP is pinned to what the IDE supports |
| UI | Compose Multiplatform 1.13, Material 3 | Same UI on every target |
| State | `lifecycle-viewmodel-compose`, coroutines, `StateFlow` | One view model per screen area |
| HTTP | Ktor client 3.6 | OkHttp on Android, Darwin on iOS, Java on desktop, Js on web |
| JSON | kotlinx.serialization | `ignoreUnknownKeys = true`, `explicitNulls = false` |
| Date and time | kotlinx-datetime 0.9 with `kotlin.time.Instant` and `kotlin.time.Clock` | `Clock` is injected so tests control time |
| Preferences | Multiplatform Settings | A different `Settings` backend per platform |
| Dependency wiring | Koin | Constructor injection only; no Koin calls inside domain code |
| Tests | Kotest 6.3 (`FunSpec`, `shouldBe`), Ktor `MockEngine`, `kotlinx-coroutines-test` | Run on every target |
| Android auth | Google Play services auth | |
| Android background work | AndroidX WorkManager | Periodic refresh of reminders while the app is not open |

Deliberately not used:

| Not used | Reason |
|---|---|
| Navigation library | v1 has two top-level states and one overlay; a small state holder is enough |
| Third-party calendar widget | Cannot match Google Calendar and often lacks Wasm support |
| Google platform SDKs for Calendar, Drive, Sheets | REST through Ktor is shared across all targets |
| Local database | Online-only, nothing is persisted |
| Material icons artifact | A handful of icons are defined as `ImageVector`s in `ui.icons` |
| Own Markdown editor | `com.mohamedrejeb.richeditor:richeditor-compose` gives a formatted editor that reads and writes Markdown on every target |
| Logging library | A minimal `Logger` interface with a `println` implementation; on iOS it writes to the system log with `NSLog` |
| BuildKonfig or similar | A small Gradle task generates the configuration object |

---

## 3. Build Configuration (`config`)

OAuth client ids are read at build time and generated into a Kotlin object.

```kotlin
object BuildConfig {
    const val DESKTOP_CLIENT_ID: String
    const val DESKTOP_CLIENT_SECRET: String
    const val IOS_CLIENT_ID: String
    const val WEB_CLIENT_ID: String
}
```

Sources, in priority order: environment variables, then `local.properties`
(already ignored by git).

| `local.properties` key | Environment variable |
|---|---|
| `calencue.google.desktop.clientId` | `CALENCUE_GOOGLE_DESKTOP_CLIENT_ID` |
| `calencue.google.desktop.clientSecret` | `CALENCUE_GOOGLE_DESKTOP_CLIENT_SECRET` |
| `calencue.google.ios.clientId` | `CALENCUE_GOOGLE_IOS_CLIENT_ID` |
| `calencue.google.web.clientId` | `CALENCUE_GOOGLE_WEB_CLIENT_ID` |

Android needs no client id in code: Play services identifies the app by package
name and signing certificate, matched against the Android OAuth client in the
Google Cloud project.

Missing values do not fail the build. The app starts and shows a "Not
configured" screen naming the missing key, so a fresh clone and CI both build.

---

## 4. Domain Model (`domain`)

Pure Kotlin, no framework types, fully unit-tested.

```kotlin
data class Account(
    val id: String,          // Google "sub"
    val email: String,
    val displayName: String?,
    val pictureUrl: String?,
)

enum class CalendarGroup { MINE, OTHER }

data class CalendarInfo(
    val id: String,
    val name: String,          // summaryOverride ?: summary
    val color: Long,           // ARGB
    val group: CalendarGroup,
    val isPrimary: Boolean,
    val visibleByDefault: Boolean,
)

sealed interface EventTime {
    data class Timed(val start: Instant, val end: Instant) : EventTime
    data class AllDay(val start: LocalDate, val endExclusive: LocalDate) : EventTime
}

enum class ResponseStatus { ACCEPTED, TENTATIVE, NEEDS_ACTION }

data class CalendarEvent(
    val id: String,            // note key
    val calendarId: String,
    val title: String,
    val time: EventTime,
    val color: Long,           // event colour or calendar colour
    val location: String?,
    val htmlLink: String?,     // "Open in Google Calendar"
    val meetingLink: String?,
    val response: ResponseStatus,
)

data class Note(
    val eventId: String,
    val text: String,
    val updatedAt: Instant?,
)

data class Week(val firstDay: LocalDate) {
    val days: List<LocalDate>            // seven days
    fun next(): Week
    fun previous(): Week
    companion object { fun containing(date: LocalDate, weekStart: DayOfWeek): Week }
}
```

Rules that belong to the domain:

- A `Note` with blank text does not exist as far as the UI is concerned.
- `Week.containing` honours the configured first day of the week.
- A week's time range for event queries is local midnight of `firstDay` to
  local midnight seven days later, in the device time zone.

---

## 5. Authentication (`auth`)

### 5.1 Contracts

```kotlin
sealed interface SignInResult {
    data class Success(val account: Account) : SignInResult
    data class MissingScopes(val missing: Set<String>) : SignInResult
    data object Cancelled : SignInResult
    data class Failed(val message: String) : SignInResult
}

sealed interface TokenResult {
    data class Token(val value: String) : TokenResult
    data object NeedsSignIn : TokenResult      // user interaction required
    data class Failed(val cause: Throwable) : TokenResult   // e.g. offline
}

interface GoogleAuthenticator {
    /** Interactive. `loginHint` pre-selects an account when re-authorising. */
    suspend fun signIn(loginHint: String? = null): SignInResult

    /** Never shows UI. Returns a token valid for at least one more minute. */
    suspend fun accessToken(account: Account, forceRefresh: Boolean = false): TokenResult

    suspend fun signOut(account: Account)
}
```

Each platform provides one `GoogleAuthenticator` through Koin.

### 5.2 Account manager

```kotlin
enum class AccountStatus { READY, NEEDS_SIGN_IN }

data class AccountsState(
    val accounts: List<Account>,
    val activeAccountId: String?,
    val status: Map<String, AccountStatus>,
)

class AccountManager {
    val state: StateFlow<AccountsState>
    suspend fun addAccount(): SignInResult
    suspend fun reauthorise(accountId: String): SignInResult
    fun switchTo(accountId: String)
    suspend fun signOut(accountId: String)
    suspend fun tokenFor(accountId: String, forceRefresh: Boolean = false): TokenResult
}
```

Behaviour:

- Accounts and the active id are persisted in settings as JSON.
- Adding an account that is already present updates its profile and makes it
  active instead of duplicating it.
- `tokenFor` delegates to the authenticator. `NeedsSignIn` sets the account's
  status to `NEEDS_SIGN_IN`.
- Signing out the active account activates the next remaining account, or
  leads to the sign-in screen if none is left.

### 5.3 Shared PKCE flow (iOS and desktop)

`PkceAuthenticator` in `commonMain` implements `GoogleAuthenticator` using
three injected platform pieces:

```kotlin
interface AuthBrowser {
    /** Opens `authUrl`, suspends until Google redirects, returns the redirect URL. */
    suspend fun authorise(authUrl: String, redirectUri: String): String?
    /** The redirect URI to use for the next request. */
    suspend fun prepareRedirectUri(): String
}

interface PkceCrypto {
    fun randomBytes(count: Int): ByteArray
    fun sha256(input: ByteArray): ByteArray
}

interface TokenStore {
    fun load(accountId: String): StoredTokens?     // refresh token, access token, expiry
    fun save(accountId: String, tokens: StoredTokens)
    fun remove(accountId: String)
}
```

Sequence for `signIn`:

1. Generate a 32-byte verifier and a 16-byte `state`, both base64url without
   padding. The challenge is the base64url SHA-256 of the verifier.
2. Build the authorisation URL on
   `https://accounts.google.com/o/oauth2/v2/auth` with `client_id`,
   `redirect_uri`, `response_type=code`, the space-separated scopes,
   `code_challenge`, `code_challenge_method=S256`, `state`,
   `access_type=offline`, and `prompt=consent select_account` for a new account
   or `prompt=consent` with `login_hint` to re-authorise. Consent is always
   requested because Google returns a refresh token only when it is shown.
3. `AuthBrowser.authorise` returns the redirect URL. Reject it if `state`
   differs or an `error` parameter is present.
4. POST the code to `https://oauth2.googleapis.com/token` with
   `grant_type=authorization_code`, `code_verifier`, `client_id`,
   `redirect_uri`, and on desktop `client_secret`.
5. Check the returned `scope` against the required set.
6. Call userinfo, build the `Account`, save the tokens under its id.

`accessToken` returns the stored access token while it has more than 60
seconds left. Otherwise it POSTs `grant_type=refresh_token`. `invalid_grant`
yields `NeedsSignIn`; a network error yields `Failed`. Concurrent calls for the
same account share one refresh.

`signOut` POSTs the refresh token to `https://oauth2.googleapis.com/revoke`
(best effort) and removes the stored tokens.

### 5.4 Platform adapters

| Platform | `AuthBrowser` | `PkceCrypto` | `TokenStore` backing |
|---|---|---|---|
| Desktop | Binds a server socket on `127.0.0.1` port 0, opens the system browser with `java.awt.Desktop`, answers the redirect with a small "You can close this tab" page, times out after five minutes | `SecureRandom`, `MessageDigest` | `PreferencesSettings` |
| iOS | `ASWebAuthenticationSession` with callback scheme `com.googleusercontent.apps.<client id prefix>` and redirect `<scheme>:/oauth2redirect`; non-ephemeral so an existing Google session is reused | `SecRandomCopyBytes`, CommonCrypto SHA-256 | `KeychainSettings` |

**Android** does not use the PKCE flow. `PlayServicesAuthenticator`:

- `signIn` calls the Play services authorization client with the required
  scopes. If the result carries a resolution, it launches that pending intent
  through an activity-result launcher registered in `MainActivity` and awaits
  the outcome. The granted scopes are checked, then userinfo is called.
- `accessToken` repeats the authorization call for the stored account without
  UI. A result that requires resolution maps to `NeedsSignIn`.
- A token rejected by Google with 401 is cleared from the Play services cache
  before retrying.
- `signOut` revokes the app's access for that account.
- A new account is chosen with the request's `SELECT_ACCOUNT` prompt; an
  existing one is addressed by its email as a `com.google` account.
- Written against `play-services-auth` 22.0.0, whose `AuthorizationClient`
  offers `authorize`, `getAuthorizationResultFromIntent`, `clearToken` and
  `revokeAccess`.

**Web** does not use the PKCE flow either. `PopupTokenAuthenticator` in
`commonMain` holds the logic and `GisTokenClient` in `webMain` the JavaScript
interop:

- Loads `https://accounts.google.com/gsi/client` once.
- `signIn` creates a token client with the web client id and scopes and calls
  `requestAccessToken`, with `prompt=select_account` for a new account or the
  account's `login_hint` otherwise. The callback delivers the access token,
  `expires_in` and granted scopes.
- Tokens are stored per account in memory and in `localStorage` with their
  expiry.
- `accessToken` returns the stored token while valid and `NeedsSignIn` once it
  has expired. It never opens a popup itself.
- `signOut` calls the Google Identity Services revoke function and clears
  storage.

### 5.5 Required scopes

```text
openid
email
profile
https://www.googleapis.com/auth/calendar.calendarlist.readonly
https://www.googleapis.com/auth/calendar.events.readonly
https://www.googleapis.com/auth/drive.file
```

Defined once in `auth.GoogleScopes` and used by every adapter and by the
granted-scope check.

---

## 6. Google API Layer (`google`)

### 6.1 HTTP client

`GoogleHttp` wraps one Ktor `HttpClient` per process.

- JSON content negotiation with lenient decoding.
- Request timeout 30 seconds, connect timeout 10 seconds.
- `HttpRequestRetry`: up to three retries with exponential backoff starting
  at 500 ms with jitter. A 429 is retried for every request. 500, 502, 503
  and 504 are retried for GET and PUT only, because a server error can arrive
  after Google has applied a POST. I/O errors are retried for GET only.
- Every call takes an account id. The wrapper asks `AccountManager.tokenFor`
  for a token and sets the `Authorization: Bearer` header.
- On 401 it retries once with `forceRefresh = true`; a second 401 marks the
  account as needing sign-in.
- Responses are mapped to a small error model:

```kotlin
sealed class GoogleApiException : Exception() {
    class Offline(cause: Throwable) : GoogleApiException()
    class Unauthorised : GoogleApiException()
    class Forbidden(val reason: String?) : GoogleApiException()
    class NotFound : GoogleApiException()
    class RateLimited : GoogleApiException()
    class Server(val status: Int) : GoogleApiException()
    class Unexpected(val status: Int, val body: String) : GoogleApiException()
}
```

Tokens, request bodies and response bodies are never logged.

### 6.2 User info

```text
GET https://openidconnect.googleapis.com/v1/userinfo
→ sub, email, name, picture
```

### 6.3 Calendar API

```kotlin
interface CalendarApi {
    suspend fun listCalendars(accountId: String): List<CalendarListEntryDto>
    suspend fun listEvents(accountId: String, calendarId: String, from: Instant, to: Instant): List<EventDto>
}
```

Calendar list:

```text
GET https://www.googleapis.com/calendar/v3/users/me/calendarList
    ?maxResults=250
    &fields=items(id,summary,summaryOverride,backgroundColor,accessRole,primary,selected,hidden,deleted),nextPageToken
```

Events:

```text
GET https://www.googleapis.com/calendar/v3/calendars/{calendarId}/events
    ?timeMin={from}&timeMax={to}
    &singleEvents=true&orderBy=startTime&maxResults=2500
    &eventTypes=default&eventTypes=focusTime&eventTypes=outOfOffice
    &eventTypes=fromGmail&eventTypes=birthday
    &fields=items(id,status,summary,location,start,end,colorId,htmlLink,hangoutLink,
            attendees(self,responseStatus)),nextPageToken
```

- `calendarId` is percent-encoded as a path segment; ids contain `@` and `#`.
- Both calls follow `nextPageToken` until exhausted.
- `fields` keeps responses small and avoids fetching descriptions.

### 6.4 Drive API

```kotlin
interface DriveApi {
    suspend fun findNotesFiles(accountId: String): List<DriveFileDto>   // id, name, createdTime
    suspend fun createNotesFile(accountId: String): DriveFileDto
    suspend fun isAvailable(accountId: String, fileId: String): Boolean  // exists and is not in the trash
}
```

Find:

```text
GET https://www.googleapis.com/drive/v3/files
    ?q=appProperties has { key='calencue' and value='notes' }
       and mimeType='application/vnd.google-apps.spreadsheet'
       and trashed=false
    &orderBy=createdTime
    &fields=files(id,name,createdTime)
```

Create:

```text
POST https://www.googleapis.com/drive/v3/files
{
  "name": "CalenCue notes",
  "mimeType": "application/vnd.google-apps.spreadsheet",
  "appProperties": { "calencue": "notes", "schema": "1" }
}
```

Creating through Drive sets the marker properties in the same request, so
there is never an unmarked file to lose track of.

### 6.5 Sheets API

```kotlin
interface SheetsApi {
    suspend fun firstSheetId(accountId: String, spreadsheetId: String): Int
    suspend fun batchUpdate(accountId: String, spreadsheetId: String, requests: List<JsonObject>)
    suspend fun readRange(accountId: String, spreadsheetId: String, range: String): List<List<String>>
    suspend fun writeRow(accountId: String, spreadsheetId: String, range: String, row: List<String>)
    suspend fun appendRow(accountId: String, spreadsheetId: String, range: String, row: List<String>)
}
```

| Operation | Request |
|---|---|
| First sheet id | `GET /v4/spreadsheets/{id}?fields=sheets.properties(sheetId,title)` |
| Batch update | `POST /v4/spreadsheets/{id}:batchUpdate` |
| Read | `GET /v4/spreadsheets/{id}/values/{range}?majorDimension=ROWS&valueRenderOption=UNFORMATTED_VALUE` |
| Write row | `PUT /v4/spreadsheets/{id}/values/{range}?valueInputOption=RAW` |
| Append row | `POST /v4/spreadsheets/{id}/values/{range}:append?valueInputOption=RAW&insertDataOption=INSERT_ROWS` |

Base URL `https://sheets.googleapis.com`. Reading decodes every cell as text
whatever JSON type it arrives as, because a hand-edited cell may come back as a
number or boolean. Trailing empty cells are omitted by the API and are padded
by the caller.

---

## 7. Calendar Repository (`calendar`)

```kotlin
class CalendarRepository(private val api: CalendarApi) {
    suspend fun calendars(accountId: String): List<CalendarInfo>
    suspend fun events(accountId: String, calendar: CalendarInfo, week: Week, zone: TimeZone): List<CalendarEvent>
}
```

Mapping rules:

| Source | Domain |
|---|---|
| `hidden` or `deleted` calendar | dropped |
| `accessRole == "owner"` | `CalendarGroup.MINE`, otherwise `OTHER` |
| `summaryOverride ?: summary` | calendar name |
| `backgroundColor` (`#rrggbb`) | calendar colour |
| `selected` | `visibleByDefault` (false when absent) |
| `start.dateTime` / `end.dateTime` | `EventTime.Timed` |
| `start.date` / `end.date` | `EventTime.AllDay` with exclusive end |
| `status == "cancelled"` | dropped |
| missing `summary` on a calendar with free/busy access | title "Busy" |
| blank `summary` otherwise | title "(No title)" |
| `colorId` present | event colour from the table below, else calendar colour |
| attendee with `self == true` and `responseStatus == "declined"` | dropped |
| attendee with `self == true` otherwise | `response`; no attendees means `ACCEPTED` |
| `hangoutLink` | `meetingLink` |

Calendars are sorted with the primary calendar first, then by name, within
each group.

Event colour table (Google Calendar's current palette; to be checked against
the live UI when the view is styled):

| `colorId` | Name | Colour |
|---|---|---|
| 1 | Lavender | `#7986CB` |
| 2 | Sage | `#33B679` |
| 3 | Grape | `#8E24AA` |
| 4 | Flamingo | `#E67C73` |
| 5 | Banana | `#F6BF26` |
| 6 | Tangerine | `#F4511E` |
| 7 | Peacock | `#039BE5` |
| 8 | Graphite | `#616161` |
| 9 | Blueberry | `#3F51B5` |
| 10 | Basil | `#0B8043` |
| 11 | Tomato | `#D50000` |

---

## 8. Notes Store (`notes`)

```kotlin
sealed interface NotesState {
    data object NotLoaded : NotesState
    data class Loaded(val notes: Map<String, Note>, val loadedAt: Instant) : NotesState
    data class Unavailable(val reason: NotesProblem, val sheetUrl: String?) : NotesState
}

enum class NotesProblem { UNRECOGNISED_LAYOUT }

class NotesStore(
    private val drive: DriveApi,
    private val sheets: SheetsApi,
    private val clock: Clock,
) {
    fun state(accountId: String): StateFlow<NotesState>
    suspend fun load(accountId: String)
    suspend fun save(accountId: String, event: CalendarEvent, text: String)
    fun sheetUrl(accountId: String): String?
    fun forget(accountId: String)                  // on sign-out
}
```

### 8.1 Constants

| Name | Value |
|---|---|
| File name | `CalenCue notes` |
| Tab title | `Notes` |
| Header row | `Event start`, `Event title`, `Note`, `Updated at`, `Event ID`, `Calendar ID` |
| Data range | `Notes!A2:F` |
| Key column range | `Notes!E2:E` |
| Append range | `Notes!A:F` |
| Maximum note length | 50,000 characters |
| Sheet URL | `https://docs.google.com/spreadsheets/d/{id}` |

### 8.2 Locating

`locate(accountId)` returns the cached spreadsheet id, or calls
`DriveApi.findNotesFiles` and caches the first (oldest) result. No result means
"no sheet yet".

Every load and every save first calls `DriveApi.isAvailable` for a cached id.
If the file is gone or in the trash, the id is dropped and the account is
remembered as having lost its sheet until a save has put a note into a newly
created one; that save reports `createdNewSheet`.

### 8.3 Loading

1. Locate. If there is no sheet, the state is `Loaded` with an empty map.
2. Read `Notes!A1:F`.
3. No rows at all: the file is half-created. Run initialisation
   ([Section 8.5](#85-initialisation)) and finish with an empty map.
4. Row 1 differs from the expected header (compared trimmed and
   case-insensitively): state is `Unavailable(UNRECOGNISED_LAYOUT)`.
5. Decode each later row. Rows without an event id are skipped. Later rows
   replace earlier rows with the same event id. Rows with blank note text are
   kept in the row index but produce no `Note`.
6. Publish `Loaded`.

### 8.4 Saving

`save` trims nothing and treats blank text as "clear".

1. Reject text longer than the maximum (the editor prevents this earlier).
2. Locate the sheet. If the cached one has just been found missing, load
   again first, so the published map matches whatever sheet exists now. If
   none exists and the text is blank, return. If none exists, create one,
   cache its id and initialise it.
3. Read `Notes!E2:E` and find the last index holding `event.id`. If the file
   has no `Notes` tab and its first tab is untouched, an earlier save failed
   before initialising it: initialise it now. A first tab with content makes
   notes unavailable instead.
4. Build the row: event start, title, text, `clock.now()` in UTC, event id,
   calendar id.
5. If a row was found, `writeRow` to `Notes!A{n}:F{n}`. If none was found and
   the text is not blank, `appendRow`. If none was found and the text is
   blank, do nothing.
6. Update the published map.

A 404 from the Sheets API during save clears the cached id, loads again and
repeats the procedure once from step 2, which uses another existing sheet or
creates a fresh one.

### 8.5 Initialisation

After `DriveApi.createNotesFile`, or when a matching file is found empty:

1. `firstSheetId` to get the default tab's id; its title depends on the
   account's language.
2. One `batchUpdate` with:
   - `updateSheetProperties`: title `Notes`, one frozen row, six columns;
   - `updateCells`: the header row in bold;
   - `repeatCell`: wrap text in the Note column, top-align all cells;
   - `updateDimensionProperties`: readable column widths;
   - `addProtectedRange`: the whole tab, `warningOnly = true`, description
     "Managed by CalenCue".

Because the batch is atomic, a file either has the full header or none.

### 8.6 Row codec

`NoteRowCodec` is a pure object converting between a row (`List<String>`) and
its fields. It formats the event start as an offset date-time or a date, and
parses `Updated at` leniently: an unparseable value becomes `null` rather than
an error.

---

## 9. Refresh Coordinator (`refresh`)

Owns "what is on screen" for the active account and keeps it fresh.

```kotlin
data class WeekData(
    val week: Week,
    val calendars: List<CalendarInfo>,
    val visibleCalendarIds: Set<String>,
    val events: List<CalendarEvent>,          // visible calendars only
    val failedCalendarIds: Set<String>,
    val loadedAt: Instant?,
)

sealed interface LoadState {
    data object Idle : LoadState
    data object Loading : LoadState           // nothing to show yet
    data object Refreshing : LoadState        // showing older data
    data object NeedsSignIn : LoadState       // the active account must sign in again
    data object Offline : LoadState
    data class Error(val message: String) : LoadState
}

class RefreshCoordinator {
    val weekData: StateFlow<WeekData?>
    val loadState: StateFlow<LoadState>
    val notesLoadFailed: StateFlow<Boolean>    // note marks may be missing
    fun showWeek(week: Week)
    fun setCalendarVisible(calendarId: String, visible: Boolean)
    fun refresh()                              // manual
    fun onForeground()
    fun onBackground()
}
```

Behaviour:

- Reacts to `AccountManager.state`. A change of active account cancels running
  work, clears the caches and loads the current week for the new account.
- One load job at a time. Starting a new one cancels the previous, so results
  for a week the user has left are never applied.
- A load fetches the calendar list, then events for each visible calendar with
  at most four requests in flight, and notes in parallel with the events.
- A calendar that fails is recorded in `failedCalendarIds`; the load as a whole
  still succeeds if any calendar loaded. Only when the calendar list fails, or
  every request fails, does `loadState` become `Offline` or `Error`.
- Weeks loaded in this session are kept in a map. `showWeek` publishes a cached
  week immediately with `Refreshing`, otherwise `Loading`.
- Showing a calendar fetches only that calendar's events for the current week.
  Hiding one filters locally.
- A five-minute ticker triggers a refresh while in the foreground.
  `onForeground` refreshes at once if the last load is older than one minute.
- Events duplicated across visible calendars (same id) are all kept; the layout
  shows each in its own calendar's colour.

---

## 10. Settings (`settings`)

`AppSettings` is a typed wrapper over one `Settings` instance.

| Key | Type | Default |
|---|---|---|
| `accounts` | JSON list of `Account` | empty |
| `activeAccountId` | string | none |
| `calendarVisibility.<accountId>` | JSON map of calendar id to boolean | empty (use Google's `selected`) |
| `weekStart` | `MONDAY`, `SUNDAY` or `SATURDAY` | `MONDAY` |
| `timeFormat` | `H24` or `H12` | `H24` |
| `theme` | `SYSTEM`, `LIGHT` or `DARK` | `SYSTEM` |
| `remindersEnabled` | boolean | `false` |
| `reminderLeadMinutes` | whole minutes from 1 to 1440 | 10 |

Tokens are stored through `TokenStore` in a separate `Settings` instance so
that the secure backend is used only for secrets.

| Platform | Preferences backend | Token backend |
|---|---|---|
| Android | `SharedPreferencesSettings` | none |
| iOS | `NSUserDefaultsSettings` | `KeychainSettings` from `iosTokenSettings()`: accessible after the first unlock, this device only. Items written by earlier builds, readable only while unlocked, are moved over at start |
| Desktop | `PreferencesSettings` | `PreferencesSettings` (separate node) |
| Web | `StorageSettings` (`localStorage`) | `StorageSettings` (separate key prefix) |

---

## 11. User Interface (`ui`)

### 11.1 Screen structure

```text
AppRoot
├── NotConfiguredScreen        when a required client id is missing
├── SignInScreen               when there is no account
└── MainScreen
    ├── TopBar
    ├── CalendarDrawer         accounts + calendar list
    ├── WeekView
    ├── EventPanel             selected event + note editor
    ├── SettingsDialog
    └── Banners                offline, session expired, calendar failed, notes unavailable
```

There is no navigation library. `AppRoot` switches on configuration and
account state. `MainScreen` holds the selected event and dialog visibility.
System back closes, in order: an open dialog, the drawer when it overlays the
week view, the event panel.

Width classes:

| Class | Width | Layout |
|---|---|---|
| Compact | below 600 dp | Drawer is modal; event panel is a full-screen sheet |
| Medium | 600 to 839 dp | Drawer is modal; event panel is a bottom sheet |
| Expanded | 840 dp and above | Drawer is a permanent side panel that can be collapsed; event panel is a 380 dp panel on the right |

### 11.2 View models

The state holders are plain classes in the `state` package, created once by
Koin. They share one coroutine scope that runs a single coroutine at a time,
so the state layer needs no locking; the UI only collects their `StateFlow`s.

| State holder | State | Intents |
|---|---|---|
| `AccountsViewModel` | accounts state, sign-in progress and error | add account, cancel sign-in, switch, sign out, reauthorise |
| `WeekViewModel` | current `Week`, its layout, `LoadState`, calendars, noted event ids, notes sheet status | previous, next, today, refresh, toggle calendar |
| `EventPanelViewModel` | selected event, saved note, draft text, save state, discard confirmation | select, edit, save, delete, guard an action, discard, close |

Settings have no state holder: `SettingsDialog` reads and writes `AppSettings`
directly, and "now" is a clock tick inside `MainScreen`.

Save state: `Idle`, `Saving`, `Saved`, `Failed(message)`.

### 11.3 Sign-in screen

- App name, one sentence describing the app, a "Sign in with Google" button.
- Three short statements: calendar access is read-only; notes are stored in a
  spreadsheet in your own Google Drive; on a work account your organisation's
  administrators can access that file.
- Inline message for cancelled sign-in, missing permissions (naming them) and
  failures.

### 11.4 Top bar

Left to right: menu button, "Today" button, previous and next arrows, the month
and year of the visible week ("December 2026", or "Dec 2026 – Jan 2027" when
the week spans two months), a progress indicator while loading, a refresh
button, and the active account's avatar. The avatar opens the account menu;
with no picture it shows the email's first letter.

Desktop and web keyboard shortcuts: `T` today, `←`/`→` or `P`/`N` previous and
next week, `R` refresh, `Esc` close the panel.

### 11.5 Calendar drawer

- **Account section.** Active account with avatar, name and email. Other
  accounts listed below; selecting one switches. An account needing sign-in
  shows a warning mark and a "Sign in again" action. "Add account" and "Sign
  out" actions.
- **My calendars** and **Other calendars**, each collapsible. Every row has a
  checkbox in the calendar's colour and the calendar's name. Toggling updates
  the view and persists the choice.
- **Footer.** Settings, and "Open notes spreadsheet" when one exists.

### 11.6 Week view

Modelled on Google Calendar's week view.

```text
┌──────┬──────┬──────┬──────┬──────┬──────┬──────┬──────┐
│      │ MON  │ TUE  │ WED  │ THU  │ FRI  │ SAT  │ SUN  │  day header
│      │  28  │ (29) │  30  │  31  │   1  │   2  │   3  │  today circled
├──────┼──────┴──────┴──────┴──────┴──────┴──────┴──────┤
│      │ ▇▇▇▇▇ Conference ▇▇▇▇▇▇▇▇▇▇                    │  all-day area
├──────┼──────┬──────┬──────┬──────┬──────┬──────┬──────┤
│ 09:00│      │┌────┐│      │      │      │      │      │
│      │      ││1:1✎││      │      │      │      │      │  ✎ = has a note
│ 10:00│      │└────┘│      │      │      │      │      │
│      │──────│─●────│      │      │      │      │      │  current time line
│ 11:00│      │      │      │      │      │      │      │
└──────┴──────┴──────┴──────┴──────┴──────┴──────┴──────┘
```

Metrics:

| Element | Value |
|---|---|
| Hour height | 48 dp |
| Time gutter width | 56 dp (48 dp on compact) |
| Minimum day column width | 110 dp |
| Minimum drawn event duration | 20 minutes |
| Gap between side-by-side events | 2 dp |
| Event corner radius | 4 dp |
| All-day row height | 22 dp, at most three rows before "+N more" |

Behaviour:

- **Day header.** Short weekday name and day number; today's number sits in a
  filled circle in the primary colour. The header stays fixed while the grid
  scrolls vertically.
- **All-day area.** All-day events and timed events lasting 24 hours or longer
  are bars spanning their days, clipped to the week, with a visual cue when
  they continue beyond it. Bars are packed into rows greedily. More than three
  rows collapses to three with a "+N more" toggle that expands the area.
- **Time grid.** 24 hours, a line per hour, the hour label in the gutter
  aligned to its line. Scrolls vertically. On first display it scrolls so that
  one hour before the current time is at the top (07:00 for weeks not
  containing today).
- **Timed events.** A rounded rectangle from start to end, filled with the
  event colour, with readable text in black or white chosen by contrast. Title
  on the first line and time range on the second; events shorter than 45
  minutes show title and start time on one line. Events crossing midnight are
  split into one segment per day.
- **Overlaps.** Events whose drawn intervals overlap share the column width in
  equal lanes; an event expands into free lanes to its right
  ([Section 12](#12-week-layout-engine-uiweek)).
- **Response styling.** Tentative and unanswered: outlined block with a light
  fill. Declined events never reach the view.
- **Past events** are drawn at reduced opacity.
- **Note indicator.** A small note icon in the top-right corner of every event
  that has a non-blank note. On blocks too small for it, a filled corner
  triangle. All-day bars show the icon at their trailing end.
- **Current time.** A red line with a dot across today's column, updated every
  minute.
- **Selection.** Tapping an event selects it, outlines it and opens the event
  panel. Tapping empty space clears the selection on expanded layouts.
- **Narrow screens.** If seven columns of minimum width do not fit, the day
  columns scroll horizontally, snapping to day boundaries, with the gutter
  pinned and the day header and all-day area scrolling in step. The week opens
  scrolled to today when today is in it.
- **Week change.** Arrows and shortcuts on all platforms; horizontal swipe on
  touch devices when the columns are not themselves scrollable.
- **Empty and error states.** Loading with nothing cached shows the empty grid
  with a progress bar under the top bar. Offline with nothing cached replaces
  the grid with a message and Retry.

### 11.7 Event panel

Header: a colour dot, the event title, a close button.

Details: date and time range (or the date range for all-day events), calendar
name, location if any, "Join meeting" if there is a meeting link, and "Open in
Google Calendar". Event descriptions are not shown in v1.

Note editor:

- A multi-line field labelled "Private note", with the placeholder "Only you
  can see this". The note is Markdown source. A switch beside the label chooses
  how it is edited, and the choice is kept in the preferences
  (`AppSettings.noteEditorMode`):
  - **Formatted** (the default): `ui.NoteEditor` shows the note as it reads, in
    the `richeditor-compose` editor, with buttons for bold, italic,
    strikethrough, code, links, two heading levels, bulleted, numbered and
    check lists, and quotes; the buttons wrap where the panel is narrow.
    Typing Markdown marks formats as well. The link button asks for an address
    (`notes.normalizeLinkAddress` completes `example.com` and a mail address,
    and accepts web and mail addresses only) and, at a cursor, for the link's
    text; on a link it changes or removes it. Tables and code blocks are
    written in the Markdown mode and shown here. Headings are drawn smaller
    than the library's defaults, to suit the panel.
  - **Markdown**: the source in a monospaced plain text field.
- The view model's draft is always the Markdown source. The formatted editor
  writes Markdown in its own way (`-` for bullets, one empty line between
  paragraphs, `<br>` for a further empty line), so it replaces the draft only
  once something is edited there; opening a note or switching the mode changes
  nothing. `notes.protectLiteralMarkup` escapes HTML tags and character
  references before the editor reads a note, so that `List<String>` and
  `&amp;` are shown and kept as written; `notes.tidyEditorMarkdown` shortens
  what the editor writes. Formulas are not read, and images are not loaded.
- Where the panel stands beside the week, a button in its header switches it
  between its usual width and a wider one (up to 760 dp or 60% of the window),
  and the note field may grow to the height the window leaves. The choice
  lasts until the app is closed.
- Under it: "Last saved" with the note's update time, and a character counter
  that appears from 45,000 characters. Input beyond 50,000 is rejected.
- An event without a note opens with the account's note template as the draft
  (`EventPanelState.prefill`). An untouched template is not an unsaved change:
  nothing is asked when the panel closes, and nothing is stored unless Save is
  pressed. A template that arrives or changes while the panel is open replaces
  the draft only if nothing was typed.
- **Save** is enabled when the draft differs from the saved text. `Ctrl+Enter`
  or `Cmd+Enter` saves.
- **Delete note** appears when a saved note exists and asks for confirmation.
  It saves blank text.
- While saving, the field is read-only and the button shows progress. On
  success of a save the panel closes; if typing went on while the save was
  running it stays open with that draft. After a delete it stays open and
  shows "Saved". On failure the draft is kept, the error is shown and Save
  becomes Retry.
- Closing the panel, selecting another event, changing week or switching
  account with unsaved changes asks: Save, Discard or Cancel.
- Opening the panel re-reads the notes sheet first if the in-memory notes are
  older than 30 seconds, showing the current text meanwhile and replacing it
  only if the user has not started typing.
- When notes are unavailable for the account, the editor is replaced by the
  explanation and a link to the sheet.

### 11.8 Settings dialog

- Week starts on: Monday, Sunday or Saturday.
- Time format: 24-hour or 12-hour.
- Theme: system, light or dark.
- Note template, shown once an account is signed in: the template of the
  active account, with a button that opens a dialog to edit it in the note
  editor. `NoteTemplateViewModel` reads it from `NotesState.Loaded.template`
  and stores it with `NotesStore.saveTemplate`; the dialog closes when the
  save has succeeded and shows the reason when it has not.
- Reminders, hidden on the web: a switch "Notify me before events that have a
  note"; while it is on, the lead time (1, 5, 10 or 30 minutes, 1 hour, or "Custom"
  with a field for any whole number of minutes from 1 to 1440); a
  "Send a test reminder" button, which shows a made-up reminder ten seconds
  later through the same path as real ones; a line saying that a reminder
  never shows the note's text; the platform's
  limitation if it has one; and an error line if the system refuses
  notifications.
- Notes: "Open notes spreadsheet" and the sentence "Your notes live in this
  spreadsheet in your Google Drive. Anyone you share it with can read them."
- About: version, link to the source repository, the MIT licence and
  third-party licences.

### 11.9 Banners

Shown under the top bar, one at a time by priority:

1. Session expired or account needs sign-in — "Reconnect".
2. Offline — "Retry".
3. Notes unavailable — "Open spreadsheet".
4. Some calendars could not be loaded — names and "Retry".

### 11.10 Theme

Material 3 with a Google-Calendar-like neutral scheme: white or near-black
surfaces, blue primary, thin grey grid lines. Light and dark variants. Event
colours come from the data, not the theme.

The theme setting is system, light or dark, and system is the default; the app
then follows the operating system as it changes. `ui.theme.PlatformThemeEffect`
makes what the system draws around the app agree with the choice:

| Platform | What follows the app's theme |
|---|---|
| iOS | The appearance of the app's windows is overridden, so the status bar and the keyboard match; with "system" nothing is overridden |
| Android | The status and navigation bar icons; before the app draws itself, a day or night window background follows the system |
| Desktop | Nothing can be set per window in Java. On macOS the title bar follows the system setting (`apple.awt.application.appearance=system`), also when the app is set to light or dark |
| Web | Nothing; the loading page follows the browser's colour scheme |

Both colour schemes set every Material role. A role that is left out falls back
to Material's default lavender, which once showed in the drawer, notices,
selected rows and dialogs.

---

## 12. Week Layout Engine (`ui.week`)

Pure functions with no Compose dependency, so they are tested on every target
and reused by the future day view.

```kotlin
data class TimedSegment(
    val event: CalendarEvent,
    val day: LocalDate,
    val startMinute: Int,       // 0..1439, local wall-clock
    val endMinute: Int,         // 1..1440, exclusive, after applying the minimum duration
    val continuesBefore: Boolean,
    val continuesAfter: Boolean,
)

data class PositionedSegment(
    val segment: TimedSegment,
    val lane: Int,
    val laneCount: Int,
    val laneSpan: Int,
)

data class AllDayBar(
    val event: CalendarEvent,
    val firstColumn: Int,       // 0..6
    val lastColumn: Int,        // inclusive
    val row: Int,
    val continuesBefore: Boolean,
    val continuesAfter: Boolean,
)

data class WeekLayout(
    val days: List<LocalDate>,
    val timed: Map<LocalDate, List<PositionedSegment>>,
    val allDay: List<AllDayBar>,
    val allDayRowCount: Int,
)

fun layoutWeek(week: Week, events: List<CalendarEvent>, zone: TimeZone): WeekLayout
```

Algorithm:

1. **Classify.** `AllDay` events, and `Timed` events lasting 24 hours or more,
   go to the all-day area. Other timed events go to the grid.
2. **Split.** Convert each grid event to local date-times and cut it at local
   midnights into one segment per day, keeping only days in the week. A
   segment ending exactly at midnight belongs to the earlier day only.
   Zero-length events get the minimum duration.
3. **Minimum duration.** Extend any segment shorter than 20 minutes to 20
   minutes, capped at the end of the day. Collision detection uses the
   extended interval so that drawn blocks never overlap.
4. **Cluster.** Per day, sort segments by start, then by longer duration
   first, then by event id for determinism. Sweep them into clusters of
   transitively overlapping segments.
5. **Lanes.** Within a cluster, put each segment in the first lane whose last
   segment has ended. The cluster's lane count is the number of lanes used.
6. **Span.** Each segment extends rightwards across following lanes until it
   meets a lane holding a segment that overlaps it.
7. **All-day rows.** Clip each bar to the week, sort by first column, then by
   longer span first, then by event id. Place each in the first row with no
   overlapping bar.

Pixel placement is done in the composable from `startMinute`, `endMinute`,
`lane`, `laneCount` and `laneSpan`.

The grid uses local wall-clock minutes. On a day with a daylight-saving change
positions are therefore approximate; this is accepted for v1.

---

## 13. Dependency Wiring (`di`)

| Koin module | Provides |
|---|---|
| `commonModule` | `Json`, `Clock`, `Logger`, `AppSettings`, `AccountManager`, `GoogleHttp`, API clients, `CalendarRepository`, `NotesStore`, `RefreshCoordinator`, `ReminderScheduler`, view models |
| `platformModule` (per platform) | `HttpClientEngine`, the two `Settings` instances, `GoogleAuthenticator` and its platform pieces, `ReminderNotifier` |

Each app entry point starts Koin with both modules before the first
composition. On Android the platform module is also given the application
context and a holder for the current activity.

---

## 14. Platform Shells

| Shell | Responsibilities |
|---|---|
| `androidApp` | `INTERNET` permission; `MainActivity` registers the activity-result launchers used by sign-in and by the notification permission, publishes itself to the activity holder, sets edge-to-edge content. The notification and exact-alarm permissions and the reminder receiver come from the manifest of `:shared` |
| `desktopApp` | Window titled "CalenCue" with a sensible minimum size; remembers nothing else. In the packaged macOS app and on Windows, a tray icon with a "Quit CalenCue" item, through which reminders are shown |
| `webApp` | Loads the Compose canvas; `index.html` title and favicon; Google Identity Services script is injected on demand by the authenticator |
| `iosApp` | SwiftUI host for `MainViewController`; provides the presentation anchor for the authentication session; calls `registerReminderBackground()` from the `App` initialiser; `Info.plist` lists the background task identifier and the `fetch` background mode |

Foreground and background are observed in shared code through the lifecycle
owner that Compose Multiplatform provides on every target, and forwarded to the
refresh coordinator.

---

## 15. Testing

All shared tests are Kotest `FunSpec` classes in `commonTest` and run on JVM,
Android host, iOS simulator and Wasm.

| Area | Approach |
|---|---|
| Domain and week maths | Plain unit tests, including week boundaries for each week-start setting |
| Week layout engine | Table-driven tests: no overlap, pairs, chains, nested events, midnight crossing, minimum duration, all-day packing, clipping at week edges |
| PKCE flow | RFC 7636 test vector for the challenge; URL construction; state mismatch; scope check; refresh; `invalid_grant` |
| Google clients | Ktor `MockEngine` with JSON fixtures held as string constants; paging; error mapping; 401 retry |
| Calendar mapping | Fixtures for all-day, timed, recurring occurrence, cancelled, untitled, free/busy-only, coloured, declined |
| Notes store | In-memory fake `SheetsApi` and `DriveApi`: empty account, create on first save, update in place, clear, duplicates, bad header, half-created file, deleted sheet |
| Refresh coordinator | Fakes with virtual time: cancellation on week change, partial failure, periodic refresh, account switch |
| View models | Fakes: unsaved-changes guard, save failure keeps the draft |
| Reminders | Plan: table of events, notes, lead times and zones. Scheduler: fakes with virtual time and a recording notifier: permission, all accounts, hidden calendars, note changes, periodic refresh, failures, sign-out. Desktop timer: virtual time, sleep and replacement at the due moment. The Android and iOS notifiers are not covered by automated tests |
| UI | Manual checklist per platform in `implementation-plan.md`; previews with fake data |

No test calls Google. Live verification is manual.

---

## 16. Reminders (`reminders`)

See `architecture.md`, Section 10.1, for the behaviour.

| Type | Role |
|---|---|
| `Reminder` | Event id, title, text, time to show it, start of the event |
| `planReminders` | Pure function from events, the ids of events with a note, lead time, current time, zone and clock format to the reminders to schedule |
| `ReminderNotifier` | Platform contract: `isSupported`, `limitation`, `requestPermission()`, `replaceAll(reminders)`, `showTest(reminder)`, `setBackgroundRefresh(enabled)` |
| `ReminderScheduler` | Loads the next seven days of every account, applies the plan through the notifier, reacts to settings, accounts and notes |

`ReminderScheduler` runs on the state layer's scope. It is created when the
main screen is first shown, and by the background entry points. It keeps the
timed events of the coming week per account in memory; nothing about them is
written to disk by the app.

`refreshNow()` is the entry point for background wake-ups: it returns when the
notifications are up to date, and does nothing while reminders are off.

| Platform | `ReminderNotifier` |
|---|---|
| Android | `AndroidReminderNotifier`: 48 numbered alarm slots, exact where the system allows it; `ReminderReceiver` posts the notification on the "Event reminders" channel; `ReminderRefreshWorker` is the periodic WorkManager job. Alarms are lost when the device restarts and come back with the worker's next run |
| iOS | `IosReminderNotifier`: `UNUserNotificationCenter` requests keyed by event id; `BGAppRefreshTaskRequest` for the next wake-up. `ReminderBackground.kt` registers the task handler and a delegate that lets reminders appear while the app is on screen |
| Desktop | `DesktopReminderNotifier`: a coroutine that polls the wall clock, so that a reminder due during sleep is shown on wake-up unless the event has started. In the packaged macOS app and on Windows the desktop shell adds a Compose `Tray` icon and reminders go through its `TrayState`, so the system shows them under the app's name and icon. Otherwise they are shown with `osascript` on macOS (under the name "Script Editor"; this is the case for `./gradlew :desktopApp:run`), `notify-send` on Linux and a temporary tray icon on Windows; titles are passed as arguments, never as script text |
| Web | `NoReminderNotifier` |

A change of the notes, the lead time or the time format plans again from the
events in memory. The exception is a note for an event that the scheduler has
not seen, typically one created in Google Calendar since the last look: that
starts a fresh lookup, so the reminder does not wait for the next one.

The scheduler logs what it does (`ReminderLog.kt` holds the wording):

- why it looks up events or plans again;
- per account, the number of notes, shown calendars and upcoming events;
- every reminder that is new, changed or removed compared with the plan before,
  with the reason for a removal;
- once per event, why an event with a note gets no reminder (all day, already
  started, closer than the lead time, over the limit);
- how many notes have no upcoming event in the shown calendars;
- the number of reminders scheduled and the minutes until the next one.

A log line never contains a title or note text. An event is named by a short
tag derived from a hash of its id, and by its start and reminder times. The
platform notifiers log what they hand to the system, when a reminder comes due
where the app can observe it, and background wake-ups. The iOS app does not run
when a reminder comes due in the background, so on its next plan it logs which
reminders the system has delivered and still lists in Notification Centre. `PrintLogger` prefixes
every line with the local time of day and writes it with `println`, except on
iOS, where `NSLog` puts it into the system log: that is the only place where a
line survives when no computer is attached.

The test reminder of the settings button is kept apart from real reminders: a
slot of its own on Android, a reserved identifier on iOS and a timer of its
own on desktop. Started with `--test-reminder`, the desktop app sends the same
test reminder without a click. `DesktopReminderEndToEndTest` runs the
scheduler and the desktop timer together over simulated events.

