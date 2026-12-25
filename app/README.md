# App

The code is in `src/main/java/io/github/cwripley1/chadhello/`, in one folder per part of the app: `homes`, `botany`, `finance`, `signin`, `update` (updates and sharing), and `shared` (encryption, API keys and errors used by more than one part). Tests sit in the matching folders under `src/test/`.

`MainActivity.kt` opens `signin/AppStart.kt`, the sign-in screen, then `AppScreen.kt`, which holds the three tabs: Homes (`homes/NearestHomeScreen.kt`), Botany (`botany/BotanyScreen.kt`) and Finance (`finance/FinanceScreen.kt`).

## Keys and saved data

Keys and bank tokens are encrypted on the phone by `PhoneCipher.kt`. These preference files are also kept out of Android's backups:

| File | Holds |
|---|---|
| `google_account` | The signed-in person's name, and their server session |
| `claude_key` | The Claude and Pl@ntNet keys, saved by `ApiKeyStore.kt` |
| `finance` | Plaid keys and bank tokens |

The backup rules in `src/main/res/xml/` list these files by name, so rename both together and add any new private file there.

## Google sign-in

`GoogleSignIn.kt` uses Android's Credential Manager, then `SignInServer.kt` signs in to the [server](../server/README.md). Signing in adds a greeting, and a server session that Finance can use.

- **It's optional.** Keep the skip button, and lock nothing behind signing in.
- **It works without the server.** If the server is down or doesn't accept the account, the person is still signed in to the app, without a session. They get one by signing out and in again once the server accepts them.
- **Sessions run out.** The server decides when. The app checks at launch and asks the person to sign in again, but keeps their name and everything else working.
- **The name is only for display.** The app doesn't check Google's ID token, so never use the name to decide what someone can see. Save the name and the encrypted server session, never Google's token.
- **Each build has its own Android client ID** in the HelloChad Google Cloud project, matched by app ID and signing key. The app itself asks with the web client ID. Client IDs are public, but the web client's secret is not and isn't needed here.
- **Google reports some setup mistakes as "cancelled"**, such as a wrong signing key. `signInProblem` catches the known one.

## Homes

The Homes tab finds homes near you, and `AddressSearch.kt` looks up an address you paste in. `AddressLookup.kt` makes the requests, and `Homes.kt` reads the results and measures distance.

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

Up to 5 photos of one plant go to two services. Pl@ntNet (`PlantNet.kt`) gives its top 3 species with reference photos. Claude Haiku 5.5 (`ClaudePlants.kt`) compares those with the user's photos and picks one, or none. Either works alone.

**Through the server**
- Someone signed in to the [server](../server/README.md) can tap **Move keys to server**. `ServerBotany.kt` then sends the photos to the server, which calls both services with the keys it keeps. Anyone else, such as a friend who skipped signing in, uses the keys on their phone as before.
- A key the server has is used instead of the phone's. If the server can't be checked, Botany uses the phone's keys and says so.
- **Never lose a key.** The phone keeps its copy until a plant has identified through the server with that key, and deletes it only when the person taps the button and the server confirms it still has the key.
- The server passes on each service's answer in the same shape, so `parsePlantNet`, `plantsIn` and `pickIn` read both. A service's error comes back as its status, and shows the same message as on the phone.

**Photos and location**
- `PhotoLoader.kt` makes a smaller copy of each photo without its location. Send that copy, never the original.
- Claude also gets the phone's city and state as a hint, from `currentCity` in `AddressLookup.kt`. Never send anything more exact, and keep Botany working when location is off.

**Pl@ntNet**
- Its key goes in the web address, so never show or log that address, or Java's network errors, which can contain it.
- Always show the credit next to each reference photo. The free plan also asks for its credit sentence and logo.
- It lists the most similar photos first, which are often just leaves. `pickReferences` prefers a whole plant and a flower.

**Claude**
- Don't tell it Pl@ntNet's scores, so that it judges the photos.
- Never name a real plant in its prompts, even as an example. It can sway the answer.
- Haiku 5.5 rejects `temperature`, `top_p` and `top_k`, and `max_tokens` includes its thinking.

**The PDF report** (`PlantReport.kt`) is for judging results. Keep the app version and model name in it, and never a key.

## Finance

Shows bank, card and investment accounts through Plaid, with each user's own keys. There are two ways to reach it, and both can be in use at once:

| | Calls Plaid from | Used for |
|---|---|---|
| `PhoneFinanceRepository` | The phone | Everything for anyone without a server session, and banks that haven't moved |
| `ServerFinanceRepository` | The [server](../server/README.md) | Fake banks once someone signed in turns on **Link fake banks through my server**, and real banks once they've moved |

**Moving banks to the server** (`BankMove.kt`): someone signed in presses **Move to server**, for real or fake banks.

1. It finishes any link that was cut short, then sends that kind's Plaid keys, the banks' tokens and, for real banks, the count of real links used.
2. It checks that every bank loads through the server. Only then does the server take over, and new banks of that kind link through it.
3. The phone keeps its copy until the user presses **Delete the phone's copy**, which checks every bank again first. For real banks it also deletes the Production secret. Sandbox keys stay, so the server switch can still be turned off.

Every step is safe to repeat, because the server saves each bank once. The other kind of bank never moves with it.

- **Never ship a shared Plaid key.** Plaid says not to create link tokens or keep access tokens in a mobile app. It's only acceptable here because everyone uses their own keys.
- **Keep Plaid calls behind the `FinanceRepository` interface.** It never hands out tokens, so the screen doesn't care who holds them.
- **Send keys and tokens to the server only when the user asks,** with the switch or **Move to server**.
- **Never lose a linked bank.** Plaid's free Trial allows 10 real banks ever, and removing one doesn't give its place back. Save the public token before exchanging it, never drop a finished link, and never delete saved data just because it can't be decrypted.
- **Don't save balances or transactions.** They stay in memory.
- **Backups:** `TokenBackup.kt` makes a password-protected file without the Plaid keys. Keep it able to read version 1 files.
- **The lock only hides the screen.** `FinanceLock.kt` doesn't tie the encryption key to the fingerprint, because Android erases such a key when the screen lock changes, and the tokens would be lost.

**Testing:** use Plaid's Sandbox, with `user_good` and `pass_good`. Link real banks only in the released app, because uninstalling the debug or staging app erases its tokens. Each build's app ID must be on Plaid's list of allowed Android package names. `PlaidSetup.kt` holds the setup steps users see.

## Updates and sharing

`AppUpdate.kt` looks for a newer GitHub release at launch, and `UpdateCard.kt` shows the button. Only the released app checks. Obtainium can install updates too. `ShareApp.kt` copies the download link.

## Screen tests

Screen tests open the app's real screens on the computer, tap through them and check what they show, with no phone or emulator. They run with the other unit tests in `testDebugUnitTest`, so they run in every pull request's checks and in cloud sessions too. Robolectric stands in for Android, and Compose's test library does the tapping. `AppScreenTest` and `signin/SignInScreenTest` show how.

- **Open the app with `openApp()`** from `shared/ScreenTests.kt`. It starts at the sign-in screen, like a fresh install.
- **Google is always fake.** `openApp` swaps in `FakeGoogleAccount` through `LocalGoogleAccounts` in `AppStart.kt`, so tapping **Sign in with Google** signs in as "Test User" with no server session. `signedInBefore()` starts the app already signed in, or with an expired session.
- **Android's Keystore is fake too.** `FakeAndroidKeyStore` keeps made-up keys in memory, so anything that encrypts with `PhoneCipher` works.
- **Never use a real account, key, bank or network** in a screen test. Anything that would reach a server needs a fake first.
- **Wait for background work** with `waitForText()` after signing in, signing out or opening Finance, because saving and loading run off the main thread.
- Tabs share names with their screens' headings, so `AppScreenTest` finds a tab by its role.
- `src/test/resources/robolectric.properties` sets a phone-sized screen and the Android version the tests run on. Raise it once Robolectric supports the app's `targetSdk`.

What still needs a phone: real Google sign-in, real banks and outside services, the camera, real location, and updating over an older version.

## Screenshot tests

`ScreenshotTest` takes a picture of each screen, light and dark, with Roborazzi, and keeps them in `src/test/screenshots/`. The pull request check runs `verifyRoborazziDebug`, which runs every unit and screen test and fails if a screen no longer matches its picture. The failed check then uploads `screenshot-differences`, with each new picture beside the old one.

- **After an intended UI change,** re-record the pictures and commit them with the change, so the pull request's Files tab shows the before and after. Re-record only when the screen was meant to change.

  ```
  ./gradlew recordRoborazziDebug
  ```

- **Add a picture** by adding a test to `ScreenshotTest` that opens the screen with `openApp()` and calls `capture()`, then re-record.
- Pictures need `@GraphicsMode(NATIVE)`, the fixed colors that `openApp` sets, and the screen size in `robolectric.properties`, so they come out the same on every computer. Differences under 0.1% of pixels are ignored.
