# CalenCue Architecture

CalenCue is a private notes layer on top of Google Calendar. It shows the
user's calendar in a Google-Calendar-like view and lets them attach one
note to each event, written in Markdown. Notes are never written to Google Calendar; they
live in a Google Sheet in the user's own Google Drive.

Related documents:

- [`components.md`](./components.md) — component-level specifications.
- [`implementation-plan.md`](./implementation-plan.md) — phased build plan.

---

## 1. Product Scope

### In scope for v1

- Sign in with one or more Google accounts; one account is active at a time.
- Week view of the active account's Google Calendar events, visually modelled
  on Google Calendar.
- A calendar list ("My calendars" / "Other calendars") with show/hide toggles.
- Exactly one note per event occurrence, written in Markdown: create, edit, clear.
- A small icon on every event that has a note.
- An optional reminder before every event that has a note, on Android, iOS
  and desktop (D17).
- Notes stored in one Google Sheet per Google account, in that account's Drive.
- Android, iOS, desktop (JVM) and web (Kotlin/Wasm) from one
  Compose Multiplatform codebase.

### Explicitly out of scope for v1

- Creating, editing or deleting calendar events (Calendar is read-only).
- Day and month views (planned next; the layout engine is built to allow them).
- Offline use, local caches that survive a restart, background sync of
  anything but reminders.
- Rich text, attachments, more than one note per event, notes on a whole
  recurring series.
- A merged view of several accounts.
- Conflict detection between devices (see [Section 9](#9-concurrency-last-write-wins)).
- Any CalenCue-operated server.
- Search, widgets, reminders for events without a note, reminders on the web.

---

## 2. Decision Log

Decisions taken on 2026-12-29. They supersede the earlier draft of these
documents.

| # | Topic | Decision | Consequence |
|---|---|---|---|
| D1 | Accounts | Personal and Workspace accounts, each fully separate | Every piece of state is scoped to an account |
| D2 | Account presentation | One active account with a switcher, no merged view | Switching clears in-memory data and reloads |
| D3 | Audience | The author only for now; open source later | No store release work in v1; OAuth client IDs are build-time configuration and never committed |
| D4 | Recurring events | One note per occurrence | The note key is the occurrence's event id |
| D5 | Storage | One native Google Sheet per account, one row per note | No folder, no per-year or per-calendar files |
| D6 | Web sign-in | No backend; the web app re-authorises about once an hour | Web keeps only short-lived access tokens |
| D7 | Concurrent edits | Last write wins | No version columns, no conflict screen |
| D8 | First version | Week view only | Day and month views come later |
| D9 | Notes format | Text, one per event, permanently; read as Markdown since D18 | A note is a single spreadsheet cell (50,000 character limit) |
| D10 | Scopes | Read-only Calendar plus `drive.file` | The app can only see Drive files it created itself |
| D11 | Row lifetime | Rows are never deleted or reordered by the app; clearing a note blanks its text | Row positions stay stable, which keeps last-write-wins from corrupting other notes |
| D12 | Note key | Event id alone, not calendar id plus event id | A note follows the event if it appears in several of the account's calendars or is moved between them |
| D13 | Declined events | Hidden | Events the user has declined are dropped when events are loaded and never drawn |
| D14 | Desktop token storage | Unencrypted in the user profile is acceptable for v1 | No OS keychain work in v1 |
| D15 | Licence | MIT | Added with the open-source readiness work |
| D16 | iOS verification | Simulator only for now | No Apple developer team or device provisioning needed in v1 |
| D17 | Reminders (2026-12-30) | Local notifications only, no server; only for events with a note; one lead time from settings; the notification shows the event title and time and never the note text; Android, iOS and desktop, where desktop reminds only while the app is running | No push service; a change made elsewhere reaches a closed app only at its next background refresh |
| D18 | Markdown notes (2026-12-31) | A note's text is Markdown source; it is edited formatted (the `richeditor-compose` library) or as source, a preference kept per device. This replaces "plain text, permanently" in D9 | Storage is unchanged: still one cell of text, and notes written as plain text stay valid. The formatted editor writes Markdown its own way, so it only replaces the text once something is edited there, and HTML tags and character references in a note are shown as text. Images are not loaded |
| D19 | Note template (2026-12-31) | One text per account that a new note starts with, kept in a second tab, "Settings", of the account's notes spreadsheet | Every device of the account uses the same template without a server. The tab holds name and value rows, so later shared settings need no new storage. Per-device preferences stay on the device |

---

## 3. Architectural Principles

1. **Client-only.** Every client talks directly to Google. There is no CalenCue
   server, account system or copy of the user's data.
2. **Online-only.** Google Calendar and the notes sheet are the only sources of
   truth. State is held in memory while the app is open. Without a connection
   the app shows an unavailable state.
3. **Maximum shared code.** UI, state, Google API access, notes logic and
   layout maths are shared Kotlin. Platform code is limited to the OAuth user
   interaction, token storage and app bootstrap.
4. **Notes are separate from events.** Nothing is ever written to Google
   Calendar. The Calendar scopes are read-only, so the app could not do it even
   by mistake.
5. **Least privilege.** The app requests the narrowest scopes that work and can
   reach only the one Drive file it created.
6. **Simple over clever.** One user, low write rate. Prefer a design that is
   easy to reason about over one that handles rare cases automatically.

---

## 4. System Overview

```text
┌──────────────────────────── CalenCue client ─────────────────────────────┐
│                                                                          │
│  UI (Compose Multiplatform)                                              │
│    sign-in · week view · calendar drawer · event panel · settings        │
│         │ state / intents                                                │
│  View models                                                             │
│         │                                                                │
│  Application services                                                    │
│    AccountManager · CalendarRepository · NotesStore · RefreshCoordinator │
│         │                                                                │
│  Google API layer (Ktor)                                                 │
│    CalendarApi · DriveApi · SheetsApi · UserInfoApi                      │
│         │ access token                                                   │
│  Auth                                                                    │
│    GoogleAuthenticator  (platform adapter)                               │
│                                                                          │
└──────────┬──────────────────────┬─────────────────────┬──────────────────┘
           │                      │                     │
   Google OAuth 2.0      Google Calendar API     Google Drive + Sheets API
                            (read-only)          (one app-created sheet)
```

Data flows in one direction for reading: Calendar events and note rows are
loaded separately, joined in memory by event id, and rendered. Writing touches
only the notes sheet.

---

## 5. Accounts and Authentication

### 5.1 Account model

An account is identified by Google's stable subject id (`sub`), with the email,
display name and avatar URL kept for display. The app stores the list of
signed-in accounts and which one is active.

Everything else is scoped to an account: tokens, calendar visibility choices,
the notes sheet, and all in-memory data. Switching the active account discards
the in-memory calendars, events and notes and reloads them for the new account.

Signing out of an account removes its tokens and its stored preferences. The
notes sheet in Drive is untouched.

### 5.2 OAuth clients

All platforms use OAuth clients from **one Google Cloud project**. This is a
hard requirement: `drive.file` access is granted per project, so clients from
different projects cannot see each other's notes sheet.

| Platform | OAuth client type | Flow | What is stored |
|---|---|---|---|
| Desktop | Desktop app | Authorization code with PKCE, system browser, loopback redirect on `127.0.0.1` | Refresh token |
| iOS | iOS | Authorization code with PKCE in `ASWebAuthenticationSession`, reversed-client-id redirect scheme | Refresh token in the Keychain |
| Android | Android | Google Play services authorization API | Nothing; Play services holds the grant |
| Web | Web application | Google Identity Services token client (popup) | Access token only, about one hour |

No client is confidential. Google issues a "client secret" for Desktop clients
and requires it in the token request, but documents that it is not treated as a
secret for installed apps. It is still kept out of the repository.

### 5.3 Sign-in rules common to all platforms

- Scopes are requested together at first sign-in (see [Section 6](#6-permissions)).
- Google lets the user untick individual scopes on the consent screen. After
  every sign-in the app compares the granted scopes with the required set. If
  any is missing it does not create the account and explains which permission
  is needed, with a retry button.
- After a successful sign-in the app calls the OpenID userinfo endpoint to
  obtain `sub`, email, name and picture.
- Adding a second account always shows Google's account chooser. Re-authorising
  an existing account passes its email as a login hint.
- If a refresh fails with `invalid_grant`, or Google returns 401 after a
  refresh, the account moves to a "needs sign-in" state. Its data stays hidden
  until the user signs in again; other accounts are unaffected.

### 5.4 Web sessions

The browser client cannot hold a refresh token without a backend. Consequences,
all accepted under D6:

- The access token and its expiry are kept in memory and mirrored to
  `localStorage`, so a page reload within the hour does not ask again.
- When the token expires the app shows a non-blocking "Session expired —
  Reconnect" banner. Reconnecting opens the Google popup with the account's
  login hint; for an already-consented account this is normally a brief popup
  with no interaction.
- Popups must come from a user gesture. A click that needs a token (Save,
  Refresh, Reconnect) checks expiry locally first and, if expired, opens the
  popup before doing anything else.
- An unsaved note draft is kept in memory across the reconnect, so expiry never
  loses text.

### 5.5 Token storage

| Platform | Storage | Protection |
|---|---|---|
| iOS | Keychain, `AfterFirstUnlockThisDeviceOnly` | OS-protected and not carried to another device. Readable while the device is locked, once it has been unlocked after a restart: the background refresh of the reminders runs with the screen locked |
| Android | None in the app | Managed by Play services |
| Desktop | Java Preferences | Plain text in the user's profile, accepted for v1 (D14); an OS keychain is a later improvement |
| Web | `localStorage` | Readable by any script on the origin; limited to a one-hour, narrowly scoped token |

---

## 6. Permissions

| Scope | Sensitivity | Used for |
|---|---|---|
| `openid`, `email`, `profile` | Non-sensitive | Identifying the account and showing its name and avatar |
| `https://www.googleapis.com/auth/calendar.calendarlist.readonly` | Sensitive | Listing the user's calendars |
| `https://www.googleapis.com/auth/calendar.events.readonly` | Sensitive | Reading events |
| `https://www.googleapis.com/auth/drive.file` | Non-sensitive | Creating, finding, reading and writing the notes sheet |

Notes on this choice:

- The broad `spreadsheets` scope is deliberately not requested. The Sheets API
  accepts `drive.file` for files the app created, which is all it needs.
- No scope allows writing to Calendar.
- Reading the account's Calendar settings (for example the week start) would
  need another scope, so those are app settings instead.
- If a required call turns out not to be covered by the two narrow Calendar
  scopes, the fallback is the single `calendar.readonly` scope. This must be
  confirmed during the first API integration step.

---

## 7. Calendar Data

Google Calendar is the source of truth for calendars and events and is only
ever read.

### 7.1 Calendars

- Loaded from `calendarList.list` for the active account.
- Entries marked `hidden` or `deleted` are dropped.
- **My calendars** are those with access role `owner`; everything else is
  **Other calendars**.
- A calendar's colour comes from its `backgroundColor`.
- Initial visibility follows Google's own `selected` flag. Changes made in
  CalenCue are stored per account as overrides and never written back.

### 7.2 Events

- Loaded per visible calendar with `events.list` for the visible week, with
  `singleEvents=true` so recurring events arrive as individual occurrences.
- Working-location entries are excluded; all other event types are shown.
- Cancelled occurrences are not returned and therefore not shown.
- Timed events are instants and are displayed in the device's time zone.
  All-day events are dates with an exclusive end date and are not shifted by
  time zone.
- An event's colour is its own colour if it has one, otherwise its calendar's.
- Events with no readable title (free/busy-only access) show as "Busy"; events
  with an empty title show as "(No title)".
- The user's own response is taken from the attendee entry marked `self`.
  Declined events are not shown at all (D13); unanswered and tentative ones
  are drawn outlined.

### 7.3 Event identity

With `singleEvents=true`, every occurrence has its own `id`. For an occurrence
of a recurring event the id is derived from the series id and the original
start time, so it stays the same when that occurrence is rescheduled or edited
on its own. This id is the note key (D4, D12).

Properties of this choice:

- Renaming or rescheduling an event keeps its note.
- An invitation has the same id in every attendee's calendar. Within one
  account, a meeting that shows up in both the user's calendar and a
  colleague's subscribed calendar therefore shows the same note in both places.
- Moving an event to another calendar keeps its id and its note.

Known gaps, accepted for v1:

- Editing a series with "this and following events" creates a new series with
  new ids. Notes already written on those later occurrences stay in the sheet
  but no longer match an event.
- A deleted or cancelled event leaves its note row in the sheet, invisible in
  the app.
- Event ids are only guaranteed unique within a calendar. Google-generated ids
  are long random strings, so a clash across calendars is not a practical
  concern.

---

## 8. Notes Storage

### 8.1 The file

- One native Google Sheet per account, created in the root of that account's
  My Drive with the name **CalenCue notes**.
- It is created lazily, on the first note save. Reading notes for an account
  that has no sheet yet is simply an empty result.
- The file carries Drive `appProperties` `calencue=notes` and `schema=1`. These
  are private to the OAuth project and survive renaming or moving the file, so
  the app locates its sheet by querying for them rather than by name or folder.
- The app looks the sheet up through Drive once and keeps the id in memory.
  Before every load and every save it asks Drive whether that file still
  exists and is not in the trash; if not, the id is forgotten and the lookup
  runs again. Trashed files are ignored.
- If more than one matching file exists (two devices created one at the same
  moment), the oldest is used.

### 8.2 The sheet

The tab named **Notes** holds the notes. Row 1 is a frozen header; every later
row is one note. A second tab, **Settings**, is described in 8.5.

| Column | Header | Content | Example |
|---|---|---|---|
| A | Event start | Start of the event when the note was last saved: ISO date-time with offset, or ISO date for all-day events | `2026-12-29T15:00:00+01:00` |
| B | Event title | Title when the note was last saved | `Weekly 1:1` |
| C | Note | The note text | free text |
| D | Updated at | UTC instant of the last save | `2026-12-29T14:03:11Z` |
| E | Event ID | The note key | `abc123_20261229T140000Z` |
| F | Calendar ID | Calendar the event was opened from when last saved | `primary@example.com` |

Columns A, B and F exist only so a person reading the sheet can tell what each
note belongs to. The app matches notes to events using column E alone.

Rules:

- Values are written raw, never parsed, so text beginning with `=` or looking
  like a number or date is stored as typed.
- A row whose note text is blank means "no note".
- If the same event id appears in several rows, the last row wins.
- The app never deletes, inserts in the middle, or reorders rows (D11).
  Clearing a note blanks column C and updates column D.
- The tab carries a warning-only protection, so editing it by hand in Google
  Sheets shows a warning but is not blocked.
- A cell holds at most 50,000 characters; the editor enforces this limit.
- If the header row is not what the app expects, notes are disabled for that
  account with an explanatory message and a link to open the sheet. A file
  with no header at all is treated as half-created and is initialised.

### 8.3 Reading

One request reads all note rows for the account. The result is turned into an
in-memory map from event id to note, which is joined to whatever events are on
screen. Years of plain-text notes are a small payload, so there is no paging or
partial loading.

### 8.4 Writing

Saving a note for an event:

1. Ensure the sheet exists (locate it, or create and initialise it).
2. Read the event-id column to find the last row with this event id.
3. If a row exists, overwrite that row. If not, append a new row.
4. Update the in-memory map.

Clearing a note is the same with blank text. If no row exists there is nothing
to do.

Step 2 is re-run on every save rather than trusting row numbers from an earlier
read, which shrinks the window in which another client could have changed the
sheet to a single request round-trip.

### 8.5 The settings tab

What the devices of an account share besides the notes is kept in a second tab
named **Settings** (D19). Row 1 is a frozen header, "Setting" and "Value"; every
later row is one setting, found by its name in column A. The only setting so far
is `Note template`: the Markdown text that the editor of an event without a
note starts with.

- The tab is added by the first save of a setting; a spreadsheet without it
  simply has no settings. Reading the notes reads this tab as well, in a second
  request.
- A setting is written to the row that already has its name, or to the row
  after the last one. Rows are never deleted or reordered, and a row with a
  name the app does not know is left alone. A blank value means "not set".
- Values are written raw and hold at most 50,000 characters, like notes.
- Saving is last write wins, like notes.
- The template is only put into the editor; it becomes a note when it is saved.
  An editor that shows nothing but the template has no unsaved changes.

---

## 9. Concurrency: Last Write Wins

There is no version tracking and no conflict screen (D7). The Sheets API has no
"write only if unchanged" primitive, so any stronger scheme would still be
check-then-write.

What can happen, and what the design does about it:

| Situation | Result |
|---|---|
| Two devices save the same existing note | The later save overwrites the earlier one silently |
| Two devices create a note for the same event at the same moment | Two rows; the last row wins on read and is the one later saves update |
| One device has a stale copy open and saves | It overwrites the newer text |
| Rows shift under a writer | Cannot be caused by the app, because it never deletes or reorders rows |
| The user sorts or deletes rows by hand while a save is in flight | A save could land on the wrong row; the warning-only protection exists to discourage this |

To make stale overwrites less likely, opening an event's note re-reads the
sheet if the in-memory copy is older than a short threshold, and the periodic
refresh keeps the copy current while the app is open.

---

## 10. Refresh Model

The app reloads data:

- when it starts and an account is active,
- when the active account changes,
- when the visible week changes,
- when a calendar is shown (its events are fetched; hiding needs no request),
- when the app returns to the foreground,
- every five minutes while it is in the foreground,
- when the user presses Refresh,
- after every note save (in-memory update only, no reload).

A refresh loads the calendar list, the events of every visible calendar for the
visible week, and all note rows. Calendars are fetched in parallel with a small
concurrency limit. Results for a week the user has already navigated away from
are discarded.

Weeks already loaded in this session are kept in memory, shown immediately when
revisited, and refreshed in the background. Nothing is written to disk.

An open note editor is never overwritten by a refresh.

### 10.1 Reminders

Reminders are off until the user turns them on in the settings, which is also
when the system's notification permission is requested. While they are on, the
app keeps the platform's pending notifications equal to this plan:

- every timed event in the next seven days that has a note,
- in every signed-in account, not only the active one,
- only from calendars that are shown in the week view,
- at the chosen lead time before the start: 1, 5, 10, 30 or 60 minutes, or a
  custom number of minutes up to one day,
- at most 48, earliest first.

All-day events get no reminder. A reminder whose time has already passed is
not sent late.

The plan is recomputed when reminders are turned on, when an account signs in
or out, every fifteen minutes while the app runs, when the app comes to the
foreground after more than a minute, and at every background wake-up. A note
written on another device is found only by one of these looks: nothing tells
a sleeping device about it. A saved or cleared note and a changed lead time update it from the
events already in memory, without asking Google Calendar again, unless the
note is for an event that is not in memory yet: that event was created since
the last look, and the events are fetched again at once. If Google cannot be
reached, what was scheduled before stays in place. That also holds right after
a start, when the system may hold reminders from an earlier run: nothing is
replaced until the events of every account that is signed in and usable have
been looked up once.

An account without any note costs one read of its notes sheet and no Calendar
request.

| Platform | Delivery | While the app is not open |
|---|---|---|
| Android | One alarm per reminder; a broadcast receiver posts the notification | WorkManager wakes the app about every fifteen minutes when a network is available, also after a restart of the device |
| iOS | Local notifications handed to the system | A background app refresh task, which iOS runs when it chooses and not at all if the app was force-quit or background refresh is switched off |
| Desktop | A timer inside the app; the notification is shown through the operating system | Nothing: reminders appear only while the app is running |
| Web | None | None |

Because there is no server, an event moved or a note written on another device
reaches a closed app only at its next background wake-up.

---

## 11. Failure Handling

| Failure | Behaviour |
|---|---|
| No network | Full-screen "You're offline" state when nothing is loaded yet; otherwise a banner over the last loaded data, with Retry |
| One calendar fails to load | The rest are shown; a banner names the calendar that failed |
| 401 after a token refresh | Account moves to "needs sign-in" |
| Missing scope | Sign-in is rejected with an explanation |
| 429 or 5xx from Google | Up to three retries with exponential backoff and jitter, then an error with Retry. A 5xx is retried only for requests that are safe to repeat (GET and PUT), so that a create or append is never applied twice |
| Notes sheet header unrecognised | Notes disabled for the account, events still shown, link to the sheet |
| Notes sheet deleted or moved to the trash while the app is open | Next read finds no sheet; next save creates a new one and tells the user. If another notes sheet exists, it is used instead and nothing is created |
| First save fails after the file is created but before it is initialised | The file is kept; the retry initialises it and saves into it |
| Save fails | The editor stays open with the text intact, shows the error and offers Retry; nothing is queued |
| App closed with unsaved text | The text is lost; closing the editor with unsaved changes asks for confirmation |

---

## 12. Privacy and Security

- Notes are never sent to Google Calendar and never appear to event attendees.
- Notes are stored in a spreadsheet owned by the user and private by default.
  Sharing that file by hand exposes the notes; the settings screen says so.
- On a Workspace account the sheet lives on the organisation's Drive, where
  administrators can technically access it. The sign-in screen says so.
- The app can read no Drive file other than the one it created.
- Tokens and note text are never logged.
- A reminder notification contains the event's title and start time and the
  words "You have a note". The note's text is never put into a notification,
  so it cannot appear on a lock screen.
- Pending reminders are held by the operating system until they are shown or
  replaced: by the alarm service on Android and by the notification centre on
  iOS. This is the only place where event titles outlive the app's memory.
- OAuth client ids and the desktop client secret are supplied at build time
  from untracked configuration.
- Workspace administrators can block third-party apps. If the work account is
  blocked, an administrator must allow the OAuth client; nothing in the app can
  work around it.

---

## 13. Cross-Platform Strategy

Shared (`:shared`, `commonMain`): all UI, view models, the week layout engine,
account management, Google API clients, notes storage, refresh logic, settings,
dependency wiring and the PKCE flow logic.

Per platform:

| Platform | Platform-specific code |
|---|---|
| Android | Play services authorization adapter, activity hook for the consent screen, alarms, notification receiver and WorkManager worker for reminders, app entry point |
| iOS | `ASWebAuthenticationSession` adapter, Keychain-backed settings, SHA-256 and random bytes, local notifications and the background refresh task for reminders, view controller entry point |
| Desktop | Loopback redirect server, browser launch, Preferences-backed settings, SHA-256 and random bytes, in-app reminder timer, window entry point |
| Web | Google Identity Services interop, `localStorage`-backed settings, page entry point; no reminders |

The web app is a Kotlin/Wasm build only; its code is in the `webMain` source
set. It needs a browser with WasmGC: Chrome 119, Firefox 120, Safari 18.2 or
newer. A plain JavaScript build for older browsers was dropped on 2026-12-30
to halve the web build and test work.

---

## 14. Google Cloud Setup

Needed once by anyone building the app. Client ids are not in the repository.

1. Create a Google Cloud project.
2. Enable the Google Calendar API, Google Drive API and Google Sheets API.
3. Configure the OAuth consent screen with user type **External** and add the
   scopes from [Section 6](#6-permissions).
4. Set the publishing status to **In production**. An app left in "Testing"
   has its refresh tokens revoked after seven days. Unverified production apps
   show a "Google hasn't verified this app" warning and are capped at 100
   users, which is fine for personal use.
5. Create four OAuth clients in that project: Desktop app, iOS (bundle id),
   Android (package name and signing certificate SHA-1) and Web application
   (authorised JavaScript origins for local development and for the deployed
   site).
6. Put the client ids, and the desktop client secret, into the untracked local
   build configuration described in `implementation-plan.md`.
7. For a Workspace account whose administrator restricts third-party apps, ask
   the administrator to mark the OAuth client as trusted.

Publishing the app for general use would additionally require Google's OAuth
verification for the sensitive Calendar scopes, a privacy policy and a
verified domain. That is outside v1.

---

## 15. Known Limitations

- Requires a connection at all times.
- The web app asks to reconnect roughly every hour.
- Simultaneous edits on two devices can silently lose one of them.
- Notes on occurrences of a series later split with "this and following" lose
  their event.
- Notes on deleted events remain in the sheet but are not shown in the app.
- A build made with a different Google Cloud project cannot see an existing
  notes sheet.
- Hand-editing the sheet while the app is saving can misplace a save.
- The time grid always shows 24 wall-clock hours; days with a daylight-saving
  change are drawn approximately.
- Desktop tokens are stored unencrypted in the user profile.
- Declined events cannot be seen or annotated in the app.
- The iOS app is verified on the simulator only.
- Events are shown in the device time zone, not the Google account's.
- Reminders exist only for events with a note, and not on the web. On desktop
  they need the app to be running. On iOS their freshness depends on how often
  the system grants a background refresh.
- A reminder can be out of date if the event or its note was changed on
  another device since the app last refreshed.
- Tapping a reminder opens the app, not the event.
- On desktop a reminder carries the app's name and icon only in the packaged
  macOS app and on Windows, where the app keeps an icon in the menu bar or
  notification area for that purpose. Started from Gradle on macOS it appears
  under "Script Editor". The Windows and Linux paths have not been tried on a
  real machine.

---

## 16. Future Directions

Not planned in detail; listed so v1 does not block them.

- Day and month views on the same layout engine and data model.
- A list of notes whose event can no longer be found.
- Opening an existing notes sheet with the Drive picker, to recover from a
  changed Google Cloud project.
- OS keychain storage on desktop.
- Merging duplicate sheets or rows.
- A token-exchange backend, only if the hourly web reconnect proves too
  disruptive.
- Google OAuth verification and store releases.
