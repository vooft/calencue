# CalenCue High-Level Architecture

## Product Goal

CalenCue is a client-only calendar companion app. Its purpose is intentionally narrow:

- Display the user's Google Calendar events.
- Provide daily, weekly, and monthly calendar views that feel familiar to Google Calendar users.
- Let the user attach private notes to individual calendar event occurrences.
- Keep notes separate from Google Calendar event data.
- Store notes in simple, user-readable spreadsheet files in the user's Google Drive.
- Avoid any CalenCue-owned server or backend.
- Support iOS, Android, desktop, and web from a shared Kotlin Compose Multiplatform codebase.

The app should behave as a private notes layer on top of Google Calendar rather than as a replacement calendar system.

---

## Architectural Principles

### 1. Client-only by design

CalenCue should not require a backend service.

Each app installation talks directly to Google services from the client. Google Calendar provides event data, and Google Drive stores the user's private note spreadsheets.

There is no CalenCue server, no CalenCue account system, and no CalenCue-controlled copy of the user's notes.

### 2. Online-only behavior

CalenCue should require an internet connection to work.

The app should not provide offline calendar access, offline note editing, or durable local pending-change queues. If the device is offline, the app should show an unavailable state and ask the user to reconnect.

The app may keep temporary in-memory state while it is open, but Google Calendar and the Google Drive spreadsheets remain the active sources of truth.

### 3. Maximum shared code

The app should use one shared Kotlin Compose Multiplatform codebase for the main product experience.

The shared layer should include the calendar UI, note-taking experience, data models, Google API coordination, event-note matching, online refresh behavior, spreadsheet organization, version checks, conflict handling, and user-facing application behavior.

Only a thin platform-specific layer should remain for authentication, token storage, browser callbacks, and platform lifecycle integration.

### 4. Notes are private and separate

Private notes should not be written into event descriptions, guest-visible fields, shared calendar metadata, or Google Calendar event properties.

The notes should live in user-accessible spreadsheet files in the user's Google Drive. Calendar attendees should never see CalenCue notes through Google Calendar.

### 5. Google remains the source of account truth

CalenCue should not introduce its own account system. Signing in with Google is enough.

The user's Google account identifies the calendar account, owns the note spreadsheets, and controls access to both calendar data and note storage.

---

## System Overview

At a high level, CalenCue has five major architectural areas:

1. User interface
2. Authentication
3. Calendar access
4. Note spreadsheet access
5. Online synchronization and conflict handling

The app reads Google Calendar events, reads the relevant note spreadsheets from Google Drive, combines them in memory while the app is open, and presents them as one unified calendar experience.

There is no offline source of truth. The active source of truth is always Google Calendar plus the note spreadsheets in Google Drive.

---

## User Interface Layer

The user interface should be shared across platforms as much as possible using Compose Multiplatform.

The same core screens should serve iOS, Android, desktop, and web:

- Sign-in screen
- Calendar view
- Calendar selector
- Event detail view
- Private note editor
- Note conflict resolution screen
- Settings and account screen
- Connectivity or authorization error screen

The interface should adapt by screen size rather than by platform whenever possible.

For example, phones may use a step-by-step flow from calendar to event to note editor, while tablets, desktop, and web may show the calendar, event list, and note editor side by side.

The UI should consume a unified in-memory model where each visible calendar event occurrence may or may not have a private note attached.

---

## Calendar Experience

CalenCue's calendar component should intentionally mimic the familiar Google Calendar experience.

The calendar should support:

- Daily view
- Weekly view
- Monthly view
- Navigation between dates
- Selection of visible calendars
- Grouping calendars into "My calendars" and "Other calendars"
- Showing event colors where available
- Refreshing visible events while the app is open

The calendar selector should resemble Google Calendar's left-side calendar list conceptually:

- "My calendars" should contain calendars owned by or primarily associated with the signed-in user.
- "Other calendars" should contain calendars added by the user but not owned in the same way, such as subscribed, shared, public, or delegated calendars.
- The user should be able to show or hide calendars from either group.

The set of selected calendars determines:

- Which events are displayed.
- Which note spreadsheet files may need to be loaded.
- Which calendar/year file should receive a new or updated note.

---

## Authentication Architecture

CalenCue should use Google OAuth directly from each client platform.

Because the app has no backend, every installed app or browser client should be treated as a public client. No client secret should be embedded in the application.

### Native platforms

On iOS, Android, and desktop, the app should use a native-style OAuth flow:

1. The user chooses to connect a Google account.
2. The app opens a secure browser-based Google sign-in flow.
3. The user grants the required permissions.
4. The app receives authorization from Google.
5. The app stores OAuth credentials locally on the device.
6. The app uses those credentials to call Google APIs directly.

Native platforms should use the most appropriate secure local credential storage available on each platform.

### Web platform

The web version should be treated as a regular CalenCue client, not as a reduced or temporary mode.

The web target is a Compose Multiplatform Wasm app. Although it is delivered through the browser, it should follow the same product architecture as the native clients:

1. The user signs in with Google from the web app.
2. The Wasm client receives OAuth credentials.
3. The app stores OAuth tokens in the browser's local storage.
4. The app calls Google Calendar and Google Drive directly from the browser.
5. The app reads and writes the same note spreadsheets used by the other clients.

This makes the web app a peer client alongside iOS, Android, and desktop.

The tradeoff is that browser local storage is less protected than native secure storage. Clearing browser data also signs the user out. The app should make this acceptable through clear account-state handling rather than by introducing a backend.

---

## Permission Model

CalenCue should request the minimum Google permissions needed for its core function.

At a high level, it needs permission to:

- Read the user's Google Calendar list.
- Read the user's Google Calendar events.
- Create, find, read, and update the CalenCue folder in the user's Google Drive.
- Create, read, and update CalenCue note spreadsheet files in that folder.

The app should avoid requesting permission to modify calendar events unless a future feature clearly requires it.

This helps preserve the product promise that CalenCue is a private notes layer, not a calendar editor.

---

## Calendar Data Architecture

Google Calendar should be the source of truth for events.

CalenCue should read calendar data but should not modify Google Calendar events for the initial version.

The calendar architecture should support:

- Listing available calendars.
- Grouping calendars into "My calendars" and "Other calendars".
- Loading events for the selected calendars and visible date range.
- Treating recurring event occurrences as separate note targets.
- Refreshing the visible date range while the app is open.
- Showing clear error states when Calendar data cannot be loaded.

Each event occurrence should have a stable identity that can be matched with a private note. This identity should be based on Google Calendar event information rather than event title or display time, because event titles and times can change.

Recurring events should be expanded into individual occurrences for CalenCue note purposes. Each occurrence gets its own independent note identity. CalenCue does not need a shared note for an entire recurring series in the first version.

For recurring events, the occurrence identity should include enough information to distinguish one occurrence from another, such as the calendar, event or recurring event reference, and original occurrence start time.

---

## Notes Storage Architecture

Private notes should be stored in simple spreadsheet files owned by the user in Google Drive.

The spreadsheet format should be readable by both the user and CalenCue. A user should be able to open the file and understand the notes without needing a special export tool.

The first version should organize note files by calendar and year. A recommended folder and file layout is:

```text
Google Drive /
  calencue /
    <calendar-id>-2026.xlsx
    <calendar-id>-2027.xlsx
    <another-calendar-id>-2026.xlsx
```

The calendar identifier in the file name should be a sanitized or stable representation of the Google Calendar ID, because raw calendar IDs may contain characters that are awkward in file names.

A file should normally contain notes for one calendar and one calendar year. This keeps files small, user-readable, and easy to recover if something goes wrong.

A note spreadsheet should contain at least two conceptual sections:

1. A metadata section for file-level information.
2. A notes table for user-visible note rows.

### File metadata

The file metadata should include:

- CalenCue schema version.
- File version.
- Calendar ID.
- Calendar display name snapshot.
- Year.
- Created timestamp.
- Last updated timestamp.

The file version is used to detect whether the file changed since the app last read it.

### Notes table

The notes table should use a simple row-based format. Recommended user-readable columns include:

- Note ID
- Calendar ID
- Calendar name
- Event ID
- Recurring event ID, if applicable
- Occurrence start time
- Occurrence end time
- Event title snapshot
- Note text
- Note version
- Created timestamp
- Updated timestamp
- Deleted marker, if needed

The note version is used to detect whether a specific note changed since the app last read it.

The event title is only a human-readable snapshot. It should not be used as the note identity.

---

## Google Drive Organization

Google Drive should be used to store and locate CalenCue note spreadsheets.

The preferred organization is a normal visible folder in the user's Drive:

```text
calencue/
```

This folder should contain spreadsheet files organized by calendar and year.

The architecture should support:

- Finding the existing CalenCue folder.
- Creating the folder on first use.
- Locating the spreadsheet for a selected calendar and year.
- Creating a spreadsheet lazily when the user first creates a note for that calendar/year.
- Opening the spreadsheet from any CalenCue client.
- Updating the spreadsheet when the user edits a note.
- Detecting when a spreadsheet is missing, inaccessible, renamed, moved, or malformed.

A small manifest file may be useful, but should not become the primary note store. If used, it should only help map calendar IDs to file names, display names, and known years.

The note spreadsheets themselves should remain regular user-accessible files rather than hidden app-private data.

---

## Online Synchronization Model

CalenCue should not support offline synchronization, but it should periodically synchronize the currently visible calendar and note spreadsheet data while online.

Synchronization means online refresh and reconciliation, not background offline queueing.

The app should refresh data:

- When the app opens.
- When the user changes date range.
- When the user changes selected calendars.
- When the app returns to the foreground.
- Periodically while the app remains open.
- Before writing a note, as required by the version checks.

During a refresh, CalenCue should:

1. Load the selected Google calendars and visible event range.
2. Identify which calendar/year spreadsheet files are needed.
3. Read the latest versions of those spreadsheet files.
4. Merge events and notes in memory.
5. Reflect additions, deletions, and changes in the UI.

If there is no internet connection, CalenCue should not attempt to operate partially. It should show a clear online-required state.

The app should not maintain a durable local cache, offline note edits, or pending save queue. Temporary in-memory state is acceptable while the app is open.

---

## Versioning and Conflict Handling

CalenCue should include optimistic version control at two levels:

1. File-level versioning.
2. Note-level versioning.

This is enough for the expected usage pattern: one user, multiple possible devices, and a low rate of note changes.

### File-level versioning

Each note spreadsheet should store a file version in its metadata section.

The file version should change whenever any note row in that file is inserted, updated, or deleted.

The app should remember the file version it last read while the app is open. Before writing, it should compare the last-read version with the latest file version.

If the file version has changed, the app should reread the file before deciding whether it can safely continue.

### Note-level versioning

Each note row should store its own note version.

The note version should change whenever that note is updated or deleted.

The app should remember the note version it last read while the note is being edited. Before updating an existing note, it should compare the last-read note version with the latest note version in the spreadsheet.

### Creating a new note

When the user creates a new note:

1. The app knows the file version from the last file read.
2. Before inserting the note, the app checks the latest file version.
3. If the file version is unchanged, the app inserts the note, increments the note version from its initial value, and increments the file version.
4. If the file version is different, the app rereads the whole file.
5. After rereading, the app checks whether a note for the same event occurrence already exists.
6. If no note exists, the app tries to insert the new note again.
7. If a note now exists, the app should treat this as a conflict or ask the user whether to update the existing note instead.

This prevents the app from blindly inserting duplicate notes after another client has already changed the same file.

### Updating an existing note

When the user updates a note, the app should check both the file version and the note version.

If the file version has not changed and the note version has not changed:

1. The app updates the note row.
2. The app increments the note version.
3. The app increments the file version.
4. The UI shows the note as saved.

If only the file version has changed:

1. The app rereads the whole file.
2. The app locates the note by its stable note identity or event occurrence identity.
3. The app checks the latest note version.
4. If the note version is still the same as the version the user originally edited, the app proceeds with the update.
5. The app increments both the note version and file version.

This covers the common case where another note in the same spreadsheet changed, but the note being edited did not.

If both the file version and the note version have changed:

1. The app should not overwrite automatically.
2. The app should show a conflict warning.
3. The app should display three text fields:
   - Original version: the note text as it existed when the user began editing.
   - Server version: the latest note text from the spreadsheet.
   - Your version: the user's edited note text.
4. The "Your version" field should be editable.
5. The user can adjust the text and try to save again.
6. The next save attempt should repeat the version checks.

This keeps conflict handling understandable without requiring complex automatic merging.

### Deleting a note

Deletion should follow the same version rules as updates.

For user readability and safer recovery, the first version may prefer a deleted marker over physically removing rows. A deleted marker makes it easier to detect conflicts and understand what happened if a spreadsheet is inspected manually.

---

## Online Data Flow

When the app opens:

1. Verify that the user is signed in.
2. Confirm that the device has internet access.
3. Load the user's calendar list.
4. Group calendars into "My calendars" and "Other calendars".
5. Load events for the selected calendars and visible date range.
6. Locate and read the relevant note spreadsheets from Google Drive.
7. Combine event occurrences and notes in memory.
8. Render the selected daily, weekly, or monthly calendar view.

When the user changes calendar selection or date range:

1. Load the newly relevant Google Calendar events.
2. Locate and read any newly relevant calendar/year note spreadsheets.
3. Merge the new data in memory.
4. Update the UI.

When the user edits a note:

1. Keep the edited text in the current UI state.
2. Run the file-level and note-level version checks.
3. If safe, write the change to the spreadsheet.
4. Increment the relevant versions.
5. Refresh the in-memory view of the affected spreadsheet.
6. Reflect success or conflict in the UI.

If the write fails, the app should not silently queue the change for later. It should clearly show that the note was not saved and require the user to retry once connectivity or authorization is restored.

---

## Privacy Architecture

CalenCue's privacy model should be simple and explicit:

- Notes are not added to calendar event descriptions.
- Notes are not shared with event attendees through Google Calendar.
- Notes are stored in the user's own Google Drive.
- Notes are stored in regular user-accessible spreadsheets.
- CalenCue does not operate a server that stores user notes.
- The user's Google Drive permissions determine who can access the note files.

Because the note files are visible and accessible to the user, the app should clearly explain that manually sharing the CalenCue folder or individual spreadsheets may expose private notes.

---

## Cross-Platform Strategy

The app should aim for one shared product architecture across all targets.

The shared layer should include:

- Daily, weekly, and monthly calendar presentation.
- Calendar selector behavior.
- Note editing behavior.
- Event occurrence to note matching.
- Google Calendar coordination.
- Google Drive spreadsheet coordination.
- Online loading and refresh behavior.
- File-level and note-level version checks.
- Conflict handling UI behavior.
- Error handling and account state.

The platform-specific layer should be limited to:

- Google sign-in flow.
- OAuth token storage.
- Browser or redirect handling.
- Platform lifecycle integration.

The platform-specific layer should be treated as an adapter layer, not as separate application logic.

---

## Web-Specific Position

The web target should be a first-class client.

It should be a Compose Multiplatform Wasm app that uses the same high-level architecture as iOS, Android, and desktop:

- Direct Google sign-in.
- OAuth token storage in browser local storage.
- Direct calls to Google Calendar.
- Direct reads and writes to the note spreadsheets in Google Drive.
- No CalenCue backend.
- No separate web-only data model.

The web app should not be framed as a temporary session-only experience. It should operate as a regular client, with the practical limitation that browser storage is controlled by the browser and can be cleared by the user or browser settings.

---

## Future Backend Decision Point

CalenCue should not start with a backend.

A backend would only become necessary if the product later needs capabilities such as:

- Background processing when the app is closed.
- Server-side reminders or notifications.
- Shared notes between CalenCue users.
- Team or organization accounts.
- Cross-account workflows.
- Advanced audit history or backup independent of Google Drive.
- Stronger web credential handling than browser local storage allows.

Until then, a client-only architecture is simpler, more transparent, and better aligned with the product goal.

---

## Recommended Version 1 Architecture

For the first version, CalenCue should use:

- One shared Kotlin Compose Multiplatform app.
- Compose Multiplatform UI across iOS, Android, desktop, and Wasm web.
- Google sign-in on each platform.
- Read-only Google Calendar access.
- Daily, weekly, and monthly calendar views.
- A Google-Calendar-like calendar selector with "My calendars" and "Other calendars".
- Recurring event occurrences treated as separate note targets.
- A visible `calencue` folder in the user's Google Drive.
- User-readable note spreadsheet files organized by calendar and year.
- File-level versioning in each spreadsheet.
- Note-level versioning in each note row.
- Online refresh and reconciliation while the app is open.
- No offline mode.
- No durable local cache or offline save queue.
- Minimal platform-specific code limited to authentication, token storage, redirect handling, and lifecycle integration.

This architecture keeps the product simple, private, transparent, portable, and highly reusable across iOS, Android, desktop, and web.

---

## Key Architectural Tradeoffs

### Benefits

- No CalenCue server required.
- High code reuse across platforms.
- Calendar experience feels familiar to Google Calendar users.
- Notes remain separate from shared calendar event data.
- Recurring event occurrences can have independent notes.
- User owns their data in Google Drive.
- Notes are stored in user-readable spreadsheets.
- Calendar/year file organization keeps spreadsheets understandable.
- Version checks reduce accidental overwrites across devices.

### Limitations

- The app requires an internet connection.
- The app cannot be used offline.
- Google API availability directly affects the app experience.
- Browser local storage is less protected than native secure storage.
- Users may expose notes if they manually share the CalenCue folder or spreadsheet files.
- Users may accidentally edit, move, delete, or corrupt spreadsheet files.
- Calendar IDs may need sanitization or mapping to produce readable file names.
- Conflict handling is user-guided rather than automatically merged.

---

## Final Architectural Position

CalenCue should be built as a shared Kotlin Compose Multiplatform client that treats Google Calendar as the event source and user-readable spreadsheet files in Google Drive as the private notes store.

The calendar should mimic the Google Calendar experience with daily, weekly, and monthly views, plus selection from "My calendars" and "Other calendars".

Recurring events should be treated as separate occurrences for notes. Each occurrence can have its own private note.

Notes should be organized in a visible `calencue` Google Drive folder, split by calendar and year, with file-level and note-level versioning to support safe online edits across multiple clients.

The app should not include offline behavior, durable local caching, or offline save queues. It should operate online against Google services while the app is open, periodically refreshing calendar and spreadsheet data and using explicit conflict handling when versions change.

The web version should be a first-class Compose Multiplatform Wasm client that stores OAuth tokens in browser local storage and accesses Google Calendar and Google Drive directly.

This gives CalenCue the simplicity of a no-server product while preserving a realistic path to iOS, Android, desktop, and web from one shared codebase.
