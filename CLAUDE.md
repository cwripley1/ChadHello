# ChadHello

Kotlin and Jetpack Compose Android app. The app ID is `io.github.cwripley1.chadhello`, the code package is `com.example.myapplication`, and the UI starts in `app/src/main/java/com/example/myapplication/MainActivity.kt`.

## Cloud sessions

In a cloud session (Linux, no Android SDK, no access to the phone), skip the build, install and launch steps in this file. Instead:

- Make the change on the session's own branch and add or update unit tests where they help. Never push to `main`.
- Push the branch so Chad can open a pull request. `.github/workflows/check.yml` then tests and builds it; if it fails, fix the branch.
- Leave merging to Chad, because a merge publishes to the phone. Say in the pull request that the app was not opened on a device, and point out anything that could crash at launch.

The sections below are for sessions on Chad's Windows PC.

## After each change

Build, install and launch the app on Chad's Pixel 7, which is paired over wireless debugging. Run from the project root in PowerShell:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat installDebug
if ($LASTEXITCODE -eq 0) {
    & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell am start -n io.github.cwripley1.chadhello.debug/com.example.myapplication.MainActivity
}
```

- `adb` is in `%LOCALAPPDATA%\Android\Sdk\platform-tools`.
- If the install finds no device, check `adb devices`; the phone should be listed as `device`.
- If the phone is locked, the app launches behind the lock screen.
- Debug builds are a separate app, "ChadHello Dev" (`io.github.cwripley1.chadhello.debug`), so they sit beside the released "ChadHello".

## Nearest home

`NearestHomeScreen.kt` shows two address sources side by side: the City of Phoenix parcel map (single-family lots, free, no key) and Android's Geocoder. `AddressLookup.kt` holds the lookups and `Homes.kt` the parsing and distance math.

- `AddressLookupTest` (on-phone) calls the live services with an arbitrary point. Never put Chad's real location or home search data in this public repo.

## Releases

Every push to `main`, except one that only changes Markdown files, runs `.github/workflows/release.yml`: unit tests, a signed release build, then a GitHub Release with the APK. The phone gets it through Obtainium. The version code is the workflow run number.

- Push to `main` only when Chad asks, because it ships to the phone.
- Before every push, check the release build on the phone: run `.\gradlew.bat installStaging`, launch `io.github.cwripley1.chadhello.staging/com.example.myapplication.MainActivity`, confirm `adb shell pidof io.github.cwripley1.chadhello.staging` prints a process ID, then uninstall it. Compiling is not enough: 1.0.3 built fine but crashed at launch because of code shrinking.
- Signing uses the repository secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`; the key alias is `chadhello`. Never commit the key.
- Don't change the signing key or `applicationId`: either one breaks updates to the installed app. Don't rename the workflow file, since that restarts run numbers and Android rejects lower version codes.
