# CalenCue

Private notes for your Google Calendar events.

CalenCue shows your week the way Google Calendar does and lets you attach one
note to any event. Notes are visible only to you: they are stored in
a spreadsheet in your own Google Drive, not in the event, so other attendees
never see them. Events with a note carry a small note icon.

It runs on desktop (JVM), web (Wasm), Android and iOS from one Kotlin
Compose Multiplatform codebase.

| Desktop | Phone |
|---|---|
| ![Week view with the event panel](docs/images/desktop.png) | ![Week view on a narrow screen](docs/images/phone.png) |

The screenshots are rendered by the test suite from sample data.

## How It Works

- **Calendar: read-only.** The app reads your calendar list and events. It
  never creates, changes or deletes anything in Google Calendar.
- **Notes: one spreadsheet per Google account.** The first time you save a
  note, the app creates a Google Sheet called "CalenCue notes" in your Drive.
  Each note is one row keyed by the event id. For recurring events every
  occurrence has its own note.
- **No server.** The app talks to Google directly from your device. There is
  no CalenCue backend, account or analytics.
- **Several accounts.** You can sign in to more than one Google account and
  switch between them; each has its own calendars and its own notes sheet.
- **Online only.** Nothing is cached on disk except preferences and sign-in
  tokens.

See [PRIVACY.md](PRIVACY.md) for exactly what is accessed and stored, and
[docs/architecture.md](docs/architecture.md) for the design.

## Status

CalenCue is a personal project that has not been released. Everything is
covered by automated tests that run against in-memory stand-ins for Google's
services. Signing in to a real Google account needs the OAuth setup below.
The author has used the app with a real account on desktop and on the iOS
simulator; the web and Android sign-in have not been tried against Google
yet, so treat them as untested.

## Setup

Google sign-in needs OAuth clients from a Google Cloud project of your own.
None are included in this repository.

1. Create a Google Cloud project and enable the **Google Calendar API**,
   **Google Drive API** and **Google Sheets API**.
2. Configure the OAuth consent screen (user type External) with the scopes
   `openid`, `email`, `profile`, `calendar.calendarlist.readonly`,
   `calendar.events.readonly` and `drive.file`. Set the publishing status to
   "In production" so that refresh tokens do not expire after seven days.
3. Create an OAuth client for each platform you want to run:

   | Platform | Client type | Needs |
   |---|---|---|
   | Desktop | Desktop app | nothing else |
   | Web | Web application | authorised JavaScript origin `http://localhost:8080` for local runs |
   | Android | Android | package `io.github.vooft.calencue` and the SHA-1 from `./gradlew :androidApp:signingReport` |
   | iOS | iOS | the bundle id of the `iosApp` target |

4. Copy `local.properties.example` to `local.properties` and fill in the
   client ids (and the desktop client secret). The file is ignored by git.
   Each value can also be given as an environment variable; the names are in
   the example file. Android needs no value: Google recognises the app by its
   package name and signing certificate.

Without these values the app builds and starts, and shows a screen listing
the keys that are missing.

## Running

| Platform | Command |
|---|---|
| Desktop | `./gradlew :desktopApp:run` |
| Desktop, hot reload | `./gradlew :desktopApp:hotRun --auto` |
| Desktop, packaged app | `./gradlew :desktopApp:runDistributable` (on macOS, the only way to see reminders under the app's own name and icon) |
| Web | `./gradlew :webApp:wasmJsBrowserDevelopmentRun` |
| Android | `./gradlew :androidApp:assembleDebug`, or run from the IDE |
| iOS | open `iosApp` in Xcode and run on a simulator |

IntelliJ IDEA and Android Studio pick up ready-made run configurations from
the `.run` folder: Desktop, Desktop (packaged), Desktop (test reminder) and Web.

To run on a real iPhone, copy `iosApp/Configuration/Local.xcconfig.example` to
`Local.xcconfig` in the same folder and set `TEAM_ID` to your Apple team id.
The file is ignored by git. The team id is appended to the bundle id.

On the web, Google only hands the page an access token that lasts about an
hour; after that the app asks you to sign in again with one click.

## Reminders

Settings has a switch "Notify me before events that have a note" and a lead
time. A reminder shows the event's title and start time, never the note. There
is no server, so reminders are local notifications:

| Platform | Behaviour |
|---|---|
| Android | Delivered when the app is closed too; the app refreshes them in the background about every fifteen minutes |
| iOS | Delivered when the app is closed too; iOS decides how often the app may refresh them in the background, and does not do it at all after the app has been swiped away in the app switcher, until it is opened again |
| Desktop | Only while the app is running. The packaged macOS app and the Windows app show a menu-bar or notification-area icon and send reminders under the app's own name; started from Gradle on macOS, reminders appear under "Script Editor" |
| Web | Not available |

To check that your device shows reminders, without waiting for an event, press
"Send a test reminder" in the settings; a made-up reminder appears ten seconds
later. The desktop app can also be started with `--test-reminder`:

```shell
./gradlew :desktopApp:run --args="--test-reminder"
open desktopApp/build/compose/binaries/main/app/CalenCue.app --args --test-reminder   # packaged macOS app
```

A note written on one device reaches the reminders of another only when that
other device next looks: when its app is opened, every fifteen minutes while it
runs, or at a background refresh. An iPhone that stays locked may not look for
hours, so open the app there after writing notes elsewhere.

When a reminder does not arrive, the app's console output says why: lines
starting with `[calencue]` and containing `Reminders:` name every reminder that
was added, changed or removed, and the reason an event with a note got none.
Events appear there as a short tag and their times, never by title.

On iOS these lines go to the system log, so they can be read without starting
the app from Xcode. With the phone connected, the Console app on the Mac shows
them live. To fetch what was logged while the phone was away:

```shell
sudo log collect --device --last 2h --output calencue.logarchive
open calencue.logarchive   # then filter for "calencue"
```

iOS decides how long it keeps the lines, usually hours to a few days.

The reminder logic is covered by tests. The author has seen a reminder for a
real event arrive on iOS, and the test reminder on iOS and on macOS started
from Gradle. Not yet seen: a reminder for a real event on any other platform,
background refresh on iOS, anything on Android, Windows or Linux, and the
packaged macOS app's own name and icon.

## Releases

Publishing a GitHub release whose tag is a version of three numbers, such as
`v1.2.3` or `0.2.3`, starts
`.github/workflows/release.yaml`, which builds these files and attaches them to
the release:

| File | For |
|---|---|
| `CalenCue-1.2.3.dmg` | macOS on Apple silicon |
| `CalenCue-1.2.3.msi` | Windows |
| `calencue_1.2.3-1_amd64.deb` | Linux |
| `CalenCue-1.2.3.apk` | Android |
| `CalenCue-1.2.3-web.zip` | The web app, to be put on any static host |

It also publishes the web app to GitHub Pages, at
`https://<owner>.github.io/<repository>/`, by replacing the content of the
`gh-pages` branch with the new build; the branch holds the latest site only.
That needs two things set up once: Pages turned on with "Deploy from a branch"
and the `gh-pages` branch as its source (repository settings, Pages), and the
Pages address without the path, `https://<owner>.github.io`, listed as an
authorised JavaScript origin of the web OAuth client.

The workflow can also be started by hand for an existing release, which
replaces its files. It reads these repository secrets:

- `CALENCUE_GOOGLE_DESKTOP_CLIENT_ID`, `CALENCUE_GOOGLE_DESKTOP_CLIENT_SECRET`,
  `CALENCUE_GOOGLE_IOS_CLIENT_ID` and `CALENCUE_GOOGLE_WEB_CLIENT_ID`: the OAuth
  clients from [Setup](#setup). They are built into the released apps, so
  anyone who downloads a release can read them out of it.
- `CALENCUE_ANDROID_KEYSTORE_BASE64` (the keystore file, base64-encoded),
  `CALENCUE_ANDROID_KEYSTORE_PASSWORD`, `CALENCUE_ANDROID_KEY_ALIAS` and
  `CALENCUE_ANDROID_KEY_PASSWORD`: the key the Android app is signed with.
  Without them a debug build is attached instead, in which Google sign-in does
  not work.

macOS does not accept a version that starts with 0, so the macOS app of a
release 0.2.3 calls itself 1.2.3; the file is still named after the release.

Not covered: nothing is signed or notarised for macOS or Windows, so both
systems warn before opening the installer, and there is no iOS build, which
needs a paid Apple developer account.

## Tests

```shell
./gradlew build                      # everything, all targets
./gradlew :shared:jvmTest            # fastest loop
./gradlew :shared:allTests           # JVM, Android host, iOS simulator and Wasm
```

`:shared:jvmTest` also renders the screens off-screen to
`shared/build/screenshots/`.

Code quality is checked by the build as well:

```shell
./gradlew detekt         # static analysis; the changed rules are in config/detekt/detekt.yml
./gradlew lintKotlin     # formatting, by the rules in .editorconfig
./gradlew formatKotlin   # fixes the formatting where it can
```

Kotlin compiler warnings are errors on every target.

## Project Layout

| Path | Contents |
|---|---|
| `shared/` | All application code: domain, Google API clients, notes storage, state, UI |
| `androidApp/`, `desktopApp/`, `webApp/`, `iosApp/` | Thin entry points |
| `docs/` | Architecture, component specifications and the implementation plan |
| `scripts/generate-icons.py` | Regenerates the app icon for every platform from `docs/icon/icon.svg`; needs Chrome and ImageMagick |

## Limitations

- Week view only.
- Markdown notes, one per event, up to 50,000 characters, edited either
  formatted or as Markdown source. The spreadsheet holds the Markdown source,
  so a note written as plain text stays as it is.
- A note template per account (Settings, "Note template"): the text a new note
  starts with. It is kept in a "Settings" tab of the notes spreadsheet, so all
  devices signed in to the account use the same one.
- The app cannot see a notes spreadsheet it did not create itself, so the
  sheet must be the one the app made (it can be renamed or moved).
- Editing the same note on two devices at once: the last save wins.

## Licence

[MIT](LICENSE)
