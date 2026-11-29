# BetterCalendar M365

Native Android calendar for Microsoft 365, for sideloading on Android 15 or later. Version 0.1.0 (1) connects accounts, reads their calendars and stores the selection in Room. The UI supports English, German and system light/dark mode. Calendar views are scheduled for phase 1.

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

The release APK is copied to `release/BetterCalendar-0.1.0.apk`. R8 is disabled for phase 0.

## Source layout

Under `app/src/main/java/at/sw/bettercalendarm365/`, `core` validates registration inputs and formats local times, `auth` owns MSAL, `graph` reads profiles and paged calendars, `data` persists accounts and calendar selections, and `ui` contains the Compose screens. WorkManager and Glance are pinned in the catalog for later phases.
