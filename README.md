# PhotosBackup for Android

Back up your photos and videos to Google Photos from Android. This is a native
Kotlin and Jetpack Compose rewrite of the iOS app (`g8row/PhotosBackup`). It talks to
Google Photos through the same private mobile API as the official app, so it needs no
API key and no Google Cloud project.

> **Status: early.** The app builds and passes 38 JVM unit tests, including a full
> upload run against a local fake of Google's endpoints. It has **not** yet been run on
> a device or emulator or against a real Google account. See [Known gaps](#known-gaps).

## Features

- Sign in with your Google account inside the app (no Google Cloud setup).
- Uploads original-quality photos and videos, with GPS metadata kept.
- Skips anything Google already has (SHA-1 duplicate check), so re-runs are cheap.
- Automatic backup about every 30 minutes, or "Back up now" on demand.
- Wi-Fi only, only while charging, and a minimum battery level.
- Filters: photos only, videos only, chosen folders, and a "from this date" cutoff.
- Daily upload limit (500 MB to 10 GB) that resumes the next day.
- Storage saver and "count against storage quota" options, as on iOS.
- Optional Google Photos albums named after your device folders.
- 1 to 4 simultaneous uploads, with automatic retry of temporary failures.
- Activity tab with failures, recent events and a shareable diagnostic report that
  contains no tokens and no account email.

## Install

Build the APK (below), copy `app/build/outputs/apk/debug/app-debug.apk` to your phone
or run `adb install app-debug.apk`, and allow installs from unknown sources. Requires
Android 8.0 (API 26) or newer.

The debug APK is signed with the auto-generated debug key. It is fine for your own
device, but a release build for others needs your own signing keystore.

## Build

Requirements: JDK 17 and an Android SDK with platform 35. Put the SDK path in
`local.properties` (Android Studio does this for you):

```
sdk.dir=C\:\\Users\\you\\AppData\\Local\\Android\\Sdk
```

Then either open this folder in Android Studio (Koala or newer), or from a terminal:

```
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # JVM tests, no device needed
```

If Gradle fails to download its own distribution with a connection timeout, prefer
IPv4: `JAVA_TOOL_OPTIONS=-Djava.net.preferIPv4Stack=true`.

## How it works

1. **Sign-in.** The app opens Google's `EmbeddedSetup` page in a WebView, waits for the
   HttpOnly `oauth_token` cookie, and exchanges it for an Android master token and then
   a Google Photos credential. The credential is stored encrypted with an AES-GCM key
   held in the Android Keystore. The WebView session is cleared afterwards.
2. **Scan.** MediaStore is read for images and videos, filtered by your settings, and
   compared with a local SQLite record of what is already backed up.
3. **Upload.** For each new or changed item: hash it (SHA-1), ask Google whether it
   already has those bytes, otherwise start a resumable upload session, PUT the file,
   and commit it. Temporary failures retry with a growing pause; a rejected credential
   or a full account stops the run with a clear message.
4. **Schedule.** WorkManager runs the pass as a data-sync foreground service. Wi-Fi only
   maps to the unmetered-network constraint and "only while charging" to the charging
   constraint.

## Project layout

```
app/src/main/java/com/g8row/photosbackup/
  gpmc/     protocol: protobuf codec, API client, token exchange, daily budget
  data/     settings, encrypted account store, SQLite backup record, event log
  media/    MediaStore scanner and original-bytes source
  backup/   backup runner, WorkManager worker and scheduler, notifications
  ui/       Compose screens: connect, backup, settings, activity
app/src/test/                     JVM tests, including a fake Google server
```

### Relationship to the iOS app

| iOS | Android |
| --- | --- |
| `GPMC/Core/Protobuf.swift` | `gpmc/Protobuf.kt` |
| `GPMC/Core/GPMCClient.swift` | `gpmc/GPMCClient.kt` (OkHttp instead of URLSession) |
| `TokenExchange.swift` | `gpmc/TokenExchange.kt` |
| `DailyUploadBudget.swift` | `gpmc/DailyUploadBudget.kt`, `data/DailyUploadTracker.kt` |
| `AccountConnectWebView.swift` | `ui/ConnectScreen.kt` |
| `CredentialStore.swift` (Keychain) | `data/AccountStore.kt` (Keystore) |
| `PHAsset` and change tracking | `media/MediaScanner.kt` (MediaStore) |
| `UploadQueue`, `AutomaticBackupCoordinator`, keep-alive | `backup/BackupRunner.kt`, `BackupWorker.kt` |
| `BackupPreferences` | `data/Settings.kt` |
| `GoogleAlbums` | `data/AlbumRegistry.kt` |

The wire format (method ids, headers, field numbers, commit profile) is copied
unchanged, so uploads look the same to Google as the iOS build's.

## Known gaps

Not yet verified (no device or real account so far):

- The sign-in WebView, including whether Google accepts its Chrome Mobile user agent.
- MediaStore scanning, the permission prompts, and WorkManager scheduling.
- Real uploads. The tests prove the requests are well formed, not that Google accepts them.

Not ported from iOS:

- Live Photo motion (Android motion photos are a single file).
- Backing up the original of an edited photo.
- Backup history export and import.
- Shortcuts and App Intents.
- Resuming a half-sent file after the process dies. An interrupted upload restarts from
  the hash step; items already committed are never re-sent.

## Notes and caveats

- This uses a private, undocumented Google API. It can change or stop working without
  notice, and using it may not be permitted by Google's terms. Use it on your own
  account and at your own risk.
- The Photos API protocol details come from the upstream `gotohp` project, as in the iOS app.
- Android's minimum interval for periodic work is 15 minutes; this app uses 30.
- `ACCESS_MEDIA_LOCATION` is requested so photo EXIF GPS is not redacted and the
  uploaded bytes match the original.

## License

Same as the iOS project. See the `LICENSE` file in the parent repository.
