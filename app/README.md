# App

The code is in `src/main/java/io/github/cwripley1/chadhello/`, in one folder per part of the app: `homes`, `botany`, `signin`, `update` (updates and sharing), and `shared` (encryption, API keys and errors used by more than one part). Tests sit in the matching folders under `src/test/`.

`MainActivity.kt` opens `signin/AppStart.kt`, the sign-in screen, then `AppScreen.kt`, which holds the two tabs: Homes (`homes/NearestHomeScreen.kt`) and Botany (`botany/BotanyScreen.kt`). Each tab has a top bar with its name and a gear that opens `settings/SettingsScreen.kt`: the account, Connections (Pl@ntNet and Claude) and the app. Botany fills in the Connections rows through `settings/AppHub.kt`, because it holds the data and actions behind them. Colors, type and shapes are in `ui/theme/`; screens use those and never pick their own colors.

## Keys and saved data

Botany's keys live only on the [server](../server/README.md). What the phone still saves is encrypted by `PhoneCipher.kt`, and these preference files are kept out of Android's backups:

| File | Holds |
|---|---|
| `google_account` | The signed-in person's name, their server session, and whether the server was full |
| `claude_key` | Claude and Pl@ntNet keys saved by older versions of the app. `OldPhoneKeys` in `Keys.kt` only reads them to move them to the server, then deletes them |
| `finance` | Left by older versions, which had a Finance tab. `OldFinanceData.kt` deletes it at each launch, without telling Plaid. Remove that once nobody can still have one |

The backup rules in `src/main/res/xml/` list these files by name, so rename both together and add any new private file there.

## Google sign-in

`GoogleSignIn.kt` uses Android's Credential Manager, then `SignInServer.kt` signs in to the [server](../server/README.md). Signing in adds a greeting, and a server session that Botany uses.

- **It's optional.** Keep the skip button. Homes works without it. Botany needs it, because it keeps keys only on the server, and `serverNeed` in `ServerAccess.kt` says why when it can't be used.
- **The server takes 5 accounts.** Once it's full it refuses new ones with `server_full`, and the app says so instead of asking the person to sign in again.
- **It works without the server.** If the server is down or doesn't accept the account, the person is still signed in to the app, without a session. They get one by signing out and in again once the server accepts them.
- **Sessions run out.** The server decides when. The app checks at launch and asks the person to sign in again, but keeps their name and everything else working.
- **The name is only for display.** The app doesn't check Google's ID token, so never use the name to decide what someone can see. Save the name and the encrypted server session, never Google's token.
- **Each build has its own Android client ID** in the HelloChad Google Cloud project, matched by app ID and signing key. The app itself asks with the web client ID. Client IDs are public, but the web client's secret is not and isn't needed here.
- **Google reports some setup mistakes as "cancelled"**, such as a wrong signing key. `signInProblem` catches the known one.

## Homes

The Homes tab has one search field (`AddressSearch.kt`): with nothing typed, its location button finds homes near you, and once you type or paste an address, it looks that up. Tests swap the lookup for a fake through `LocalAddressLookup`. `AddressLookup.kt` makes the requests, and `Homes.kt` reads the results and measures distance.

- Homes come from the City of Phoenix parcel map (free, no key, single-family lots only) or Android's Geocoder, which works anywhere.
- For a pasted address, Android finds it, then the parcel map supplies the exact lot if it has that house. If Android finds only the street or city, the app shows nothing, because the schools could be wrong.
- `AddressLookupTest` runs on a phone and calls the live services, using an arbitrary point.

## Schools

Tapping a home shows its schools. `SchoolFinder.kt` picks one of these sources:

1. **Assigned schools**, in Ahwatukee. `SchoolZones.kt` looks them up offline from the middle of the lot, or from the Geocoder's point.
2. **Nearest schools in the home's district**, anywhere else in the US. `NationalSchools.kt` looks these up live from federal maps.
3. **Nearest schools in any district**, when the district matches no schools (New York City's, for example) or a search in the Phoenix area fails. `NearbySchools.kt` handles these.

### Assigned schools

- Kyrene covers elementary and middle school, and Tempe Union covers high school.
- Lagos has no zone on purpose. It's open enrollment only, so homes near it are assigned to Milenio.
- The high school line follows Chandler Blvd and Mountain Pkwy, with a warning within about 500 ft. North of Ray Rd the district's map is vague, so homes within half a mile of the diagonal get a "confirm" note.

### Nearest schools

- **The district is reliable, but the school is a guess.** Keep the notes on the card that say so. It's only certain when the district has one school at that level.
- **Never pick a school in another district without saying so.** That was a real bug.
- Some places have separate elementary and high school districts, so match the district by grade.
- Federal data lists grades with no students and calls many small programs regular schools. `mainSchools` skips those by comparing enrollment within the district. The offline Phoenix list has no enrollment, so it can't.

### Numbers on the card

- GreatSchools scores show green for 8 and up, orange for 6 and 7, and red below 6.
- "See score" searches GreatSchools by location and level, because school names repeat and are abbreviated differently.
- Show every race group, not a combined total, in this order: Asian, mixed race, White, Hispanic, Black, then the rest.
- Math and lunch numbers cover only Arizona. Passing rates can't be compared between states.

[School data](../tools/README.md) explains where the numbers come from and how to update them.

## Botany

The tab is one photo area with Take a photo and Choose photos. With no keys yet, its Add a key button (or **Add** under Settings > Connections) opens the cards for adding them, and the keys are listed and removed there too. The photo tips and where photos are sent fold behind one line each.

Up to 5 photos of one plant go to two services. Pl@ntNet (`PlantNet.kt`) gives its top 3 species with reference photos. Claude Haiku 5.5 (`ClaudePlants.kt`) compares those with the user's photos and picks one, or none. Either works alone.

**Through the server**
- Botany sends the photos to the [server](../server/README.md) through `ServerBotany.kt`, and the server calls both services with the person's own keys. The phone never keeps a key. New keys go straight to the server, which checks each with its service before saving it.
- Without a server session, Botany shows why and identifies nothing.
- **Never lose a key.** Older versions of the app kept keys on the phone. Botany offers **Move keys to server** for those, and deletes the phone's copy only once the server says it has that key. Remove `OldPhoneKeys` and the move card once nobody can still have one.
- The server passes on each service's answer in the same shape, so `parsePlantNet`, `plantsIn` and `pickIn` read it. A service's error comes back as its status, and shows the same message the app always showed.
- The prompts and the Claude model live on the server. `CLAUDE_MODEL` here only names it in the PDF report, so keep them the same.

**Photos and location**
- `PhotoLoader.kt` makes a smaller copy of each photo without its location. Send that copy, never the original.
- **Take a photo** opens the phone's camera app with Android's `TakePicture`, which saves into a file in the app's cache (`CameraPhotos.kt`). Up to 5 taken photos wait in the photo area until **Identify plant**, then the full-size files are deleted. Don't add the camera permission: with it declared, Android won't open the camera app until it's granted.
- Claude also gets the phone's city and state as a hint, from `currentCity` in `AddressLookup.kt`. Never send anything more exact, and keep Botany working when location is off.

**Pl@ntNet**
- Always show the credit next to each reference photo. The free plan also asks for its credit sentence and logo.
- It lists the most similar photos first, which are often just leaves. `pickReferences` prefers a whole plant and a flower.

**The PDF report** (`PlantReport.kt`) is for judging results. Keep the app version and model name in it, and never a key.

## Updates and sharing

`AppUpdate.kt` looks for a newer GitHub release at launch, and `UpdateCard.kt` shows it in Settings, with a dot on the gear while one is waiting. Only the released app checks. Obtainium can install updates too. `ShareApp.kt` copies the download link.

## Screen tests

Screen tests open the app's real screens on the computer, tap through them and check what they show, with no phone or emulator. They run with the other unit tests in `testDebugUnitTest`, so they run in every pull request's checks and in cloud sessions too. Robolectric stands in for Android, and Compose's test library does the tapping. `AppScreenTest` and `signin/SignInScreenTest` show how.

- **Open the app with `openApp()`** from `shared/ScreenTests.kt`. It starts at the sign-in screen, like a fresh install.
- **Google is always fake.** `openApp` swaps in `FakeGoogleAccount` through `LocalGoogleAccounts` in `AppStart.kt`, so tapping **Sign in with Google** signs in as "Test User" with no server session. `signedInBefore()` starts the app already signed in, or with an expired session.
- **Android's Keystore is fake too.** `FakeAndroidKeyStore` keeps made-up keys in memory, so anything that encrypts with `PhoneCipher` works.
- **ChadHello's server is fake too.** Pass a `FakeChadHelloServer` to `openApp(server = ...)`, and start with `signedInWithSession()` for a made-up session that only it accepts. `FakeServerReplies` sets it up with both Botany keys, with nothing, or as broken. Each route answers with a set reply, and `unanswered` lists any request it didn't expect. The screens find the server through `LocalServerAddress`, which the app leaves as the real one. Without a fake server, `openApp` points the app at an address that refuses every connection.
- **Picked and taken photos are fake.** `openApp(photos = listOf(samplePlantPhoto()))` answers Android's photo picker with a made-up photo, so a test can identify a plant against the fake server. The camera saves the same photo, every permission is refused, and every other screen opened for a result gets the picked photos, so use it only in tests that take or pick photos. It returns the fake, which counts how often the camera opened.
- **Never use a real account, key or network** in a screen test.
- Every tab stays loaded beside the one in view, so use `waitForShown()` for text that more than one tab shows.
- **Wait for background work** with `waitForText()` after signing in, signing out or opening Botany, because saving and loading run off the main thread.
- Tabs share names with the top bar's title, so `AppScreenTest` finds a tab by its role.
- `src/test/resources/robolectric.properties` sets a phone-sized screen and the Android version the tests run on. Raise it once Robolectric supports the app's `targetSdk`.

What still needs a phone: real Google sign-in, outside services, the camera, real location, and updating over an older version.

## Screenshot tests

`ScreenshotTest` takes a picture of each screen, light and dark, with Roborazzi, and keeps them in `src/test/screenshots/`. The pull request check runs `verifyRoborazziDebug`, which runs every unit and screen test and fails if a screen no longer matches its picture. The failed check then uploads `screenshot-differences`, with each new picture beside the old one.

- **After an intended UI change,** re-record the pictures and commit them with the change, so the pull request's Files tab shows the before and after. Re-record only when the screen was meant to change.

  ```
  ./gradlew recordRoborazziDebug
  ```

- **Add a picture** by adding a test to `ScreenshotTest` that opens the screen with `openApp()` and calls `capture()`, then re-record.
- Pictures need `@GraphicsMode(NATIVE)`, ChadHello's fixed colors (the app never takes colors from the wallpaper), and the screen size in `robolectric.properties`, so they come out the same on every computer. Differences under 0.1% of pixels are ignored.
