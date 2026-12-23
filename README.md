# ChadHello

An Android app that finds the homes nearest to you in Phoenix and shows their schools.

**[Download the latest version](https://github.com/cwripley1/ChadHello/releases/latest/download/ChadHello.apk)** (Android 7.1 or newer)

## Install

1. Tap the download link above on your Android phone.
2. Open the downloaded file. If Android asks, allow your browser to install apps.
3. Tap **Install**. If Play Protect shows a warning, check that you downloaded the file from this page.

## Updates

The app checks for a new version when it opens. Tap **Update** when one appears. The first time, Android asks you to allow ChadHello to install apps.

## Google sign-in

The app opens with a sign-in screen, then greets you by name. You can skip it, and everything works without it. The app keeps only your name on your phone. It doesn't send your account to any server.

## Botany

Choose up to 5 photos of one plant to find out what it is. [Pl@ntNet](https://my.plantnet.org) gives its top 3 matches with reference photos, and Claude compares them with your photos and picks one. The whole plant, a branch with leaves, both sides of a leaf, and any flower or fruit work best together. You can use either one alone.

Each needs your own key: a free [Pl@ntNet key](https://my.plantnet.org/settings/api-key), or a [Claude API key](https://platform.claude.com/settings/keys) billed to your API account. The app keeps keys encrypted on your phone and sends each one only to its own service, along with the photos you choose, without their location. If you allow location, Claude also gets your current city and state as a hint. Both can be wrong, so don't eat or handle a plant based on their answers.

The image-based plant species identification service used, is based on the Pl@ntNet recognition API, regularly updated and accessible through the site https://my.plantnet.org/

## Finance

See your bank, card and investment accounts in one place, through [Plaid](https://plaid.com). It can only read accounts, not move money. The app walks you through creating your own free Plaid developer account, trying it with fake banks, and then turning on real ones. Plaid's free Trial covers 10 real banks in total, for people in the US and Canada.

Your Plaid keys and bank tokens are encrypted on your phone and sent only to Plaid. Balances and transactions aren't saved. Finance locks with your phone's fingerprint or PIN. Save a password-protected backup after linking a real bank, because uninstalling the app erases its tokens and linking again uses up another of the 10.

## What it covers

- Each school shows its math passing rate and its share of students who qualify for free or reduced-price lunch, from Arizona Department of Education data for 2024-25. Students by race come from federal data for the same year.
- You can find the homes nearest to you or paste in an address.
- Home lookups use the City of Phoenix parcel map. The Android address tab works anywhere.
- Assigned schools cover Ahwatukee. Anywhere else in the US, the app looks up the home's school district from federal maps and shows the nearest schools in it, which may not be the assigned ones. If the district can't be matched, it shows the nearest in any district and says so. Math and lunch numbers cover only Arizona. Confirm with the district.

Finding a home sends your location to the City of Phoenix parcel map and Android's address service, only when you tap the button. Looking up an address sends it to the same two services.

## Working on the code

See the [developer guide](DEVELOPERS.md).
