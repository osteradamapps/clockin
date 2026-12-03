# שעות · clockin

A small Android app for tracking working hours in a **Google Sheet you own**.

- **Clock tab.** Shows large *Time in* and *Time out* clocks. Each one shows the current time and can be tapped to change it, and each has its own button. There's also an **Office / Away** toggle and an optional note. Every session becomes one row in the sheet.
- **Schedule tab.** Holds a regular weekly schedule, for example *Sun 08:30–18:00 Office, Tue 08:30–17:30 Away*. On a scheduled day where you didn't clock both in and out, a notification at the end of the day (21:00 by default) offers to log the scheduled hours. If you clocked in but never clocked out, your clock-in time is used instead of the scheduled start.
- **Settings tab.** Lets you open the sheet to edit it by hand, share view-only access, set the reminder time, choose work Wi-Fi and location for arrival detection, and sign out.
- **Actionable notifications.** *Log hours* and *Clock in* run straight from the notification without opening the app.
- **Offline-first.** Every change is saved on the phone first and written to the sheet as soon as there's a connection.

## The sheet

On first sign-in the app creates **“שעות – Work hours”** in your Drive. If it already made one for this account, it finds that one instead.

| A Date | B Time in | C Time out | D Hours | E Location | F Note | G Source |
|---|---|---|---|---|---|---|
| Thu 2026-12-03 | 08:30 | 18:00 | 9.50 | Office | standup | App |

- **Hours** is one `ARRAYFORMULA` in `D1`, so rows you type in by hand are totalled too.
- **Source** is `App`, `Schedule`, or `App + Schedule`.
- Location has an Office/Away dropdown for manual edits.
- You can rename the tab, sort the rows, or edit cells. The app matches rows by *date + time in*, not by row number.
- Sharing from the app gives **view-only** access through Drive permissions. You remain the owner and can edit as usual.

## Google Cloud setup (one time)

1. Create a project at <https://console.cloud.google.com>.
2. Enable the **Google Sheets API** and the **Google Drive API**.
3. Open **Google Auth Platform**, click **Get started**, and choose External as the user type.
4. Under **Data Access**, add only `https://www.googleapis.com/auth/drive.file`. This scope is non-sensitive and covers only files this app created.
5. Under **Clients**, choose **Create client → Android** with package `com.osteradamapps.clockin` and the SHA-1 of the key that signs your APK.
   - To get the SHA-1, run `./gradlew signingReport`. You can register several clients, for example one for your debug key and one for the release key.
6. Under **Audience**, either:
   - **Testing.** Add every account that will *sign in to the app* as a test user. People you only share the sheet with don't need to be listed. Google expires Testing-mode grants after 7 days. When that happens the app keeps entries on the phone and shows a **Reconnect** notification and banner; one tap re-authorizes and syncs.
   - **In production.** This needs a home page and privacy-policy URL. With only `drive.file`, no Google verification is required.

The app has no client ID or secret to configure. Android OAuth clients are matched by package name and signing certificate.

## Building

Requirements: JDK 17 or newer, and Android SDK 36.

```bash
./gradlew assembleDebug          # debug APK (includes "demo mode": no Google account needed)
./gradlew assembleRelease        # minified release APK
./gradlew testDebugUnitTest      # unit + Robolectric UI tests
./gradlew recordRoborazziDebug   # same, and writes screenshots to app/build/outputs/roborazzi/
```

### Signing

Signing material is **never committed** (see `.gitignore`). To sign with your own key, create `keystore.properties` in the repo root:

```properties
storeFile=/absolute/path/to/clockin.jks
storePassword=…
keyAlias=clockin
keyPassword=…
```

Without that file, debug builds use the standard Android debug keystore. Register that key's SHA-1 in Cloud Console if you want to sign in from a debug build.

## Architecture

```
ui/            Jetpack Compose (Material 3): onboarding, Clock, Schedule, Settings
domain/        TimeLogRepository (single entry point), OpApplier (idempotent sheet writes),
               EndOfDayPlanner (what the reminder offers), AccountSetup (find/create sheet)
data/          AppStore — one Preferences DataStore; session + pending write change atomically
sheets/        Sheets v4 / Drive v3 over OkHttp (GoogleApi), GoogleSheetBackend,
               SheetProvisioner, DemoSheetBackend (debug only)
auth/          Play services AuthorizationClient — drive.file scope, tokens never persisted
sync/          SyncWorker (WorkManager, network-constrained, expedited)
notify/        Notifications + NotificationActionReceiver (actions run in the background),
               inexact daily alarm → EndOfDayWorker, reboot/time-change re-arming
detect/        Work arrival: Wi-Fi (ConnectivityManager PendingIntent callback) and
               geofence (Play services); at most one "Clock in?" prompt per day
```

### Security and privacy notes

- **Least privilege.** The only OAuth scope is `drive.file`, so the app can't read any other Drive files.
- **No secrets in the app or repo.** Access tokens come from Play services on demand and are never stored. Signing keys are git-ignored.
- **Internal components aren't exported.** Notification-action, alarm, geofence and Wi-Fi receivers are not exported and only receive the app's own explicit PendingIntents (CWE-926). The PendingIntents are immutable, except the two that Play services and ConnectivityManager need to fill in, which are explicit.
- **Formula injection.** Notes beginning with `= + - @` are written as plain text (CWE-1236, OWASP “CSV/Formula Injection”).
- **Backup off.** Local data includes your e-mail and work location, so backup and device transfer are disabled.
- **HTTPS only.** Cleartext traffic is disabled.

## Arrival detection: signals

These are implemented now:

- **Work Wi-Fi**: matched by SSID when the phone joins it.
- **Work location**: a geofence with a 100–1000 m radius.

Either signal fires one *“At work? Clock in”* notification per day, and only if you haven't logged anything that day. Both signals need location permission set to *Allow all the time*, because Android hides Wi-Fi names and geofence events from apps without it.

Candidates for later versions:

- **NFC tag** at your desk: a tap clocks you in. Very reliable and needs no location permission.
- **Bluetooth device**: an office dock, headset or car disconnecting.
- **Charging at your desk**: the charger plus the Wi-Fi together as a combined signal.
- **Combining signals**: requiring Wi-Fi AND location to cut false positives.
