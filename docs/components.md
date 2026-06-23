# CalenCue Component and Library Guide

## Purpose

CalenCue is a client-only calendar companion app. Its goal is to show a Google Calendar-like calendar interface and allow the user to attach private notes to individual calendar event occurrences.

The app targets all platforms using **Compose Multiplatform** as the UI layer:

- iOS with Compose Multiplatform.
- Android with Compose Multiplatform.
- Desktop with Compose Multiplatform.
- Web with Kotlin/Wasm and Compose Multiplatform.

The guiding architectural principle is:

> Use Compose Multiplatform across every target and share as much product code as possible, while keeping only unavoidable platform concerns separate.

The app has no backend. Google Calendar, Google Drive, and Google Sheets are the external services used by the client.

---

## Product Constraints

CalenCue should provide:

- Daily, weekly, and monthly calendar views.
- A calendar experience similar to Google Calendar.
- Selection of calendars from groups equivalent to "My calendars" and "Other calendars".
- Notes attached to event occurrences.
- Recurring events treated as separate occurrences.
- Notes stored in user-accessible Google Sheets files.
- Files organized in a visible Google Drive folder named `calencue`.
- Periodic online synchronization between Google Calendar and the notes spreadsheets.
- Version control at both file and note level.
- Conflict handling when a note has changed elsewhere before the user saves.

CalenCue does not need:

- A backend server.
- Offline operation.
- A local persistent event cache.
- Shared notes between users.
- Collaboration-grade conflict resolution.
- A custom `.xlsx` file format.

Google Sheets is the preferred spreadsheet format. Users can still read and edit the files directly in Google Drive, and can export them to `.xlsx` if needed.

---

## High-Level Component Map

CalenCue should be organized around these high-level components:

| Component | Responsibility |
|---|---|
| App Shell | Starts the app, wires platform-specific capabilities, and hosts the shared UI |
| Authentication | Connects the user to Google and provides access tokens to Google API components |
| Calendar UI | Displays daily, weekly, and monthly calendar views |
| Calendar Selection | Shows selectable calendars grouped into "My calendars" and "Other calendars" |
| Calendar Data | Loads calendars and event occurrences from Google Calendar |
| Notes Storage | Reads and writes user-readable Google Sheets files |
| Drive Organization | Locates or creates the visible `calencue` folder and per-calendar/year note files |
| Version Control | Tracks file-level and note-level versions |
| Conflict Resolution | Presents note conflicts and lets the user resolve them |
| Online Refresh | Periodically reloads Google Calendar and note files while the app is open |
| Settings | Stores lightweight app preferences such as selected view and selected calendars |

The app should be thought of as one shared product with thin platform adapters.

All target-specific applications should host the same shared Compose Multiplatform UI. Android, iOS, desktop, and web should not have separate native UI implementations; the platform shells should only provide bootstrapping, authentication entry points, token storage, and lifecycle integration.

---

## Recommended Library Stack

| Area | Recommended Choice | Rationale |
|---|---|---|
| UI | Compose Multiplatform on every target | One shared UI layer for Android, iOS, desktop, and Wasm web |
| UI Styling | Material 3 for Compose | Familiar Google-like interaction language and good Compose integration |
| Calendar Component | Custom Compose component | CalenCue needs Google Calendar-like behavior, not a generic date picker |
| Navigation | Compose Multiplatform Navigation / Navigation 3 | Keeps screen flow shared across platforms |
| Async and State | kotlinx.coroutines and Flow | Natural Kotlin Multiplatform model for async operations and reactive state |
| HTTP | Ktor Client | Shared REST access to Google services across supported targets |
| Serialization | kotlinx.serialization | Shared JSON serialization for Google API data and internal metadata |
| Date and Time | kotlinx-datetime | Shared calendar/date/time handling across all targets |
| Settings | Multiplatform Settings | Shared key-value settings for preferences and lightweight client state |
| Dependency Wiring | Koin | Lightweight Kotlin Multiplatform dependency wiring |
| Google Calendar | Google Calendar REST API through shared HTTP layer | Avoids platform-specific Google SDK fragmentation |
| Google Drive | Google Drive REST API through shared HTTP layer | Needed for visible folder and spreadsheet file organization |
| Notes Files | Google Sheets API through shared HTTP layer | User-readable spreadsheet storage without `.xlsx` complexity |
| Web Auth | Browser Google OAuth / Google Identity Services behind a web adapter | Lets the Wasm client operate as a regular client |
| Native Auth | Google OAuth behind platform adapters | Required because OAuth user interaction differs by platform |

---

## UI Component Strategy

### Recommended Choice

Use **Compose Multiplatform** for the entire user interface on **all** targets: Android, iOS, desktop, and web/Wasm.

The calendar UI should be a custom CalenCue component built on Compose rather than a third-party calendar widget. No platform should have a separate native calendar UI unless a future platform limitation makes it unavoidable.

### Why

CalenCue's calendar is central to the product. It needs to support:

- Day view.
- Week view.
- Month view.
- Google Calendar-like visual organization.
- Multiple visible calendars.
- Colored event blocks.
- Event occurrence selection.
- Note status indicators.
- Responsive layouts for phone, tablet, desktop, and web.

A generic calendar widget is unlikely to match these needs cleanly. It may also be unavailable or inconsistent on Wasm.

### Recommended UI Model

The UI should be shared and adaptive:

| Device Type | Suggested Layout |
|---|---|
| Phone | Calendar view, then event details, then note editor as separate navigation surfaces |
| Tablet | Calendar and details side by side where space allows |
| Desktop | Calendar, event list, and note editor can be visible together |
| Web/Wasm | Similar to desktop, adapting to browser window size |

Avoid separate product UIs per platform. Prefer one shared Compose Multiplatform UI that adapts to screen size and input mode across Android, iOS, desktop, and web/Wasm.

---

## Calendar View Component

The calendar component should mimic the structure of Google Calendar at a product level.

It should support:

- Daily view.
- Weekly view.
- Monthly view.
- Date navigation.
- Today shortcut.
- Selected date range.
- Multi-calendar display.
- Event occurrence rendering.
- Visual distinction between calendars.
- Note availability indicators.

The calendar view should not own Google API calls directly. It should receive a prepared calendar model from the shared application state.

### Recurring Events

Recurring events should be shown as separate event occurrences.

Each occurrence should be treated as its own note target. CalenCue does not need one shared note for an entire recurring series.

This keeps the mental model simple:

> If the user sees an event occurrence on the calendar, they can attach a note to that exact occurrence.

---

## Calendar Selection Component

CalenCue should include a calendar selection panel similar to Google Calendar.

It should group calendars into:

- My calendars.
- Other calendars.

The user should be able to toggle calendars on and off. These selections should be stored as lightweight preferences.

The calendar selection component should also provide enough metadata for the UI to show clear calendar labels and colors.

---

## Google Calendar Data Component

### Recommended Choice

Use the **Google Calendar REST API** through a shared Ktor Client-based HTTP layer.

### Why

The Google Calendar data model maps directly to CalenCue needs:

- Calendar list.
- Calendar ownership/access classification.
- Events by date range.
- Expanded recurring event instances.

Using the REST API from shared Kotlin avoids platform-specific Google SDKs and keeps the data layer consistent across iOS, Android, desktop, and Wasm.

### Responsibilities

The calendar data component should:

- Load visible calendars.
- Classify calendars into "My calendars" and "Other calendars".
- Load events for the currently visible date range.
- Request recurring events as separate occurrences.
- Produce a normalized event occurrence model for the rest of the app.

It should not:

- Persist a long-term local cache.
- Store notes inside Google Calendar events.
- Mutate Google Calendar events.

CalenCue should treat Google Calendar as the source of calendar data and keep it read-only.

---

## Notes Storage Component

### Recommended Choice

Use **Google Sheets** as the note file format.

### Why

Google Sheets satisfies both product and architecture needs:

- User-readable.
- User-editable if necessary.
- Organized as regular files in Google Drive.
- Accessible through a REST API.
- Works across all target platforms through the shared HTTP layer.
- Avoids `.xlsx` parsing and writing complexity.
- Avoids JVM-only spreadsheet libraries that would not work well on iOS or Wasm.

### File Organization

Notes should be stored in a visible Google Drive folder:

```text
calencue/
  calendar-id-2026
  calendar-id-2027
  another-calendar-id-2026
```

Each file should be a Google Sheets spreadsheet.

A practical naming pattern is:

```text
<calendar-id>-<year>
```

Example:

```text
primary-2026
work-calendar-2026
team-calendar-2027
```

The exact display name can be made more readable, but the file should contain stable metadata so the app does not depend only on the visible name.

---

## Spreadsheet Structure

Each spreadsheet should contain a simple, user-readable structure.

Recommended sheets:

| Sheet | Purpose |
|---|---|
| `notes` | Main note rows |
| `metadata` | File-level metadata and version information |

### `metadata` Sheet

The metadata sheet should contain file-level information such as:

| Field | Purpose |
|---|---|
| File version | Optimistic concurrency control for the whole spreadsheet |
| Schema version | Allows future spreadsheet format changes |
| Calendar ID | Identifies the calendar this file belongs to |
| Calendar name | Human-readable calendar label |
| Year | Identifies the year this file stores |
| Last updated timestamp | Helps user and app understand file freshness |

### `notes` Sheet

The notes sheet should contain one row per event occurrence note.

Recommended columns:

| Column | Purpose |
|---|---|
| Note ID | Stable identifier for the note |
| Calendar ID | Calendar associated with the event occurrence |
| Event ID | Google Calendar event identifier |
| Recurring Event ID | Parent recurring event identifier, when applicable |
| Occurrence Start | Start time of this specific occurrence |
| Occurrence End | End time of this specific occurrence |
| Event Title | Human-readable context for the user |
| Note Text | The private note content |
| Note Version | Per-note optimistic version number |
| Created At | Creation timestamp |
| Updated At | Last update timestamp |
| Deleted At | Soft-delete timestamp, if needed |

The spreadsheet should remain understandable when opened directly by the user.

---

## Drive Organization Component

### Recommended Choice

Use the **Google Drive REST API** through the shared HTTP layer.

### Responsibilities

The Drive component should:

- Locate or create the visible `calencue` folder.
- Locate or create a spreadsheet for a specific calendar and year.
- Remember stable file identifiers when appropriate.
- Handle cases where the user renames or moves files.
- Avoid hidden app-data storage, because the notes should be user-accessible.

### Why Not `appDataFolder`

The app should not use Drive's hidden application data folder for notes, because the user explicitly wants the notes to live in regular accessible files.

A visible Drive folder gives the user control and transparency.

---

## Version Control Component

CalenCue does not need a complex collaboration system, but it should protect the user from accidental overwrites.

Use optimistic versioning at two levels:

1. File-level version.
2. Note-level version.

### File-Level Version

The file-level version belongs in the spreadsheet metadata.

It should change whenever the spreadsheet's note data changes.

Its purpose is to detect that something has changed in the file since the app last read it.

### Note-Level Version

Each note row should have its own version.

It should change whenever that specific note changes.

Its purpose is to detect whether the note the user is editing has changed elsewhere.

---

## Save Flow for New Notes

When creating a new note:

1. Read the app's last known file version.
2. Before inserting the row, check or update the file version.
3. If the file version is unchanged, insert the new note row.
4. Increment the file version.
5. Store the note with an initial note version.
6. Refresh the in-memory state.

If the file version has changed before insertion:

1. Re-read the whole spreadsheet file.
2. Rebuild the in-memory note state.
3. Check whether a note for the same event occurrence already exists.
4. If no conflicting note exists, try inserting the new note again.
5. If a conflicting note exists, show the user an appropriate conflict or duplicate-note warning.

This keeps the model safe without introducing a full database or offline sync engine.

---

## Save Flow for Updating Notes

When updating an existing note, CalenCue should check both versions:

1. The file version known when the note was opened.
2. The note version known when the note was opened.
3. The current file version in the spreadsheet.
4. The current note version in the spreadsheet.

### Case 1: Neither Version Changed

If the file version and note version are both unchanged:

- Save the edited note.
- Increment the note version.
- Increment the file version.
- Refresh the in-memory state.

### Case 2: Only File Version Changed

If the file version changed but the note version did not:

- Re-read the spreadsheet.
- Locate the note row.
- Confirm that the note version is still unchanged.
- Proceed with the update.
- Increment both the note version and file version.

This means another note or file-level detail changed, but the current note is still safe to update.

### Case 3: File Version and Note Version Changed

If both the file version and note version changed:

- Do not overwrite automatically.
- Show a conflict warning to the user.
- Present three text fields:
  - Original version: the note text as it was when the user started editing.
  - Server version: the newer note text currently in the spreadsheet.
  - User version: the user's edited text.
- Make the user version editable.
- Let the user adjust the final text.
- Attempt save again using the latest versions.

This is sufficient because notes are expected to be private, single-user, and low-change-rate.

---

## Conflict Resolution Component

The conflict resolution UI should be a normal part of the shared Compose UI.

It should be simple and explicit:

| Field | Editable | Purpose |
|---|---|---|
| Original version | No | Shows what the user started from |
| Server version | No | Shows what is currently stored in Google Sheets |
| User version | Yes | Lets the user decide what to save |

The app should avoid trying to automatically merge text. Automatic merge can be added later, but for v1 it is safer to show the conflict clearly.

---

## Online Refresh Component

CalenCue is online-only.

There should be no local persistent event cache and no offline editing model.

However, while the app is open, it should periodically refresh data from Google:

- Calendar list.
- Visible calendar events.
- Relevant note spreadsheets.
- File-level versions.
- Note-level versions.

This should be treated as online refresh and reconciliation rather than offline synchronization.

### Responsibilities

The online refresh component should:

- Refresh calendar data for the currently visible date range.
- Refresh notes for selected calendars and relevant years.
- Match event occurrences with note rows.
- Detect changed file versions.
- Detect note conflicts before save.
- Update the UI with fresh data.

It should not:

- Provide offline access.
- Persist a long-term local cache.
- Continue syncing in the background after the app is closed.

---

## Authentication Component

Authentication must exist behind a shared conceptual boundary, even though the user interaction differs by platform.

### Native Targets

For iOS, Android, and desktop, use Google OAuth as a native/installed application flow.

The platform-specific layer should be responsible for:

- Opening the authentication experience.
- Receiving the authentication result.
- Storing tokens securely where possible.
- Providing valid access tokens to the shared Google API layer.

### Web/Wasm Target

For the Wasm Compose app, the web client should operate like a regular client.

The web target may store OAuth token information in browser local storage, according to the product requirement.

This should be isolated to the web authentication adapter. The rest of the app should not care where the token came from.

### Security Note

Browser local storage is convenient but less secure than native secure storage. Keep OAuth scopes minimal and avoid storing unnecessary sensitive data.

---

## Settings Component

### Recommended Choice

Use **Multiplatform Settings** for lightweight preferences.

### Suitable Data

This component can store:

- Selected calendar view.
- Selected date.
- Selected calendar IDs.
- Known Drive folder ID for `calencue`.
- Known spreadsheet IDs.
- UI preferences.

OAuth tokens should use the best available platform storage. On web, token storage follows the explicit product requirement to use browser local storage.

---

## Date and Time Component

### Recommended Choice

Use **kotlinx-datetime**.

### Why

Calendar apps require consistent handling of:

- Date ranges.
- Time zones.
- All-day events.
- Daily, weekly, and monthly boundaries.
- Year-based note files.
- Recurring event occurrence start times.

The shared domain model should avoid platform-specific date/time types.

---

## Serialization Component

### Recommended Choice

Use **kotlinx.serialization**.

### Responsibilities

Use it for:

- Google API request and response models.
- Internal metadata structures.
- Error models.
- Settings structures.
- Any JSON stored in the app or exchanged with Google services.

This keeps data handling consistent across all targets.

---

## Dependency Wiring Component

### Recommended Choice

Use **Koin**, lightly.

### Why

Koin is suitable for Kotlin Multiplatform and can help wire shared components without forcing heavy architecture patterns.

It can be used to provide:

- Authentication component.
- Google API components.
- Calendar data component.
- Drive organization component.
- Notes storage component.
- Settings component.
- Refresh coordinator.

Avoid making dependency injection the center of the architecture. It should only help assemble components.

---

## Libraries and Approaches to Avoid

Avoid:

- Platform-specific Google SDKs for Calendar, Drive, and Sheets.
- JVM-only spreadsheet libraries.
- Raw `.xlsx` manipulation.
- SQLite or persistent local database libraries for event caching.
- Heavy offline-first sync frameworks.
- Third-party calendar widgets that do not fully support Compose Multiplatform and Wasm.
- Complex state-management frameworks unless the app grows substantially.
- Storing notes inside Google Calendar events.
- Hidden Drive app-data storage for user notes.

These choices would make the app harder to keep shared across platforms.

---

## Recommended Component Boundaries

The architecture should preserve these boundaries:

```text
Shared Compose Multiplatform UI
  used by Android, iOS, desktop, and web/Wasm
  uses shared app state

Shared app state
  coordinates calendar, notes, versions, and conflicts

Google Calendar component
  reads calendars and event occurrences

Google Drive component
  organizes visible files and folders

Google Sheets component
  reads and writes note spreadsheets

Authentication component
  supplies tokens to Google components

Platform adapters
  handle OAuth UX, token storage, and platform-specific bootstrapping
```

The shared code should contain almost all product behavior.

Platform-specific code should be limited to:

- OAuth user interaction.
- Secure token storage.
- Browser local storage on web.
- Platform bootstrapping.
- Small lifecycle differences.

---

## Final Recommendation

The best fit for CalenCue is:

> A Compose Multiplatform app on Android, iOS, desktop, and web/Wasm, using Google Calendar for event data, Google Drive for visible file organization, and Google Sheets as the user-readable note storage format.

The most important library decisions are:

1. Use Compose Multiplatform for shared UI.
2. Build the calendar component yourself.
3. Use Ktor Client for shared Google REST API access.
4. Use Google Sheets instead of `.xlsx` files.
5. Use kotlinx.coroutines, kotlinx.serialization, and kotlinx-datetime as the core shared Kotlin foundation.
6. Use Multiplatform Settings for preferences.
7. Use Koin lightly for component wiring.
8. Keep OAuth and token storage as thin platform-specific adapters.

This approach keeps CalenCue close to a single codebase while still respecting the realities of Google authentication and platform security differences.
