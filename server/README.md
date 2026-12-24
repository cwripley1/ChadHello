# Server

A small Cloudflare Worker that checks Google sign-ins, remembers who is signed in, talks to Plaid for the Finance tab, and can name plants with Pl@ntNet and Claude for Botany. It's online at `https://chadhello.cwripley1.workers.dev`. The app uses it for signing in, for fake banks if someone turns that on, for real banks once someone moves them here, and for Botany once someone moves their keys here.

## How signing in works

1. The app asks for a one-time code: `POST /auth/nonce`.
2. Google puts that code inside a signed ID token.
3. The app sends the token to `POST /auth/google`.
4. The server checks the token, the code and the allowed list, then returns a session token that lasts 30 days.

## Endpoints

| Endpoint | What it does |
|---|---|
| `GET /health` | Answers if the server and database work |
| `POST /auth/nonce`, `/auth/google`, `/auth/sign-out` | Signing in and out |
| `DELETE /me` | Deletes everything stored about you |
| `GET /plaid/keys` | Says whether your test and real Plaid keys are saved. Never returns them |
| `PUT /plaid/keys` | Checks your test or real Plaid keys with Plaid, then saves them encrypted |
| `POST /plaid/link-token` | Gets a one-time token that opens Plaid's linking screen, for test banks unless it's sent `"environment": "production"` |
| `GET /plaid/banks` | Lists your banks, after trying again to finish any link that was cut short |
| `POST /plaid/banks` | Turns a finished link into a bank |
| `POST /plaid/banks/import` | Takes over a bank whose token the phone already has, after Plaid says the token works |
| `GET /plaid/real-links` | Says how many of Plaid's real links you've used |
| `POST /plaid/real-links` | Records the links the phone used, keeping the higher count |
| `GET /plaid/banks/<id>` | Loads a bank's accounts, last 30 days of transactions and holdings |
| `POST /plaid/banks/<id>/link-token` | The same as `/plaid/link-token`, for signing in again at that bank |
| `DELETE /plaid/banks/<id>` | Ends Plaid's access to a bank, then deletes it |
| `GET /botany/keys` | Says whether your Pl@ntNet and Claude keys are saved. Never returns them |
| `PUT /botany/keys` | Checks a Pl@ntNet or Claude key with its service, then saves it encrypted |
| `DELETE /botany/keys/<service>` | Deletes your `plantnet` or `claude` key |
| `POST /botany/plantnet` | Asks Pl@ntNet which plant the photos show, with your key |
| `POST /botany/claude/identify` | Asks Claude which plant the photos show, with your key |
| `POST /botany/claude/pick` | Asks Claude which of Pl@ntNet's choices the photos show |

`DELETE /me` and everything under `/plaid/` and `/botany/` need a session. The Plaid and Botany ones also need you to still be on the allowed list. Test (Sandbox) and real (Production) banks each use their own keys, and a token's own prefix says which it is.

## Banks

- **Never lose a link.** Real links are limited, and Plaid gives each bank's token only once. Save a finished link before asking for its token, and drop it only when Plaid refuses it after 35 minutes. Plaid allows 30.
- **Don't save balances or transactions.** They pass through to the phone.
- **Count real links.** Plaid's free Trial allows 10, and removing a bank doesn't give one back. A real link counts the first time it's saved, even if Plaid never finishes it. Moving a bank in with `/plaid/banks/import` doesn't count, because it isn't linked again.
- **Moving a bank twice keeps one.** It's saved by Plaid's ID for the bank, so an interrupted move can be repeated.
- **Deleting your data doesn't end Plaid's access.** `DELETE /me` only deletes what's stored here, so remove each bank first.

## Plants

The app doesn't use these yet. Until it does, it still calls Pl@ntNet and Claude itself with keys kept on the phone.

- **Photos come as multipart form data,** so they aren't encoded twice: 1 to 5 JPEGs named `images`, each up to 3.5 MB, and an optional `place` hint for Claude. A request must say its size and be 12 MB at most.
- **A pick sends Pl@ntNet's choices** as `choice` fields, in order, with up to 2 reference photos each as `reference1`, `reference2` and so on. It answers with `choice` counting from 1, or 0 if none fits.
- **Pl@ntNet's answer is trimmed** to what the app shows: up to 3 choices, each with its names, score and Pl@ntNet's own reference photos.
- **The prompts and model match the app's,** so the answers don't change when it moves to the server.
- **Errors say which service and its status,** like `{"error": "service_error", "service": "claude", "status": 429}`, so the app can show its usual message. A status of 0 means it couldn't be reached or gave no usable answer, and `no_key` means the key isn't saved here.
- **Don't store photos or answers.** They pass through to the phone.

| File | What it does |
|---|---|
| `src/index.ts` | The endpoints |
| `src/google.ts` | Checks Google's ID token |
| `src/sessions.ts` | One-time codes, sessions and users in the database |
| `src/plaid-routes.ts` | The endpoints under `/plaid/` |
| `src/plaid.ts` | Calls Plaid, and saves each person's Plaid keys |
| `src/banks.ts` | Links, loads and removes banks |
| `src/botany-routes.ts` | The endpoints under `/botany/` |
| `src/botany.ts` | Calls Pl@ntNet and Claude, and saves each person's keys for them |
| `src/http.ts` | Reading requests and answering them |
| `src/encryption.ts` | Encrypts what the database must not reveal |
| `src/env.ts` | The Worker secrets the code expects |
| `wrangler.jsonc` | Cloudflare settings. Nothing in it is secret |

The tables are described in [Database](migrations/README.md).

## Run and test it

You need Node.js 24. In this folder:

```powershell
npm ci
npm run check
npm test
npm run dev
```

`check` looks for type errors. `dev` runs the server on your PC with its own local database.

One test links a fake bank with the real Plaid, and is skipped unless you add your own Sandbox keys to `.dev.vars` in this folder, which Git ignores:

```
TEST_PLAID_CLIENT_ID=
TEST_PLAID_SECRET=
```

## Who can sign in

Only the Google account IDs in the `ALLOWED_SUBS` Worker secret, separated by commas. If it's missing, nobody can. This doesn't affect signing in to the app itself.

## Encryption key

`TOKEN_KEYS` is a Worker secret that encrypts the Plaid and Botany keys and banks in the database, with AES-GCM. It looks like `1:<key>`, where the key is 32 random bytes in base64.

- **Keep a copy in a password manager.** If it's lost, everything it encrypted is lost too.
- **To change it,** add a new one with the next number, like `1:<old key>,2:<new key>`. New values use the highest number. Keep the old one until nothing in the database starts with its number.
- **If it's missing or wrong,** only the Plaid and Botany endpoints stop working.
- **On your PC,** put a different one in `.dev.vars`, which Git ignores.

This PowerShell command copies a new one to the clipboard without showing it:

```powershell
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); Set-Clipboard "1:$([Convert]::ToBase64String($b))"
```

## Keep it private

- Never return a Plaid, Pl@ntNet or Claude key or a bank token to the phone, or save one unencrypted.
- Pl@ntNet takes its key in the address, so never log an address or an error that could hold one.
- Store only the hash of a session token.
- Store only Google's account ID (`sub`) for a person, never a name or email.
- Never log a token, or an error message that could hold one.

## Deployment

GitHub deploys the server when a change to this folder reaches `main`, as described in [Shipping](../DEVELOPERS.md#shipping). It uses two repository secrets: `CLOUDFLARE_ACCOUNT_ID`, and `CLOUDFLARE_API_TOKEN`, which needs permission to edit Workers and D1 and expires on December 23, 2027.
