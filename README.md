# BetterCalendar M365

Native Android calendar for Microsoft 365, for sideloading on Android 15 or later. Version 0.5.1 (6) supports offline viewing and online event editing in English and German, with system light and dark modes.

## Calendar views, sync and search

Choose Agenda, Day, Week or Month. Agenda starts today and loads more dates as you scroll. Tap an event for details or tap a month cell to open that day. Tap **Calendars ▾** below the view switcher to choose calendars across accounts. Tap **+ Column** to create a group.

Selected calendars are cached in Room for twelve months on either side of today. Opening the app, pulling to refresh and the connected 30-minute background job refresh the previous seven days through the next sixty days. The first sync and daily updates fetch the full window. Deselecting a calendar clears its cache.

Search works offline across selected calendars. Enter at least two characters. Each word must occur in the title, location, organizer, attendees or categories. The description switch includes body text and remembers your choice. Extend range searches another year on both sides online and keeps those results only for the current search.

## Editing

Use **+** to create an event, or hold an empty time slot or a day header to choose its start. Event details offer editing for organizers and response options for invitees. The app asks before sending invitations, updates, cancellations and responses. Change this under **Menu → Settings**.

## People, columns and free/busy

Add a person under an account’s calendars to see their schedule. Microsoft 365 permissions determine whether event details or only availability are visible. In Day, tap a column header to edit its calendars. In Agenda, Week and Month, tap a column to select it and tap it again to edit. Free/busy shows your availability alongside the people you choose.

## Reminders

Allow notifications after signing in. Selected calendars you own or can edit can send reminders at the time set on each event. Person calendars and free/busy blocks are excluded. Tap a notification to open the event, join an available meeting or snooze for five minutes while the event still has time remaining. Diagnostics includes reminder settings.

## Agenda widget

Add the BetterCalendar agenda from the Android widget picker. It starts today, follows calendar selection and excludes free/busy blocks. Tap an event to open its details. Back returns to the previous screen.

## Register each account in Microsoft Entra

1. Under **App registrations**, create a public client registration in the account’s tenant, or open the registration already used for the calendar app.
2. Under **Authentication → Add a platform → Android**, enter package name `at.sw.bettercalendarm365` and signature hash `E8Fv+VHam4VWAaYUs91b8MxyQfM=`. Save the generated redirect URI.
3. Under **API permissions → Microsoft Graph → Delegated permissions**, add `User.Read`, `Calendars.ReadWrite`, `Calendars.ReadWrite.Shared` and `offline_access`. Obtain admin consent if required by the tenant. MSAL requests `offline_access` automatically.
4. In **Accounts → Add account**, enter a label, the application (client) ID and the tenant’s domain or directory ID. Save, then choose **Sign in**. Each entry uses a private MSAL configuration and its own client instance.

On a device, sign into two different registrations, refresh both and change a calendar selection. Restart the app and check the selections, then sign out of one account and refresh the other. **Diagnostics** shows the tenant, UPN, expiry in local time and the last error code.

## Build

Use a full JDK 21 or 25 (including `javac` and `jlink`), Android SDK platform 37.0 and build-tools 37.0.0. Gradle uses the SDK in `ANDROID_HOME` or `local.properties`.

```sh
export ANDROID_HOME=$HOME/Android/Sdk GRADLE_USER_HOME=$PWD/.gradle-home
./gradlew testDebugUnitTest verifyRoborazziDebug assembleRelease
```

The first build downloads Gradle, Maven dependencies and Robolectric’s Android runtime. Run `./gradlew recordRoborazziDebug` only for intentional screenshot baseline updates. Review the changed PNGs in `app/src/test/screenshots/` before keeping them.

Debug and release use `~/.config/bettercalendarm365/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). A relative `storeFile` resolves against that file’s directory. Override the path with `-PbettercalendarKeystoreProperties=/absolute/path/to/keystore.properties`. Both debug and release APK packaging require the shared key. Unit and screenshot tests can run without it.

The release APK is copied to `release/BetterCalendar-0.5.1.apk`. R8 is disabled.

## Source layout

Under `app/src/main/java/at/sw/bettercalendarm365/`, `core` validates registration inputs and formats local times, `auth` owns MSAL, `graph` reads profiles and paged calendars, `data` persists accounts and calendar selections, and `ui` contains the Compose screens. WorkManager schedules silent background sync.
