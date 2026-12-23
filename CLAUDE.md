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

## Testing on the emulator

When the phone isn't reachable, use the emulator on this PC. Start it in the background, wait for `adb -s emulator-5580 shell getprop sys.boot_completed` to print 1, and stop it with `adb -s emulator-5580 emu kill`:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd Medium_Phone_API_37.0 -no-window -no-audio -read-only -no-snapshot-save -port 5580
```

- Set a fake location with `adb -s emulator-5580 emu geo fix <longitude> <latitude>`, and repeat it after tapping the button, because the app waits for a fresh fix. `-112.03 33.31` is the usual test point.
- Opening the staging build here also counts as the release check before a push. Real GPS still needs the phone.

## Sections

`AppScreen.kt` holds the bottom bar and a pager with three sections: Homes (`NearestHomeScreen.kt`), Botany (`BotanyScreen.kt`) and Finance (`FinanceScreen.kt`).

## Google sign-in

`GoogleSignIn.kt` signs in with Android's Credential Manager, and `AppStart.kt` opens the app on a sign-in screen until the user signs in or skips it. Homes then greets them by name. It's optional: keep the skip button and lock nothing behind signing in. This is the first of six planned PRs that end with a server for Finance.

- The app asks with the web client ID. Google then matches the build to an Android client ID by package name and signing key, so each build (released, `.debug`, `.staging`) has its own in the HelloChad Google Cloud project. Client IDs are public, but never put the web client's secret in the app or this repo.
- Nothing checks the ID token yet, so the name is for display only. Never use it to decide what someone can see. When the server arrives, it must verify the token and a one-time nonce.
- Only the name is saved, in the `google_account` preference file, which `res/xml` leaves out of backups. Never save or log the ID token.
- Google reports some setup mistakes, such as a wrong signing key, as if the user had cancelled. `signInProblem` catches the known one.

## Server

`server/` is a Cloudflare Worker with a D1 (SQLite) database. The app doesn't use it yet. `src/index.ts` has the endpoints, `src/google.ts` checks Google's ID token, and `src/sessions.ts` has all the database queries. In `server/`, run `npm ci` once, then `npm run check` and `npm test`. `npm run dev` runs it on this PC.

- Merging a change to `server/` to `main` tests it and puts it online through `.github/workflows/server.yml`. It doesn't publish an app release. Merge a server change before the app change that needs it.
- Signing in takes a one-time nonce from `POST /auth/nonce`, which must come back inside the ID token sent to `POST /auth/google`.
- Only accounts in the `ALLOWED_SUBS` Worker secret get a session. If it's missing, nobody does. Friends' sign-in to the app itself doesn't depend on it.
- Store only the hash of a session token, and only the `sub` for a user, never a name or email. Never log a token, or an error message that could hold one.
- Never edit a migration that has reached `main`. Add a new one, and keep it working with the server code already online, because the database changes first.

## Botany

Compares two services on photos picked with Android's photo picker, which needs no permission. Up to 5 photos of one plant go to each service in one request. Pl@ntNet (`PlantNet.kt`) gives its top 3 species with reference photos. Claude Haiku 5.5 (`ClaudePlants.kt`) then compares the photos with those and picks one, or none. It isn't told the scores, so it judges the photos. Without Pl@ntNet's choices, Claude names the plant on its own. Either works alone. There is no agent and no server.

- Each user enters their own keys. `ApiKeyStore.kt` keeps them encrypted on the phone with `PhoneCipher.kt`, and the rules in `res/xml` leave them out of backups. Keep those rules matched to the preference file's name, `claude_key`, which holds both.
- Never put an API key in the app, the tests or this public repo, and never log one or show one in an error. Pl@ntNet's key goes in the web address, so never show or log its address or Java's network error messages either.
- `PhotoLoader.kt` re-saves each photo at up to 1280 pixels, which also strips its location. Send that copy, never the original.
- Pl@ntNet lists reference photos most like the user's first, which are often leaves. `pickReferences` prefers a whole plant and a flower.
- Always show a Pl@ntNet reference photo's credit with it. Pl@ntNet's free plan also asks apps to show its credit sentence and logo.
- Claude also gets the phone's current city and state as a hint, from `currentCity` in `AddressLookup.kt`. Never send it anything more exact. Botany must still work when location is off or refused.
- `PlantReport.kt` makes the PDF behind "Share PDF report", for judging results. Keep the app version and model name in it, and never put a key in it.
- Never name a real plant in Claude's prompts, even as an example. It can sway the answer.
- Haiku 5.5 rejects `temperature`, `top_p` and `top_k`, and `max_tokens` includes its thinking.

## Finance

Reads bank, card and investment accounts through Plaid. This is phase 1: the phone calls Plaid directly with each user's own keys. Phase 2 moves the keys and tokens to a small server with Google sign-in.

- Plaid says not to create link tokens or keep access tokens in a mobile app. That is only acceptable here because every user enters their own keys. Never ship a shared Plaid key in the app or this public repo.
- `FinanceRepository.kt` is the line between the phases. The interface passes out no tokens, so a server version can replace `PhoneFinanceRepository`. Keep new Plaid calls behind it.
- A free Trial allows 10 real banks ever, and removing one doesn't give its place back. Save the public token before exchanging it, never drop a finished link, and never delete saved state just because it can't be decrypted.
- `FinanceStore` keeps everything in one encrypted entry in the `finance` preference file, which `res/xml` leaves out of backups. Balances and transactions stay in memory only. Never log or show a key or token.
- `TokenBackup.kt` makes the password-protected file. It leaves out the Plaid keys. Keep reading version 1 files.
- `FinanceLock.kt` hides the screen but doesn't tie the encryption key to the fingerprint, because Android erases such a key when the screen lock changes, which would lose the tokens.
- `PlaidSetup.kt` holds the setup steps. Each build has its own package name (released, `.debug`, `.staging`), and each must be added to Plaid's allowed Android package names.
- Uninstalling the debug or staging app erases its tokens, so link real banks only in the released app. Test with Sandbox: `user_good` and `pass_good`.
- Plaid's SDK needs Android 7.1, which sets `minSdk`.

## Nearest home

`NearestHomeScreen.kt` has a toggle between two address sources: the City of Phoenix parcel map (single-family lots, free, no key) and Android's Geocoder. `AddressLookup.kt` holds the lookups and `Homes.kt` the parsing and distance math.

- `AddressLookupTest` (on-phone) calls the live services with an arbitrary point. Never put Chad's real location or home search data in this public repo.

`AddressSearch.kt` shows the same card for a pasted address. Android's Geocoder finds it, then the parcel map supplies the exact lot if it has that house. It shows nothing when Android finds only the street or city, because the schools could be wrong.

## School zones

Tapping a card in either tab expands it to show its 2027-28 Kyrene elementary and middle schools and its Tempe Union high school, looked up offline by `SchoolZones.kt` from the middle of the lot, or from the Geocoder's own point in the Android address tab.

- `app/src/main/assets/school_zones.txt` is generated from Kyrene's maps by `tools/build_school_zones.py`; don't edit it by hand or commit the map images.
- `school_ratings.csv` beside it holds GreatSchools scores, copied by hand from the home-search skill. Scores of 8 and up show green, 6 and 7 orange, and below 6 red. When updating them, also change the date shown in `NearestHomeScreen.kt`.
- Lagos has no zone on purpose: it is open enrollment only, so nearby homes are assigned to Milenio.
- The high school line in `SchoolZones.kt` follows Chandler Blvd and Mountain Pkwy, with a warning within about 500 ft. North of Ray Rd the district map is vague, so homes within half a mile of the diagonal get a "confirm" note.
- `school_zone_points.csv` in the test resources holds the expected elementary and middle schools at arbitrary points, from the home-search skill's own lookup. Regenerate both when the boundary year changes.

Where the zones don't cover a home, `NationalSchools.kt` looks up its district live from federal boundary maps, then shows the nearest school at each level in that district, with a link to look up its GreatSchools score. This works anywhere in the US. `SchoolFinder.kt` combines it with the zones and adds math and lunch numbers in Arizona.

- The district is reliable but the school is a guess, so keep the notes on the card. Only a district with one school at a level is certain.
- Never pick a school across a district line without saying so. A nearer school in the wrong district was a real bug.
- A school can list a grade it has no students in, and the federal data calls many small programs regular schools. `mainSchools` skips those by comparing enrollment within the district. The offline Phoenix list has no enrollment, so it can't.
- Some places have separate elementary and high school districts, so match the district by grade.
- A few district IDs, such as New York City's, match no schools. Those homes, and Phoenix-area homes when the search fails, get the nearest in any district (`NearbySchools.kt`).

- "See score" searches GreatSchools by the school's location and level, not its name, because names repeat and are abbreviated differently.

- Keep the filters and both years (schools and districts) in `NationalSchools.kt` the same as in `tools/build_school_locations.py`.
- `arizona_schools.csv` has math and lunch numbers for the whole state by federal school ID, for schools from the live search. Other states' numbers would each need their own source, and passing rates can't be compared between states.
- `school_locations.csv` and `arizona_schools.csv` are generated by `tools/build_school_locations.py`; don't edit them by hand. When updating it, also change the years shown in `NearestHomeScreen.kt` and `STATE_PASSING_MATH`.
- It also holds each school's math passing rate and free or reduced lunch percentage, shown for assigned and nearest schools alike. They are Arizona Department of Education numbers from MAG's public map server, because azed.gov blocks scripts.
- Its last column is students by race, from NCES. Show every group, not a combined total, in the order Chad chose: Asian, mixed race, White, Hispanic, Black, then the rest.
- Don't copy GreatSchools scores into it. Their API leaves out the 1-10 scores and its terms don't allow storing the data.

## Releases

Every push to `main`, except one that only changes Markdown files or the server, runs `.github/workflows/release.yml`: unit tests, a signed release build, then a GitHub Release with the APK. The phone gets it through Obtainium or the app's own Update button. The version code is the workflow run number.

`AppUpdate.kt` checks the latest GitHub release at launch, and `UpdateCard.kt` shows the button. Only the released app checks; debug and staging builds have other app IDs. `ShareApp.kt` copies the download link for friends.

- Push to `main` only when Chad asks, because it ships to the phone.
- Before every push, check the release build on the phone: run `.\gradlew.bat installStaging`, launch `io.github.cwripley1.chadhello.staging/com.example.myapplication.MainActivity`, confirm `adb shell pidof io.github.cwripley1.chadhello.staging` prints a process ID, then uninstall it. Compiling is not enough: 1.0.3 built fine but crashed at launch because of code shrinking.
- Keep the APK named `ChadHello.apk` and the tags `v1.0.<version code>`. The README's download link, the app's Share with friends link and the updater in already installed apps depend on both.
- Signing uses the repository secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`; the key alias is `chadhello`. Never commit the key.
- Don't change the signing key or `applicationId`: either one breaks updates to the installed app. Don't rename the workflow file, since that restarts run numbers and Android rejects lower version codes.
