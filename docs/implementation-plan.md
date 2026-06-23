# CalenCue Implementation Plan

This document describes how CalenCue v1 would be implemented, based on
[`architecture.md`](./architecture.md) and [`components.md`](./components.md).

## Current State

The repository is currently a **fresh Compose Multiplatform template** (KMP
wizard output). There is no CalenCue-specific code yet.

- Four platform shells exist: `androidApp`, `desktopApp`, `iosApp`, `webApp`,
  plus a `:shared` module with `commonMain` and per-target source sets
  (android / ios / jvm / js / wasmJs).
- Only boilerplate code is present: `App.kt` (the "Click me!" greeting),
  `Greeting`, `GreetingUtil`, and `Platform` expect/actual declarations.
- The library stack present today: Compose Multiplatform 1.12, Material 3,
  lifecycle-viewmodel.
- **Missing everything the docs call for:** Ktor, kotlinx.serialization,
  kotlinx-datetime, Multiplatform Settings, Koin.

This is effectively a greenfield build against a clear specification.

---

## Phase 0 — Foundations (dependencies + module layout)

1. **Add libraries** to `gradle/libs.versions.toml`:
   - Ktor client: `ktor-client-core` + per-platform engines (OkHttp for
     Android, Darwin for iOS, Java/CIO for desktop, Js for web/wasm).
   - `ktor-client-content-negotiation` + `kotlinx-serialization-json`.
   - `kotlinx-datetime`.
   - `multiplatform-settings` (+ coroutines/flow extension).
   - Koin (`koin-core`, `koin-compose`).
   - Wire each engine into the correct source set in `shared/build.gradle.kts`.

2. **Package structure** inside `commonMain`:
   - `auth/` — auth abstraction and token storage.
   - `google/` — Calendar, Drive, Sheets REST clients + DTOs.
   - `domain/` — pure Kotlin models.
   - `notes/` — notes storage + versioning engine.
   - `sync/` — online refresh coordinator.
   - `ui/` — screens, custom calendar component, view models.
   - `di/` — Koin modules.
   - `settings/` — preferences.

3. Remove the template `Greeting` / `GreetingUtil` and repurpose `App.kt` as the
   real navigation host.

---

## Phase 1 — Domain Model (commonMain, pure Kotlin, fully testable)

The architecture hinges on **stable occurrence identity**, so this comes first.

- `CalendarRef`, `CalendarGroup` (My / Other).
- `EventOccurrence` with identity =
  `(calendarId, eventId, recurringEventId?, originalStartTime)` — explicitly
  **not** title or display time, per architecture.md §"Calendar Data
  Architecture".
- `Note` (id, occurrence identity fields, text, noteVersion, timestamps,
  deletedAt) and `NoteFile` / `FileMetadata` (fileVersion, schemaVersion,
  calendarId, calendarName, year, timestamps).
- `MergedOccurrence` = `EventOccurrence` + optional `Note` — the unified model
  the UI consumes.
- Unit tests for occurrence-identity matching and calendar-ID → filename
  sanitization.

---

## Phase 2 — Auth Abstraction (the only large platform-specific surface)

- `commonMain`: `AuthProvider` interface — `suspend fun currentAccessToken():
  String?`, sign-in/out, and an account-state `Flow`. A `TokenStore` interface
  for persistence.
- `expect`/`actual` per platform:
  - **Android**: AppAuth / Custom Tabs + EncryptedSharedPreferences.
  - **iOS**: `ASWebAuthenticationSession` + Keychain.
  - **Desktop**: loopback `localhost` redirect + system browser + Multiplatform
    Settings.
  - **Web/Wasm**: Google Identity Services + browser `localStorage`.
- Public-client OAuth, **no client secret**, PKCE. Minimal scopes:
  `calendar.readonly`, `calendar.calendarlist.readonly`, `drive.file`,
  `spreadsheets`.
- **Build a token stub first** (manually-pasted token) so the data layers can be
  developed and tested before the full per-platform OAuth UX is wired.

---

## Phase 3 — Google REST Clients (commonMain, Ktor)

One shared HTTP layer with auth-token injection + retry.

- **Calendar**: `calendarList.list` → group into My / Other (by `accessRole` /
  `primary`); `events.list` with
  `singleEvents=true&orderBy=startTime&timeMin/timeMax` to obtain expanded
  occurrences.
- **Drive**: find/create the visible `calencue` folder; find/create the
  per-`<calendarId>-<year>` spreadsheet; track file IDs + versions.
- **Sheets**: read `metadata` + `notes` sheets; append/update rows; create a
  spreadsheet lazily on first note.
- DTOs via kotlinx.serialization. Each client tested against recorded JSON
  fixtures.

---

## Phase 4 — Notes Storage + Versioning Engine

- `NotesRepository` mapping Sheets rows ↔ `Note`, reading/writing `metadata`.
- **Optimistic concurrency** exactly per the docs: file-version + note-version
  checks. Implement the three save paths:
  - **New note** — check file version; insert or reread-and-recheck for
    duplicates.
  - **Update** — three cases: neither changed → write; file-only changed →
    reread + reconfirm note version → write; both changed → surface conflict.
  - **Soft-delete** via `deletedAt`, following the same version rules.
- This is the trickiest correctness area: heavy unit tests on the
  version-decision logic with a mocked Sheets client.

---

## Phase 5 — Sync / Refresh Coordinator

- `RefreshCoordinator` orchestrates loading on: app-open, calendar-selection
  change, date-range change, foreground return, and a periodic timer.
- Connectivity gate → "online-required" state when offline; **no durable cache,
  no offline queue** (in-memory only while the app is open).
- Determines which `<calendarId>-<year>` files are needed for the visible range
  and loads them.

---

## Phase 6 — Calendar Component (custom Compose, the centerpiece)

This is the largest piece of original UI code and the riskiest, so it is its own
phase. The docs explicitly rule out third-party calendar widgets — they won't
match Google-Calendar behavior and many don't support Wasm. It can be developed
**early and in parallel** with the Google/data work, because it consumes a
prepared in-memory model and does not touch auth or the network.

### The three views are different layouts

- **Month** — a 7×N grid of day cells. Each cell shows a date number + up to *k*
  event chips, then a "+N more" overflow. No time axis.
- **Week** — the hard one: a fixed left **time gutter** (hour rows) and seven day
  columns, with events **absolutely positioned** by start time and height
  proportional to duration. Needs overlap handling (side-by-side lanes when
  events collide) and an all-day row pinned at the top.
- **Day** — the same time-grid machinery as week with a single column.

The real engineering is a shared **time-grid layout primitive** (gutter +
positioned event blocks + overlap resolution) that day and week both consume.

### What it needs underneath

- **Layout math, not just composables**: minute→pixel mapping and an
  overlap/lane-assignment algorithm (interval graph coloring) to place colliding
  events side by side. This is pure logic → unit-testable independent of Compose.
- **State fed, not fetched**: the component receives a prepared model
  (`List<MergedOccurrence>` + selected date range). Per components.md it must
  **not** call Google APIs itself; it emits events upward (occurrence tapped,
  date changed, view switched).
- **Interaction**: date navigation, today shortcut, tap-to-select-occurrence,
  note-availability indicator per block, per-calendar colors.
- **Responsiveness**: month is usable on a phone; week/day need horizontal scroll
  or column reduction on narrow screens; vertical scroll on the time axis
  (optionally snapping to working hours).
- **Performance**: lazy rendering of the time grid so 24h × 7 days × many events
  stays smooth on Wasm.

### Build sequence

1. Pure layout logic (minute mapping + overlap lanes) with unit tests — no UI.
2. Static month grid (no events) → add event chips + overflow.
3. Time-grid primitive → day view → generalize to week.
4. Wire navigation, today, view switcher, selection callbacks.
5. Colors, note indicators, all-day row, responsive tuning.

Develop against fake in-memory data so it does not wait on auth or the data
layer.

---

## Phase 7 — UI Shell (shared Compose, adaptive)

- Navigation: sign-in → calendar → event detail → note editor → conflict →
  settings (Compose Navigation).
- Hosts the calendar component from Phase 6.
- Calendar selector panel (My / Other, toggle visibility, persisted to
  settings).
- Note editor; **conflict screen** with three fields (Original / Server
  read-only, "Your version" editable).
- Responsive layout: phone = step-by-step navigation; tablet / desktop / web =
  side-by-side. View models (lifecycle-viewmodel) holding state from the
  coordinator.

---

## Phase 8 — Settings, DI, Platform Bootstrap

- Multiplatform Settings for selected view, selected date, selected calendar
  IDs, known `calencue` folder ID, and known spreadsheet IDs.
- Koin modules wiring all components; each platform shell provides its
  `AuthProvider` / `TokenStore` actual and bootstraps Koin.

---

## Phase 9 — Per-platform OAuth UX + Manual Verification

- Finish real sign-in on each target.
- Run on each platform and verify the full loop: read calendar → create note →
  multi-device conflict handling.

---

## Suggested First PR

Phases 0–1 plus an auth stub: dependencies wired, domain model +
identity/versioning logic with tests green on all targets. This de-risks the
hardest correctness concerns (occurrence identity, version checks) before any
Google API or platform OAuth work begins.

---

## Open Questions

- **Auth bootstrap for early development** — preferred approach to unblock the
  data layer before per-platform OAuth is ready:
  - Manual token stub (recommended): paste an OAuth token to develop/test the
    Calendar/Drive/Sheets clients first.
  - Real OAuth from the start: slower to a first working calendar read.
  - Desktop-first OAuth: implement only desktop loopback OAuth as the dev
    target, defer mobile/web.
