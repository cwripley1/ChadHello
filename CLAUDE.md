# ChadHello

An Android app (`app/`) and a small server (`server/`). [DEVELOPERS.md](DEVELOPERS.md) explains how they fit together, run and ship.

Before changing an area, read its README. Its rules count as much as the ones here: [app](app/README.md), [server](server/README.md), [database](server/migrations/README.md), [school data](tools/README.md).

## Always

- This repo is public, so never commit, log or display secrets or a developer's personal information, such as their location.
- Push or merge to `main` only when a developer asks, because it ships to everyone who uses the app or server.
- Never change anything listed under [What must stay the same](DEVELOPERS.md#what-must-stay-the-same). It would break updates for everyone who has the app.

## Testing changes

- **App:** after each change, [install and open the debug build](DEVELOPERS.md#run-the-app) on an Android phone. Try wireless debugging first, then [the emulator](DEVELOPERS.md#without-a-phone).
- **Release:** before pushing an app change to `main`, [check the release build](DEVELOPERS.md#check-the-release-build-first).
- **Server:** after each change, run `npm run check` and `npm test` in `server/`.
- **No Android SDK or device,** such as in a cloud session: work on a branch, add or update unit tests where they help, and push it for a pull request. Fix it if its checks fail, and leave merging to a developer. Say in the pull request that the app wasn't opened on a device, and point out anything that could crash at launch.

## Docs

- Keep each fact in one place: the README closest to the code. Update it in the same pull request as the code.
- Keep this file to high-level rules for Claude, and link to the docs for everything else. CI fails if it's over 500 words.
