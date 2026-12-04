# android-app-updater

In-app updater for personal Android apps. Checks a JSON manifest, downloads the APK,
verifies its SHA-256, package name and signing certificate, and starts the system installer. Also contains `release/release.js`,
which publishes a signed APK and its manifest to Supabase Storage.

## Modules

- `updater/`: Android library (`com.softepen.updater`). No Hilt, no BuildConfig dependency.
- `release/`: publish script. Run from the app's project root.

## Tests

Open the repository root as its own project (Android SDK 37 required; set `ANDROID_HOME` or `local.properties`):

```
.\gradlew :updater:testDebugUnitTest
```

The tests cover manifest parsing, hash and signer checks, and state rules. Download and install
behaviour depends on `DownloadManager` and the system installer, so verify it on a device.

## Manifest format

`latest.json` published next to the APK:

```json
{
  "appId": "com.example.app",
  "version": "v1.4.1",
  "versionCode": 8,
  "apkUrl": "https://.../MyApp-v1.4.1.apk",
  "sha256": "<lowercase hex>",
  "minSdk": 26
}
```

`sha256` is required. Without it the update is rejected. If `appId` is present it must match the installed app.

## Add to an app

1. Add as a submodule:
   ```
   git submodule add https://github.com/Niuren0/android-app-updater.git android-app-updater
   ```
2. `settings.gradle.kts`:
   ```kotlin
   include(":updater")
   project(":updater").projectDir = file("android-app-updater/updater")
   ```
3. `app/build.gradle.kts`:
   ```kotlin
   implementation(project(":updater"))
   ```
4. Create the manager in a ViewModel:
   ```kotlin
   val updater = UpdateManager(
       context = application,
       config = UpdateConfig(
           manifestUrl = "https://<host>/storage/v1/object/public/releases/<folder>/latest.json",
           currentVersionCode = BuildConfig.VERSION_CODE
       ),
       scope = viewModelScope
   )
   ```
   Call `updater.checkForUpdate()` on start, expose `updater.state`, call `updater.close()` in `onCleared()`.
5. Show `UpdateDialog(state, currentVersionCode, onStartDownload = updater::startDownload, onInstall = updater::install, onDismiss = updater::dismiss)`.

Strings can be overridden in the app with the same resource names (`updater_*`).

## Publish a release

From the app's project root, with `release.config.json` in place (see `release/release.config.example.json`):

```
$env:SUPABASE_SERVICE_ROLE_KEY = "..."
node android-app-updater\release\release.js <category>
```

The script checks the remote `versionCode`, the APK's internal version, and the signing certificate
fingerprint before uploading. The service role key is read from the environment or a git-ignored `.env`.
