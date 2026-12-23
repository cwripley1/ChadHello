# ChadHello

An Android app (`app/`) and a small server (`server/`). [DEVELOPERS.md](DEVELOPERS.md) explains how they fit together, run and ship.

Before changing an area, read its README. Its rules count as much as the ones here: [app](app/README.md), [server](server/README.md), [database](server/migrations/README.md), [school data](tools/README.md).

## Always

- **This repo is public.** Never put a key, token, password, the signing key or the Google web client's secret in it, in the app or in a test. Never log one or show one in an error.
- Never put Chad's real location or home search data in the repo.
- Push or merge to `main` only when Chad asks. App changes ship to Chad's phone, and server changes go online.
- Never change anything listed under [What must stay the same](DEVELOPERS.md#what-must-stay-the-same). It would break updates for everyone who has the app.

## On Chad's Windows PC

- After each app change, [install and open the debug build](DEVELOPERS.md#run-the-app) on Chad's Pixel 7, which is paired over wireless debugging. If it can't be reached, use [the emulator](DEVELOPERS.md#without-a-phone).
- Before every push to `main` that changes the app, [check the release build](DEVELOPERS.md#check-the-release-build-first).
- After each server change, run `npm run check` and `npm test` in `server/`.

## In a cloud session

There is no Android SDK and no phone, so skip the app steps above.

- Work on the session's own branch, and add or update unit tests where they help. Never push to `main`.
- Push the branch so Chad can open a pull request. If its checks fail, fix the branch.
- Leave merging to Chad. Say in the pull request that the app wasn't opened on a device, and point out anything that could crash at launch.

## Docs

- Keep each fact in one place: the README closest to the code. Update it in the same pull request as the code.
- Keep this file to rules for Claude, and link to the docs for everything else.
