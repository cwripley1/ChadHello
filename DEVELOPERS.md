# Developer guide

ChadHello is an Android app that helps with three things: finding nearby homes and their schools, naming plants from photos, and seeing bank accounts in one place. A small server lets bank keys move off the phone. The app uses it for signing in, and for banks that someone signed in chooses to move there.

| Folder | What's in it | Read more |
|---|---|---|
| `app/` | The Android app, in Kotlin and Jetpack Compose | [App](app/README.md) |
| `server/` | The sign-in, Plaid and Botany server, in TypeScript on Cloudflare Workers | [Server](server/README.md) |
| `server/migrations/` | The server's database tables | [Database](server/migrations/README.md) |
| `tools/` | Python scripts that build the app's school data | [School data](tools/README.md) |
| `.github/workflows/` | Tests, app releases and server deployment | [Shipping](#shipping) |

The phone talks straight to map and address services, and to Plaid for anyone whose banks are still on the phone. Pl@ntNet and Claude go through the server. Users bring their own keys for those three, and the server takes up to 5 accounts.

## Run the app

These commands are for Windows PowerShell, from the project root. You need Android Studio, and an Android phone connected with wireless debugging or USB. Turn either one on in the phone's Developer options.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat testDebugUnitTest
.\gradlew.bat installDebug
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell am start -n io.github.cwripley1.chadhello.debug/io.github.cwripley1.chadhello.MainActivity
```

`adb` is in the `platform-tools` folder shown above. If no phone is found, run `adb devices`; yours should be listed as `device`. If the phone is locked, the app opens behind the lock screen.

There are three builds, and they can sit side by side on one phone:

| Build | App ID | Use |
|---|---|---|
| Release | `io.github.cwripley1.chadhello` | What people install |
| Debug, "ChadHello Dev" | the same, ending in `.debug` | Everyday work |
| Staging | the same, ending in `.staging` | Checking the release build before it ships |

### Phone test builds

To test a pull request on your phone without a PC, add the `needs-phone-test` label to it. `phone-test.yml` then builds ChadHello Dev from the pull request, posts it as a test prerelease tagged `pr-<number>`, and comments an install link on the pull request. Open the link in your phone's browser and install it (allow your browser to install unknown apps the first time). Each new push rebuilds it, and the test release is deleted when the pull request closes. Test releases never count as the latest release, so the updater and the share link ignore them.

The builds are signed with your own debug key from the `DEBUG_KEYSTORE_BASE64` repository secret, so Google sign-in works and they install over debug builds from your PC. To set it, on your PC run this, then paste the result as that secret in the repository's Settings > Secrets and variables > Actions:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$env:USERPROFILE\.android\debug.keystore")) | Set-Clipboard
```

Without the secret, the build still posts, but Google sign-in won't work in it, and Android makes you uninstall ChadHello Dev before installing it.

### Without a phone

Create a virtual phone in Android Studio's Device Manager, then start it in the background with its name. `emulator.exe -list-avds` lists the names.

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd <name> -no-window -no-audio -read-only -no-snapshot-save -port 5580
```

- It's ready when `adb -s emulator-5580 shell getprop sys.boot_completed` prints 1. Stop it with `adb -s emulator-5580 emu kill`.
- Set a fake location with `adb -s emulator-5580 emu geo fix -112.03 33.31` (longitude first). Send it again after tapping the button in the app, which waits for a fresh location.
- Real GPS can only be tested on a phone.

## Run the server

See [Server](server/README.md).

## Shipping

Pull requests are tested by `check.yml`, and by `server.yml` if they change the server. Pull requests labeled `needs-phone-test` also get a [phone test build](#phone-test-builds). Merging to `main` ships:

| What changed | What happens |
|---|---|
| The app, or anything else not listed below | `release.yml` publishes a new version, and installed apps offer the update |
| `server/` | `server.yml` updates the database, then puts the server online |
| Only Markdown files outside `server/` | Nothing |

If the app needs a server change, merge the server change first.

### Check the release build first

Before an app change ships, open the staging build on a phone or the emulator. Compiling isn't enough: version 1.0.3 built fine but crashed at launch because of code shrinking, which is now off.

1. Run `.\gradlew.bat installStaging`.
2. Launch `io.github.cwripley1.chadhello.staging/io.github.cwripley1.chadhello.MainActivity`.
3. Check that `adb shell pidof io.github.cwripley1.chadhello.staging` prints a number.
4. Uninstall it.

### What must stay the same

Installed apps can only update, and keep working, if these never change:

- **The signing key and the app ID.** Android treats an app with a different one as a different app. The key's alias is `chadhello`, and GitHub signs with the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` secrets.
- **The name `release.yml`.** The version code is the workflow's run number. Renaming the file restarts it at 1, and Android rejects lower numbers.
- **The file name `ChadHello.apk` and tags like `v1.0.31`** (`v1.0.<version code>`). The download link, the app's share link and the updater all look for them.
- **The launcher entry's name, `com.example.myapplication.MainActivity`.** It's kept as an alias in the manifest after the code moved, because home-screen icons point to it.
