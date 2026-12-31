# CalenCue Implementation Plan

How CalenCue v1 gets built, phase by phase. It implements
[`architecture.md`](./architecture.md) using the components specified in
[`components.md`](./components.md). Section references such as "components §8"
point into those documents.

---

## 1. Current State

As of 2026-12-30 all thirteen phases are implemented in code. What remains is
verification that cannot be automated. The project owner has signed in with a
real Google account and used the app on desktop and on the iOS simulator; web,
Android and a physical iOS device have not been tried yet.

| Area | State |
|---|---|
| Modules | `:shared`, `:androidApp`, `:desktopApp`, `:webApp`, and the `iosApp` Xcode project |
| Targets in `:shared` | Android, iOS (arm64 and simulator arm64), JVM, Wasm (the JS target was dropped on 2026-12-30) |
| Toolchain | Kotlin 2.5.0, AGP 9.4.1, Gradle 9.9.4, compile SDK 37.1 |
| Domain, week layout, week view | Done, unit-tested |
| Accounts and sign-in | Done for all four platforms: PKCE with a loopback listener on desktop, PKCE with `ASWebAuthenticationSession` and the Keychain on iOS, the Play services authorization API on Android, Google Identity Services on the web |
| Google API layer, calendar repository, notes store | Done, tested against in-memory fakes and a mock HTTP engine |
| Refresh coordinator, state holders, screens | Done; screens are rendered off-screen by `:shared:jvmTest` into `shared/build/screenshots/` |
| Markdown notes (D18) | Done on 2026-12-31: formatted and source editing in `ui.NoteEditor`; checked in unit tests and off-screen renders only, not yet typed into on any device |
| Tests | Kotest 6.3.0; green on JVM, Android host, iOS simulator and Wasm |
| CI | `.github/workflows/build.yaml` builds and tests each platform in a job of its own (desktop, Android, web, iOS), without linking the iOS frameworks, which only an Xcode build needs |
| Licence and docs | MIT `LICENSE`, `README.md`, `PRIVACY.md` |

Not yet done:

| Item | Why |
|---|---|
| The "Manual check" lists in Section 4 | Not worked through systematically on any platform; web and Android not started |
| Phase 10, task 8: web hosting | Open question Q1 |
| Phase 11, task 6: swipe between weeks on a phone | Deferred; the arrows and horizontal day scrolling work |
| Phase 13, task 6: desktop packaging check | Not run |
| Reminders (added after the plan, D17): a reminder for a real event outside iOS, iOS background refresh, Android, Windows, Linux, the packaged macOS app | A reminder for a real event was seen on iOS, and the test reminder on iOS and on macOS started from Gradle, on 2026-12-30; the shared logic and the desktop timer are tested automatically |

Identifiers that the Google Cloud setup depends on:

| Platform | Identifier |
|---|---|
| Android package | `io.github.vooft.calencue` |
| iOS bundle id | `io.github.vooft.calencue.calencue` followed by the team id from `iosApp/Configuration/Config.xcconfig` |
| Web dev origin | `http://localhost:8080` |

---

## 2. Approach

- **Desktop first.** Desktop has the simplest OAuth flow and hot reload, so the
  whole product is built and proven there. Web, Android and iOS then only need
  their sign-in adapter and shell work.
- **Pure logic before UI.** Domain, layout and notes logic are written and
  tested without Compose or network.
- **Fakes at every boundary.** Each service is an interface with an in-memory
  fake, so the UI can be built against fake data and every phase is testable
  without Google.
- **Every phase ends green.** `./gradlew build` passes on all targets at the
  end of each phase, with the phase's tests included.

### Milestones

| Milestone | After phase | Meaning |
|---|---|---|
| M0 | 3 | Week view renders fake data on desktop |
| M1 | 7 | Desktop: real sign-in, real events, notes saved to the sheet |
| M2 | 9 | Desktop is feature-complete for v1 |
| M3 | 10 | Web works |
| M4 | 11 | Android works |
| M5 | 12 | iOS works |
| M6 | 13 | Ready to open-source |

---

## 3. Prerequisite: Google Cloud Setup

Manual steps for the project owner. Needed before Phase 4 can be verified
against Google; Phases 0 to 3 do not need it.

1. Create a Google Cloud project.
2. Enable the Google Calendar API, Google Drive API and Google Sheets API.
3. OAuth consent screen: user type External; app name CalenCue; add the scopes
   `openid`, `email`, `profile`, `calendar.calendarlist.readonly`,
   `calendar.events.readonly`, `drive.file`.
4. Set the publishing status to In production, so refresh tokens are not
   revoked after seven days.
5. Create the **Desktop app** OAuth client. Note its client id and secret.
6. Create the **Web application** client with authorised JavaScript origin
   `http://localhost:8080`. Add the deployed origin once hosting is decided.
7. Create the **Android** client with the package name above and the SHA-1 of
   the debug keystore (`./gradlew :androidApp:signingReport`).
8. Create the **iOS** client with the bundle id above.
9. Add to `local.properties`:

   ```properties
   calencue.google.desktop.clientId=...
   calencue.google.desktop.clientSecret=...
   calencue.google.web.clientId=...
   calencue.google.ios.clientId=...
   ```

10. Sign in once with the work account. If Google reports the app is blocked,
    ask the Workspace administrator to trust the OAuth client.

Steps 6 to 8 can wait until the phase for that platform.

---

## 4. Phases

Each phase lists its tasks, the tests it adds and what "done" means.

### Phase 0 — Project Skeleton

Goal: the structure everything else plugs into.

Tasks:

1. Create the packages from components §1 under
   `shared/src/commonMain/kotlin/io/github/vooft/calencue/`.
2. Build configuration generation (components §3):
   - a Gradle task in `shared/build.gradle.kts` that reads environment
     variables and `local.properties` and writes `BuildConfig.kt` into
     `shared/build/generated/calencue/commonMain/kotlin`;
   - register that directory as a `commonMain` source directory and make
     Kotlin compilation depend on the task;
   - declare the inputs so the configuration cache stays valid;
   - add `local.properties.example` listing the four keys with empty values.
3. `Logger` interface with a `println` implementation and a no-op for tests.
4. Koin: `commonModule` and an `expect val platformModule` with an actual per
   target, initially providing only the Ktor engine. Start Koin in each entry
   point (`MainActivity`, desktop `main`, web `main`, `MainViewController`).
5. Theme: `CalenCueTheme` with light and dark Material 3 schemes
   (components §11.10).
6. `AppRoot` replacing the placeholder in `App.kt`, rendering
   `NotConfiguredScreen` when the current platform's client id is blank and a
   placeholder otherwise.
7. Remove the `Platform` expect/actual once nothing uses it.
8. Add the `INTERNET` permission to the Android manifest.
9. GitHub Actions workflow: on push and pull request, run `./gradlew build` on
   a macOS runner (required for the iOS targets), with Gradle caching.

Tests: a spec asserting the generated `BuildConfig` exists and is readable in
common code.

Done when: all four apps start and show either the not-configured screen or
the placeholder; CI is green.

### Phase 1 — Domain Model

Goal: the pure models and date logic (components §4).

Tasks:

1. `Account`, `CalendarInfo`, `CalendarGroup`, `EventTime`, `ResponseStatus`,
   `CalendarEvent`, `Note`.
2. `Week`: `containing`, `days`, `next`, `previous`, the instant range for a
   time zone, and the top-bar title ("December 2026" or
   "Dec 2026 – Jan 2027").
3. Colour helpers: parse `#rrggbb` to ARGB; choose black or white text by
   contrast.
4. Formatting helpers for time ranges in 24-hour and 12-hour form. Month and
   weekday names are English constants in v1.
5. Fake data builders in `commonTest` and a `FakeData` object in `commonMain`
   used by previews: a realistic week with overlaps, all-day and multi-day
   events, a midnight-crossing event and several notes.

Tests:

- `Week.containing` for Monday, Sunday and Saturday starts, across month and
  year boundaries.
- Week instant range in a zone with a daylight-saving change inside the week.
- Colour parsing and contrast choice.
- Time-range formatting in both formats, including midnight and noon.

Done when: tests pass on all targets.

### Phase 2 — Week Layout Engine

Goal: `layoutWeek` exactly as specified in components §12.

Tasks:

1. `TimedSegment`, `PositionedSegment`, `AllDayBar`, `WeekLayout`.
2. Classification and day splitting.
3. Minimum duration.
4. Clustering, lane assignment, span expansion.
5. All-day row packing with clipping and continuation flags.

Tests, each a small table of inputs and expected lanes:

- A single event; two events back to back (no overlap); two overlapping.
- Three events where A overlaps B and B overlaps C but A does not overlap C.
- A long event with three short ones nested in it.
- Span: an event in lane 0 expands across a free lane 1.
- A 5-minute event next to an event starting 10 minutes later (overlap caused
  only by the minimum duration).
- An event from 23:00 to 01:00 producing two segments with continuation flags.
- An event ending exactly at midnight producing one segment.
- A zero-length event.
- A 30-hour timed event landing in the all-day area.
- All-day events: single day, multi-day, starting before the week, ending
  after it, and four overlapping bars producing four rows.
- Deterministic output when inputs are shuffled.

Done when: tests pass on all targets.

### Phase 3 — Week View UI on Fake Data

Goal: the centrepiece UI, developed with desktop hot reload against
`FakeData`. No network, no auth.

Tasks, in order:

1. `ui.icons`: the `ImageVector`s needed (menu, chevrons, refresh, note,
   close, settings, check, warning, open-in-new, add, sign-out).
2. `DayHeaderRow` with today highlighted.
3. `TimeGrid`: gutter, hour lines, vertical scroll, initial scroll position.
4. `TimedEventBlock` placed from `PositionedSegment`: colour, text, response
   styling, past dimming, note indicator in both sizes.
5. `AllDayArea`: bars, continuation cues, collapse to three rows with
   "+N more".
6. `CurrentTimeIndicator` driven by an injected clock, ticking each minute.
7. `WeekView` composing the above, with selection outline and tap callbacks.
8. Narrow-screen behaviour: horizontally scrollable day columns with pinned
   gutter, snapping, synchronised header and all-day area.
9. `TopBar` with today, previous, next, title, progress and refresh, plus
   keyboard shortcuts.
10. A `WeekViewModel` wired to a `FakeRefreshCoordinator` so week navigation
    works end to end on fake data.
11. Previews for light and dark, compact and expanded widths.

Tests: `WeekViewModel` navigation (previous, next, today) and title.

Manual check on desktop, then a quick run of the web and Android builds to
catch rendering differences early:

- Lay the window beside Google Calendar's week view showing similar events and
  compare spacing, colours, overlap layout and typography.
- Resize from wide to phone width; columns start scrolling, gutter stays.
- Scroll performance stays smooth with about 100 events in the week.

Done when: M0 — the fake week looks and behaves like Google Calendar's week
view on desktop.

### Phase 4 — Accounts and Desktop Sign-In

Goal: real Google sign-in on desktop with multiple accounts
(components §5, §10).

Tasks:

1. `AppSettings` and the settings keys; desktop `platformModule` provides the
   two `PreferencesSettings` instances; other platforms provide their
   preference backends now and token backends in their own phases.
2. `GoogleScopes`, `SignInResult`, `TokenResult`, `GoogleAuthenticator`.
3. `PkceAuthenticator` in `commonMain`: URL building, state check, code
   exchange, scope check, refresh with single-flight, revoke.
4. `TokenStore` over `Settings`, storing one JSON value per account.
5. `UserInfoApi`.
6. Desktop `AuthBrowser` (loopback server, browser launch, timeout,
   cancellation) and `PkceCrypto`.
7. `AccountManager` with persisted accounts and active id.
8. `SignInScreen`, and in `AppRoot` the switch between sign-in and main.
9. Account section of the drawer: list, switch, add, sign out, "sign in
   again". The rest of the drawer comes in Phase 8.
10. Temporary `UnavailableAuthenticator` for the platforms that have no real
    adapter yet, so they keep building; it reports "sign-in is not available
    on this platform yet". No platform uses it any more.

Tests:

- PKCE challenge against the RFC 7636 vector.
- Authorisation URL contains every required parameter, correctly encoded.
- Redirect with mismatched state, with `error=access_denied`, and with a
  missing code.
- Token exchange success; response lacking a required scope gives
  `MissingScopes`.
- Refresh: token reused while valid, refreshed when near expiry, two
  concurrent callers trigger one refresh, `invalid_grant` gives `NeedsSignIn`,
  network failure gives `Failed`.
- `AccountManager`: add, add the same account twice, switch, sign out the
  active account, persistence across a new instance.

Manual check: sign in with the personal account; add the work account; switch;
restart the app and remain signed in; untick the Drive permission on Google's
consent screen and see the explanation; sign out.

Done when: both accounts can be signed in on desktop and survive a restart.

### Phase 5 — Google API Layer and Real Events

Goal: the week view shows the active account's real calendar
(components §6, §7).

Tasks:

1. `GoogleHttp`: client configuration, bearer injection, 401 retry, retry
   policy, error mapping.
2. DTOs and `CalendarApi` with paging.
3. `CalendarRepository` with the mapping rules and the event colour table.
4. A first, minimal `RefreshCoordinator`: load calendars and events for the
   shown week for the active account, cancel on week or account change. All
   calendars with `visibleByDefault` are shown; toggling comes in Phase 8.
5. Replace the fake coordinator in `WeekViewModel`.
6. Confirm that the two narrow Calendar scopes cover both calls. If not,
   switch `GoogleScopes` to `calendar.readonly` and update architecture §6.

Tests:

- `GoogleHttp`: header set; 401 then success after forced refresh; two 401s
  mark the account; 429 retried; 404 and 403 mapped; I/O error mapped to
  `Offline`.
- `CalendarApi`: paging over two pages for both calls; calendar id encoding.
- `CalendarRepository`: one fixture per mapping rule in components §7.
- Coordinator: week change cancels the previous load; one failing calendar is
  reported while others load.

Manual check: compare a busy week with Google Calendar for both accounts —
same events, times, colours; recurring occurrences present; all-day and
multi-day events correct; declined events absent; tentative and unanswered
events outlined.

Done when: real events render for both accounts on desktop.

### Phase 6 — Notes Storage

Goal: the notes sheet, without UI (components §6.4, §6.5, §8).

Tasks:

1. `DriveApi` and `SheetsApi` with their DTOs.
2. `NoteRowCodec`.
3. Sheet initialisation batch.
4. `NotesStore`: locate, load, save, clear, state flow, sheet URL, 404
   recovery.
5. In-memory `FakeDriveApi` and `FakeSheetsApi` in `commonTest` that model a
   grid of cells, including the API's omission of trailing empty cells.

Tests:

- Codec round trip for timed and all-day events; lenient timestamp parsing;
  short rows padded.
- Text starting with `=`, a number-like note and a multi-line note are stored
  and read back unchanged.
- Load with no sheet gives an empty map and makes no write.
- First save creates and initialises the sheet, then appends.
- Second save for the same event overwrites the same row.
- Clear blanks the text, keeps the row, removes the note from the map.
- Clear with no existing row writes nothing; clear with no sheet creates
  nothing.
- Duplicate rows: last wins on load, and save updates the last one.
- Unexpected header gives `Unavailable`.
- A matching but empty file is initialised on load.
- 404 on save recreates the sheet once.
- Two matching files: the oldest is used.
- Text over the limit is rejected.

Manual check through a temporary debug action on desktop: save a note, open
the sheet in Google Sheets, confirm the header, formatting, protection warning
and row contents; edit the note cell by hand and reload.

Done when: tests pass and the sheet looks right in Google Sheets.

### Phase 7 — Event Panel and Note Editor

Goal: the product's core loop on desktop (components §11.7).

Tasks:

1. `EventPanelViewModel`: selected event, draft, save state, unsaved-changes
   guard, re-read of stale notes on open.
2. `EventPanel` layouts for expanded (side panel), medium (bottom sheet) and
   compact (full screen).
3. Event details section with "Join meeting" and "Open in Google Calendar"
   links, opened through an `expect`/`actual` URL opener.
4. Note editor: field, counter, Save, Delete with confirmation, saving and
   error states, keyboard shortcut.
5. Unsaved-changes dialog on close, on selecting another event, on week
   change and on account switch.
6. Notes joined into the week view: load notes alongside events in the
   coordinator and feed the indicator.
7. Remove the Phase 6 debug action.

Tests:

- Draft equals saved text: Save disabled. Draft differs: enabled.
- Save success updates the saved text and the notes map.
- Save failure keeps the draft and exposes the error; retry succeeds.
- Delete saves blank text and the indicator disappears.
- Closing with changes requests confirmation; Discard drops the draft.
- A notes refresh while typing does not replace the draft.
- Length limit enforced.

Manual check: write a note, see the icon, restart, see it again; edit it;
delete it; write notes on two occurrences of the same recurring meeting and
confirm they are independent; reschedule one occurrence in Google Calendar and
confirm its note follows; switch account and confirm notes are separate and
each account has its own sheet.

Done when: M1.

### Phase 8 — Calendar List, Settings and Refresh

Goal: everything else on the main screen (components §9, §11.5, §11.8).

Tasks:

1. Calendar sections of the drawer with grouping, colours and toggles;
   visibility overrides persisted per account.
2. Drawer behaviour per width class; collapse state on expanded.
3. Coordinator: fetch-on-show, local filter on hide, in-session week cache
   with stale-while-revalidate, concurrency limit.
4. Foreground and background observation and the five-minute refresh.
5. `SettingsDialog` and `SettingsViewModel`; week start, time format and theme
   applied live.
6. "Open notes spreadsheet" in the drawer and settings.

Tests:

- Showing a calendar fetches only that calendar; hiding fetches nothing.
- Overrides persist and apply over Google's `selected`.
- Cached week shown immediately, then replaced by fresh data.
- Periodic refresh fires on virtual time only while in the foreground.
- Foreground return refreshes only when data is older than a minute.
- Changing the week start re-derives the current week.

Manual check: toggle calendars; change every setting; leave the app in the
background, add an event in Google Calendar, return and see it appear.

Done when: all main-screen features work on desktop.

### Phase 9 — Failure States

Goal: every row of the failure table in architecture §11 behaves as written.

Tasks:

1. Banner host with the priority order from components §11.9.
2. Offline full-screen state and offline banner with Retry.
3. Partial calendar failure banner.
4. Needs-sign-in handling end to end, including the drawer warning mark.
5. Notes-unavailable state in the banner and the event panel.
6. Recreated-sheet notice.
7. Review of all user-facing strings; move them into one `Strings` object.

Tests: banner priority; each failure mapped to the right state in the
coordinator and view models.

Manual check on desktop:

- Disconnect the network at start, mid-session and during a save.
- Revoke the app's access in the Google account settings while it is running.
- Rename a header cell in the sheet; restore it.
- Move the sheet to the trash while the app is open, then save a note.
- Rename and move the sheet into a folder; notes still load.

Done when: M2 — desktop is feature-complete.

### Phase 10 — Web

Goal: the same app in the browser with Google Identity Services
(architecture §5.4, components §5.4).

Tasks:

1. `webMain` interop for Google Identity Services: script loading, token
   client, request with prompt or login hint, revoke.
2. `PopupTokenAuthenticator` in `commonMain` over a `GisTokenClient` in
   `webMain`, with per-account tokens in `localStorage`.
3. Session-expired banner and "Reconnect"; gesture-safe token check on Save,
   Refresh and Reconnect clicks.
4. Draft preservation across reconnect.
5. Web `platformModule`: `StorageSettings` instances, Js engine.
6. `index.html`: title, favicon, a loading indicator before the canvas
   appears.
7. Confirm Google API calls succeed from the browser origin and that the
   content security policy, if any, allows the Google script and endpoints.
8. Decide and document hosting; add the deployed origin to the Web client.

Tests: token expiry logic and storage round trip in `commonTest`; the
JavaScript interop in `webTest` against a stand-in for Google's script, run in
the browser on `wasmJs`.

Manual check in Chrome, Firefox and Safari:

- Sign in, add the second account, switch.
- Reload within the hour without being asked again.
- Force expiry (shorten the stored expiry), then Reconnect; then expire with
  an unsaved draft and press Save.
- Popup blocker enabled.
- Keyboard shortcuts do not fire while typing in the note field.
- Narrow window layout.

Done when: M3.

### Phase 11 — Android

Goal: sign-in through Play services and a phone-quality layout.

Tasks:

1. Add the Play services auth dependency to the catalog and `androidMain`.
2. Activity holder and activity-result launcher registration in
   `MainActivity`.
3. `PlayServicesAuthenticator` (components §5.4), checking the current API in
   Google's documentation first.
4. Android `platformModule`: `SharedPreferencesSettings`, OkHttp engine,
   application context.
5. System back handling in the order from components §11.1.
6. Compact layout pass: full-screen event panel with the keyboard open, inset
   handling, horizontal day scrolling and swipe between weeks.
7. Register the release signing certificate's SHA-1 when a release build is
   first made.

Tests: none new in common; adapter verified manually.

Manual check on a phone and a tablet or foldable emulator:

- Sign in with a device account; add a second; switch; sign out.
- Kill and reopen the app; still signed in.
- Rotate while editing a note; the draft survives.
- Background for more than an hour, return, save a note.
- Revoke access in the Google account, return to the app.

Done when: M4.

### Phase 12 — iOS

Goal: sign-in through `ASWebAuthenticationSession` and a working iOS build.

Tasks:

1. iOS `AuthBrowser` using `ASWebAuthenticationSession`, with a presentation
   anchor obtained from the key window.
2. iOS `PkceCrypto`.
3. iOS `platformModule`: `KeychainSettings` for tokens,
   `NSUserDefaultsSettings` for preferences, Darwin engine.
4. Derive the redirect scheme from `IOS_CLIENT_ID`.
5. Safe-area and keyboard handling for the event panel.

v1 is verified on the simulator only, so no Apple developer team, signing or
device provisioning is set up.

Tests: `PkceCrypto` against the RFC vector in `iosTest`.

Manual check on iPhone and iPad simulators:

- Sign in, cancel sign-in, add a second account, switch, sign out.
- Relaunch; still signed in.
- Background for more than an hour, return, save a note.
- iPad split view at several widths.

Done when: M5.

### Phase 13 — Open-Source Readiness

Goal: someone else can clone, configure and run it.

Tasks:

1. Add the MIT `LICENSE` file.
2. Rewrite `README.md`: what the app is, screenshots, how notes are stored,
   the privacy model, the Google Cloud setup from Section 3, run commands per
   platform, known limitations.
3. Confirm no client id, secret, team id or personal identifier is in the
   repository or its history.
4. `PRIVACY.md` stating exactly what the app accesses and where data lives.
5. App icon and name on all platforms.
6. Desktop packaging check: `./gradlew :desktopApp:packageDistributionForCurrentOS`.
7. CI builds from a clean clone with no configuration.

Done when: M6 — a fresh clone builds, and with client ids configured it runs
on all four platforms.

---

## 5. After v1

In rough priority order; none is designed in detail yet.

1. **Day view.** One-column use of the existing time grid; the natural phone
   default.
2. **Month view.** New grid layout with event chips and overflow; reuses
   all-day packing.
3. **View switcher** and remembering the last view.
4. **Orphaned notes list.** Notes in the sheet whose event is not found.
5. **Desktop keychain storage.**
6. **Localisation** of month and weekday names and UI strings.
7. **Account time zone** instead of the device's.
8. **Opening an existing sheet with the Drive picker.**
9. **Google OAuth verification and store releases.**

---

## 6. Risks

| Risk | Likelihood | Mitigation |
|---|---|---|
| Workspace administrator blocks the app | Medium | Test the work account in Phase 4, before more is built on it; fall back to personal-only use |
| Week view performance on Wasm | Medium | Phase 3 tests with about 100 events on web; draw the grid on a canvas and compose only visible events if needed |
| Narrow Calendar scopes do not cover a needed call | Low | Checked in Phase 5; fallback is `calendar.readonly` |
| Google Identity Services popup blocked or changed | Medium | All popups are gesture-triggered; the adapter is isolated in `webMain` |
| Play services authorization API differs from what is assumed | Medium | Read the current documentation at the start of Phase 11; the adapter is small and isolated |
| Hourly web reconnect is too disruptive | Medium | Accepted for v1; a token backend is the documented escape hatch |
| Keychain or `ASWebAuthenticationSession` interop from Kotlin/Native is awkward | Low | Fall back to implementing the adapter in Swift and passing it into the shared module |
| A dependency lags a Kotlin or Compose release | Low | Versions are pinned in the catalog and updated by Dependabot with CI |

---

## 7. Open Questions

Deferred by the project owner on 2026-12-29. It does not block Phases 0 to 9.

| # | Question | Needed by |
|---|---|---|
| Q1 | Where will the web app be hosted, and under which origin? | Phase 10, task 8; local development on `http://localhost:8080` works without it |

Answered on 2026-12-29 and recorded in the decision log of `architecture.md`:

| # | Question | Answer |
|---|---|---|
| Q2 | Which open-source licence? | MIT (D15) |
| Q3 | App icon | Added on 2026-12-30: a desk calendar with three sticky notes (`docs/icon/icon.svg`), generated for every platform by `scripts/generate-icons.py` |
| Q4 | Should declined events be hidden rather than struck through? | Hidden (D13) |
| Q5 | Is an unencrypted refresh token in the desktop user profile acceptable for v1? | Yes (D14) |
| Q6 | iOS on a physical device, or simulator only? | Simulator only for now (D16) |
