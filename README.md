# BetterCalendar M365

Native Android calendar for Microsoft 365, sideloaded on Android 15 or later. It is the phone companion of the Thunderbird add-on [M365 Calendar Multi](https://github.com/nector-sw/M365-Calendar-Multi) and follows its behavior: several accounts from different tenants, shared and person calendars, calendar columns, search, editing and RSVPs. No mail. English and German, light and dark mode, 24-hour times.

Current version: **0.6.1** (versionCode 8).

## Screen layout

- **Top bar:** ☰ opens the navigation drawer. The title shows the period and follows scrolling in the continuous month; tap it to jump to a date. The calendar icon goes to today, the magnifier opens search.
- **Calendar row (default layout):** **Kalender · N ▾** opens the calendar picker with search. **Ich + Team ▾** chooses the visible columns. **+ Spalte** creates a column.
- **Column dock (alternative layout):** Settings → *Spalten-Dock unten* moves the column switches into a floating dock next to **+**.
- **Drawer:** views (Agenda, Day, Week, Month), calendars per account (own, shared with me, people) with checkboxes, columns, People, Free/busy, Reminders, Accounts, Diagnostics, Settings, last sync time.
- Pull down to refresh. Long-press a day for *new event*, *new all-day event* and *open day*.

## Views

- **Month:** scrolls continuously across months by default (Settings can switch to paged months). Multi-day events are continuous bars, also across week rows. Chips show start time, an open response (?), declined/cancelled struck through, ↻ for series and a meeting marker. Tap an event to open it, tap a day or **+N** to open the day.
- **Week and Day:** hour grid with an all-day strip in which multi-day events are continuous bars. Overnight events shorter than 24 hours stay in the grid on both days (*bis 02:00* on the second). With two or more visible columns, Day shows the columns side by side and Week splits every day into one sub-column per column.
- **Agenda:** starts today and loads more as you scroll. A multi-day event is listed once, marked *läuft* / *bis …*.
- Calendars without their own color get distinct colors.

## Sync and offline

Selected calendars are cached in Room for twelve months on either side of today. Opening the app, pulling to refresh and the background job refresh the near range; the first sync and the daily run fetch the full window. Months further away are fetched when you scroll to them. A failed fetch shows *Zeitraum konnte nicht geladen werden* with retry.

Settings → *Synchronisation*: background interval (off, 15, 30 or 60 minutes), *Jetzt vollständig synchronisieren*, *Cache leeren* and cache statistics. A calendar that fails during full sync or clearing keeps its cached events.

## Search

Works offline across selected calendars from two characters on. Every word must occur in title, location, organizer, attendees or categories; the description switch adds the body. *Zeitraum erweitern* searches another year on both sides online.

## Editing and responses

Create with **+**, a long-press on a time slot or the day menu. Organizers can edit and delete; invitees answer with an optional comment. Series ask whether to change one occurrence or the whole series. Attendee suggestions come from your People and from attendees of cached events. The app asks before anything mails other people (Settings → *Vor dem Senden bestätigen*).

## People, columns and free/busy

Add a person under an account's calendars or with *Person hinzufügen* in the picker. Microsoft 365 permissions decide whether details or only free/busy are visible. Columns group calendars from any account. Free/busy compares your availability with chosen people and finds the next common slot.

## Reminders and widget

After sign-in, allow notifications. Calendars you own or can edit send reminders at each event's reminder time (exact alarms, rescheduled after boot). A notification opens the event, joins an online meeting or snoozes for five minutes. The agenda widget follows calendar selection.

## Register each account in Microsoft Entra

1. Under **App registrations**, create a public client registration in the account's tenant, or open the one used for the Thunderbird add-on.
2. Under **Authentication → Add a platform → Android**, enter package name `at.sw.bettercalendarm365` and signature hash `E8Fv+VHam4VWAaYUs91b8MxyQfM=`.
3. Under **API permissions → Microsoft Graph → Delegated**, add `User.Read`, `Calendars.ReadWrite`, `Calendars.ReadWrite.Shared` and `offline_access`. Grant admin consent if the tenant requires it. Without `Calendars.ReadWrite.Shared`, shared calendars are missing; Diagnostics then shows a hint.
4. In the app, **Accounts → Add account**: label, application (client) ID and tenant domain or ID, then **Sign in**. If Microsoft Authenticator is installed, MSAL signs in through it.

**Diagnostics** shows per account the tenant, user, token expiry, granted scopes, counts of own and shared calendars, failed calendar groups and the last error.

## Install

```sh
adb install -r release/BetterCalendar-<version>.apk
```

If adb reports `insufficient permissions` / `no permissions` although it worked before, a stale adb server is usually running without USB access: `adb kill-server`, then retry (re-plug the cable and allow USB debugging if asked).

## Build

Full JDK 21 or 25, Android SDK platform 37.0 and build-tools 37.0.0.

```sh
export JAVA_HOME=$HOME/.local/opt/jdk-21 ANDROID_HOME=$HOME/Android/Sdk GRADLE_USER_HOME=$PWD/.gradle-home
./gradlew testDebugUnitTest verifyRoborazziDebug assembleRelease   # -> release/BetterCalendar-<version>.apk
```

`./gradlew recordRoborazziDebug` updates screenshot baselines in `app/src/test/screenshots/`; review the PNGs before keeping them. Debug and release are signed with the key from `~/.config/bettercalendarm365/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`; override with `-PbettercalendarKeystoreProperties=…`). Tests run without it. R8 is disabled.

## License

MPL-2.0, see [LICENSE](LICENSE). Calendar logic is ported from the MPL-2.0 add-on.
