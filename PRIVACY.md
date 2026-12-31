# Privacy

CalenCue has no server. The app runs on your device and talks only to Google,
using the permissions you grant when you sign in.

## What the App Can Access

| Permission (OAuth scope) | Used for |
|---|---|
| `openid`, `email`, `profile` | Showing which account is signed in |
| `calendar.calendarlist.readonly` | Reading the list of your calendars |
| `calendar.events.readonly` | Reading events of the calendars you choose to show |
| `drive.file` | Creating and editing the one notes spreadsheet the app itself created |

The app cannot change your calendar. With `drive.file` it cannot see any file
in your Drive other than the ones it created.

## Where Data Lives

| Data | Location |
|---|---|
| Notes | A Google Sheet named "CalenCue notes" in your own Google Drive, one per account |
| Calendar events | In memory only, while the app is open. If you turn on reminders, see below |
| Preferences (week start, time format, theme, reminder settings, shown calendars, signed-in accounts) | The platform's app preferences on your device |
| Sign-in tokens | Desktop: the Java user preferences of your OS account, not encrypted. iOS: the Keychain, on this device only, readable by the app also while the phone is locked so that reminders can be refreshed in the background. Android: held by Google Play services, not by the app. Web: the browser's local storage, valid for about an hour |

Alongside each note the spreadsheet row holds the event's start, title, id and
calendar id, so that the sheet is readable on its own. If you set a note template, its text is kept
in a second tab of the same spreadsheet, named "Settings".

## Reminders

Reminders are off unless you turn them on in the settings. They are local
notifications created on your device; no push service is involved.

- A reminder shows the event's title, its start time and the words "You have
  a note". The text of a note is never put into a notification.
- To show a reminder later, the app hands it to the operating system ahead of
  time. Android and iOS therefore hold the titles and times of your upcoming
  events that have a note, up to a week ahead, until each reminder has been
  shown or replaced. Turning reminders off or signing out removes them.
- While reminders are on, the Android and iOS apps also wake up in the
  background from time to time to read your calendars and the notes
  spreadsheet, for every account you are signed in to.

## What Is Sent Where

Requests go only to Google's sign-in, Calendar, Drive and Sheets endpoints.
There is no analytics, crash reporting or advertising. Tokens and note text
are never written to logs.

## Removing Everything

- Signing out in the app revokes the app's access where the platform allows
  it and deletes the tokens from the device.
- You can also remove CalenCue under "Third-party apps with account access"
  in your Google account.
- Notes stay in your Drive until you delete the "CalenCue notes" spreadsheet.
