# AGENTS.md

Notes for coding agents working on **BetterCalendar M365**, a native Android calendar app for
Microsoft 365 (Microsoft Graph). No mail. Sideloaded APK, single user.
Repository: https://github.com/nector-sw/better-cal-android (branch `main`).
License: MPL-2.0 (logic is ported from the MPL-2.0 Thunderbird add-on "M365 Calendar Multi").

## Fixed decisions

- Package / applicationId: `at.sw.bettercalendarm365` (never change: it is part of the
  Microsoft redirect URI and Android update identity).
- minSdk 35 (Android 15). Kotlin, Jetpack Compose, Material 3, dark mode, German + English,
  24-hour times, day/month order from the locale.
- Several accounts from different tenants, **each with its own client ID and tenant**, entered in
  the app at runtime (nothing tenant-specific in the repo). Sign-in with MSAL Android, one
  `MultipleAccountPublicClientApplication` per account configuration.
- Redirect URI: `msauth://at.sw.bettercalendarm365/<signature hash>`. The signature hash comes
  from the release key and lives in `gradle.properties` (`msalSignatureHash`). Debug and release
  builds are signed with the same release key so the hash is the same.
- Signing material lives outside the repo: `~/.config/bettercalendarm365/keystore.properties`
  (storeFile, storePassword, keyAlias, keyPassword) and `release.jks`. Never print or commit it.
- Room is the single source of truth for the UI (offline first). Background sync with
  WorkManager. Reminders with exact alarms, rescheduled after boot. Widget with Jetpack Glance.

## Reference implementation

`~/git/M365-Calendar-for-Thunderbird/source/STANDARD` (read-only for this project):
- `lib/views.js`: view ranges, calendar columns, agenda/sidebar starting today.
- `background.js`: Graph calls (calendarView paging, retries/throttling, PATCH only changed
  fields, series/occurrence handling, time zones, RSVP, Teams meetings, getSchedule).
- `tests/`: table-driven tests worth porting to JUnit.

## Build and test

```sh
export JAVA_HOME=$HOME/.local/opt/jdk-21 ANDROID_HOME=$HOME/Android/Sdk GRADLE_USER_HOME=$PWD/.gradle-home
./gradlew testDebugUnitTest verifyRoborazziDebug  # JUnit + Robolectric + screenshot verification
./gradlew assembleRelease          # -> release/BetterCalendar-<versionName>.apk
./gradlew recordRoborazziDebug     # only for intentional screenshot changes; look at the PNGs
```

There is no `testReleaseUnitTest` task. Install on the device with
`adb install -r release/BetterCalendar-<version>.apk`.

`GRADLE_USER_HOME` inside the repo (git-ignored) keeps the Gradle cache writable in sandboxes.
Without network, add `--offline`; new dependencies must then be fetched once with network.

## Rules

- **Version:** every APK handed to the user gets a new `versionName` (0.x.y) and a higher
  `versionCode`. Delete older APKs in `release/`.
- **No secrets or real identifiers:** no client IDs, tenant IDs, real names or real mail
  addresses in code, tests or docs. Test data uses `*.example` domains.
- **Privacy:** the app talks only to Microsoft identity and Microsoft Graph. No analytics, no
  crash reporting services. Tokens stay in MSAL's encrypted storage; app data is excluded from
  cloud backup.
- **Tests:** new behavior gets a test that fails without it. Prefer table-driven tests.
- UI strings in `values/` (English) and `values-de/` (German), always both.

## Status (2026-11-30)

Delivered: **0.6.1** (versionCode 8). Not yet verified on the device against real tenants:
shared-calendar discovery (0.5.1) and everything from 0.6.x. Room schema version 8
(`app/schemas/`, migrations 1→2→…→6 hand-written, 6→7 and 7→8 auto; `MigrationTest` checks the chain).

History: 0.2 read-only offline views · 0.3 editing/RSVP · 0.5.0 people, columns, free/busy,
reminders, widget · 0.5.1 calendar picker on the main screen, add-on-identical calendar discovery,
diagnostics · 0.6.0 drawer layout (two modes), continuous month, multi-day bars, week columns,
chip markers, distinct colors, agenda "läuft", detail metadata, sync settings, attendee
suggestions, launcher icon · 0.6.1 review fixes (actions after date jump, last column stays
visible, retry notice for failed range loads).

User decisions: default layout = compact calendar row under the title ("Astra A" mockup); the
floating column dock ("Opus B") is switchable in Settings; continuous month is the default;
feature parity with the add-on except reminders/widget/free-busy, where the app is ahead. The
add-on does not use Graph delta sync, so the app does not need it either.

Known, deliberately open: "Erneut versuchen" restarts other calendars still loading in the same
viewport; a failed Room write of a viewport fetch shows no notice. Ideas not built: Graph people /
directory search for attendees, room finder, attachments, drag/resize.

## Where things live

`app/src/main/java/at/sw/bettercalendarm365/`
- `auth/`: MSAL per account configuration (`MsalAccounts`), AADSTS error mapping.
- `graph/`: `GraphClient` (calendar discovery identical with the add-on: `/me/calendars`
  `$select=id,name,color,hexColor,canEdit,owner&$top=100`, `/me/calendar`, calendar groups each
  isolated; calendarView paging with `Prefer: outlook.timezone="UTC"` and text body; writes with
  Windows time-zone IDs; PATCH only changed fields), `GraphEvent`, `Schedule` (getSchedule).
- `data/`: Room (`CalendarDatabase`, `EventStore`, `CalendarColumns`, `People`), `CalendarRepository`
  (sync, writes, viewport fetches for months outside the cache window, full sync / clear cache),
  `MonthCoverage`, `CalendarWorker` (WorkManager), `EventDraft`.
- `ui/`: `MainActivity` (screens/navigation), `CalendarHome` (state, data window, wiring),
  `CalendarFrame` (top bar, pull-to-refresh, FAB, dock), `AppDrawer`, `CalendarPicker`,
  `ColumnDock`, `DayMenu`, `MonthGrid` (continuous/paged month), `MultiDayLayout` (`barRows`, port
  of the add-on's `multiDayWeeks`), `AllDayStrip`, `CalendarViews` (Agenda, TimeGrid, Chip),
  `ColumnDayGrid`, `WeekColumnGrid`, `EventChipStyle`, `CalendarColors`, `EventDetail`,
  `EventEditor`, `EventActions`, `CalendarSearch`, `SettingsScreen` + `UiSettings` (prefs
  `ui_settings`: layout mode, continuous month, hidden column ids), `SyncSettings`.
- `reminders/`: plan, exact-alarm scheduler (one next-deadline alarm), notifications.
- `widget/`: Glance agenda widget.

## Hard-won facts

- Shared calendars need the delegated scope `Calendars.ReadWrite.Shared`; Diagnostics shows the
  granted scopes and per-account calendar/group counts.
- `invalid_client` at first sign-in on the phone came from the Authenticator broker / redirect
  setup, not from the app; the Android platform entry with the signature hash is required.
- Columns: a calendar selected but in no column must stay visible (unfiled); the visible-column
  preference stores *hidden* ids so new columns are visible by default.
- Full sync / clear cache replace a calendar's rows only after its own fetch succeeded;
  reminders are reconciled against the final state (snoozes survive).
- Codex/agent sandboxes cannot open Gradle's lock socket: agents compile and run JUnit/Roborazzi
  directly with the cached jars; the real Gradle build must run outside the sandbox.
- Debug assets for `MigrationTest` come from `sourceSets.getByName("debug").assets.srcDir(file("schemas"))`;
  custom merge tasks broke it. Rebuild cleanly after changing a schema so AutoMigration does not
  read a stale JSON.
- `adb: insufficient permissions` after it worked before = a stale adb server without USB
  access (often one started from a sandbox): `adb kill-server` and retry.

## Working mode that worked

The user wants speed. Coding is done by Codex (`gpt-6.2-astra`, effort xhigh) via the Codex
companion, several tasks in parallel on git worktrees (`~/git/BetterCalendar-M365-wt/<name>`,
shared `GRADLE_USER_HOME` of the main checkout), each with a brief that names the files it owns.
Query Codex task status from the task's own working directory. The orchestrating session merges,
resolves conflicts (or lets Codex do it), bumps the version, runs the real Gradle build, looks at
the screenshots, and runs a Codex review plus an Opus review before handing over an APK. Confirm a
plan with the user before building new features; skip theoretical edge cases (private tool).
