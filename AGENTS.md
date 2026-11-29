# AGENTS.md

Notes for coding agents working on **BetterCalendar M365**, a native Android calendar app for
Microsoft 365 (Microsoft Graph). No mail. Sideloaded APK, single user, private repository.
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
export ANDROID_HOME=$HOME/Android/Sdk GRADLE_USER_HOME=$PWD/.gradle-home
./gradlew testDebugUnitTest verifyRoborazziDebug  # JUnit + screenshot verification
./gradlew assembleRelease          # -> release/BetterCalendar-<versionName>.apk
```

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
