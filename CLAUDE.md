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
- **No Android SDK or device,** such as in a cloud session: work on a branch, add or update unit tests and [screen tests](app/README.md#screen-tests) where they help, and push it for a pull request. Fix it if its checks fail, and leave merging to a developer. Say in the pull request that the app wasn't opened on a device, and point out anything that could crash at launch.

## Agent workers

Planned work follows the framework in [cwripley1/agent-workers](https://github.com/cwripley1/agent-workers) (FRAMEWORK.md). When you're dispatched to a task issue:

- Read the issue, its parent Feature issue and the feature artifact it links, and work only on that task.
- Claim it first: assign yourself, swap `status:ready` for `status:in-progress`, and comment that you claimed it. If it's already assigned, stop.
- A PR task ends in one PR that says `Closes cwripley1/ChadHello#<n>` and shows each proof. An agent task ends in a findings comment, then you close the issue.
- When your task finishes, mark it done in both places in the same step: the issue is closed, and the task gets `done:1` in the feature artifact. If you can't edit the artifact, say so in your last comment.
- Never close human tasks or gates.

## Docs

- Keep each fact in one place: the README closest to the code. Update it in the same pull request as the code.
- Keep this file to high-level rules for Claude, and link to the docs for everything else. CI fails if it's over 500 words.
