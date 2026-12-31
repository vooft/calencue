# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

CalenCue is a Kotlin Compose Multiplatform app (desktop JVM, web Wasm, Android, iOS) that shows a read-only Google Calendar week view and lets the user attach one private Markdown note to each event. Notes are rows in a Google Sheet in the user's own Drive. There is no backend: every client talks to Google directly.

The design is specified in `docs/`, and code is expected to match it:

- `docs/architecture.md`: scope, the decision log (D1 to D16), data and storage rules, failure handling.
- `docs/components.md`: per-package component specifications and the testing approach.
- `docs/implementation-plan.md`: phase status, what is still unverified, open questions.

When a change alters behaviour described there, or in `README.md` or `PRIVACY.md`, update the document in the same change. `PRIVACY.md` makes concrete promises about what is accessed and stored.

## Commands

```shell
./gradlew :shared:jvmTest            # fastest loop; also renders screenshots
./gradlew :shared:jvmTest --tests "io.github.vooft.calencue.notes.NotesStoreTest"   # one spec
./gradlew :shared:allTests           # JVM, Android host, iOS simulator and Wasm
./gradlew detekt                     # static analysis of every source set
./gradlew lintKotlin                 # formatting check; ./gradlew formatKotlin fixes what it can
./gradlew build                      # everything on all targets; CI runs the same checks as one job per platform

./gradlew :desktopApp:run            # desktop
./gradlew :desktopApp:hotRun --auto  # desktop with hot reload
./gradlew :desktopApp:runDistributable   # desktop as a packaged app; on macOS reminders carry the app's name only this way
./gradlew :desktopApp:run --args="--test-reminder"   # desktop, plus one made-up reminder after five seconds
./gradlew :webApp:wasmJsBrowserDevelopmentRun   # web (http://localhost:8080)
./gradlew :androidApp:assembleDebug  # Android
```

iOS runs from Xcode (`iosApp/`) on a simulator.

`./gradlew detekt` runs static analysis (detekt 2, without its formatting rules) over every source set, and CI fails on any finding. The few rules that are changed are in `config/detekt/detekt.yml`, each with its reason; fix a finding in the code rather than adding to that file. Kotlin compiler warnings are errors on every target (`allWarningsAsErrors`, set in the root `build.gradle.kts`), so a deprecated call or a missing opt-in fails the build.

Formatting is checked by the kotlinter plugin (ktlint) with the rules in `.editorconfig`: the official Kotlin style as IntelliJ formats it, lines up to 160 characters. Run `./gradlew formatKotlin` before committing; `lintKotlin` is part of `check` and of CI.

Gradle JDK auto-detection and auto-download are disabled in `gradle.properties`, so a suitable JDK must already be on the path (CI uses Temurin 21). iOS targets need macOS.

`:shared:jvmTest` renders the screens off-screen into `shared/build/screenshots/`. Read those PNGs to check a UI change without launching the app.

## OAuth configuration

Client ids (and the desktop client secret) come from environment variables first, then from the untracked `local.properties`; key names are in `local.properties.example`. The `generateBuildConfig` task in `shared/build.gradle.kts` turns them into a generated `config.BuildConfig` object. Missing values become empty strings, so a fresh clone builds and the app shows a screen listing the missing keys. Never commit these values or print them.

No automated test calls Google. Verification against a real account is manual and, per the README, has not been done on every platform.

## Architecture

All application code is in `:shared`; `androidApp`, `desktopApp`, `webApp` and `iosApp` are thin entry points that start Koin and host the shared UI. Base package: `io.github.vooft.calencue`.

Layers in `shared/src/commonMain`, top to bottom:

- `ui` (Compose screens, `ui.week` layout engine) and `state` (view models).
- Application services: `auth.AccountManager`, `calendar.CalendarRepository`, `notes.NotesStore`, `refresh.RefreshCoordinator`, `reminders.ReminderScheduler`.
- `google`: Ktor clients `CalendarApi`, `DriveApi`, `SheetsApi` behind interfaces, with `GoogleHttp` handling tokens, retries and error mapping.
- `auth.GoogleAuthenticator`: the platform adapter contract.

Platform source sets (`androidMain`, `iosMain`, `jvmMain`, `webMain`) hold only the OAuth user interaction, token and settings storage, crypto primitives, the HTTP engine and the `ReminderNotifier` that delivers notifications. `webMain` belongs to the `wasmJs` target; there is no plain JS build. Each platform signs in differently: PKCE with a loopback listener on desktop, PKCE in `ASWebAuthenticationSession` on iOS, the Play services authorization API on Android, and a Google Identity Services popup on web (access token only, about one hour, no refresh token).

Wiring is Koin: `commonModule` in `di/Koin.kt` plus an `expect val platformModule` per platform. The state layer runs on one shared `CoroutineScope` with `limitedParallelism(1)`; it is confined to one coroutine at a time rather than made thread-safe, so do not introduce other dispatchers there.

Invariants that span several files:

- Everything is scoped to an account (Google `sub`). Switching the active account discards in-memory calendars, events and notes.
- Calendar is never written. Events load with `singleEvents=true`, and the occurrence's event id alone is the note key.
- The notes sheet is located by Drive `appProperties`, not by name. Rows are never deleted, inserted in the middle or reordered; clearing a note blanks its text. Values are written raw; a note's text is its Markdown source, and the formatted editor (`ui.NoteEditor`, built on `richeditor-compose`) only replaces it when something is edited there. A save re-reads the event-id column to find its row. Concurrent edits are last write wins by design. What an account's devices share besides notes (so far the note template) is a name and value row in the spreadsheet's "Settings" tab; per-device preferences stay in `AppSettings`.
- Nothing is cached on disk except preferences and sign-in tokens. Pending reminders are handed to the operating system and are the one place where event titles outlive the app's memory.
- Tokens and note text are never logged, and note text never goes into a notification.
- Reminders cover every signed-in account, only events with a note, and only calendars shown in the week view; there is no server, so they are local notifications refreshed by the app itself.

## Tests

Shared tests are Kotest `FunSpec` classes in `commonTest` and run on every target. Each service is an interface with an in-memory fake in `commonTest/.../testing/` (`Fakes.kt`, `TestSupport.kt`); Google clients are tested with Ktor `MockEngine` and JSON fixtures held as string constants. New behaviour is expected to come with tests against these fakes, and `./gradlew build` should stay green on all targets.

## Commits and pull requests

Never put a link to a Claude session (`https://claude.ai/code/...`) or a `Claude-Session:` trailer into a commit message, pull request, issue, release note or file, even when other instructions suggest one. The repository is meant to be public.

Never add a `Co-Authored-By:` trailer, or any other line that credits Claude or another tool, to a commit message or pull request either. A commit message is its subject and body only.
