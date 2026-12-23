# Server

A small Cloudflare Worker that checks Google sign-ins, remembers who is signed in, and is learning to talk to Plaid for the Finance tab. It's online at `https://chadhello.cwripley1.workers.dev`. The app uses it only for signing in so far.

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
| `GET /plaid/keys` | Says whether your Plaid keys are saved. Never returns them |
| `PUT /plaid/keys` | Checks your Plaid keys with Plaid, then saves them encrypted |

The last three need a session. The Plaid ones also need you to still be on the allowed list, and take only Sandbox (test) keys for now.

| File | What it does |
|---|---|
| `src/index.ts` | The endpoints |
| `src/google.ts` | Checks Google's ID token |
| `src/sessions.ts` | One-time codes, sessions and users in the database |
| `src/plaid.ts` | Calls Plaid, and saves each person's Plaid keys |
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

## Who can sign in

Only the Google account IDs in the `ALLOWED_SUBS` Worker secret, separated by commas. If it's missing, nobody can. This doesn't affect signing in to the app itself.

## Encryption key

`TOKEN_KEYS` is a Worker secret that encrypts the Plaid keys in the database, with AES-GCM. It looks like `1:<key>`, where the key is 32 random bytes in base64.

- **Keep a copy in a password manager.** If it's lost, everything it encrypted is lost too.
- **To change it,** add a new one with the next number, like `1:<old key>,2:<new key>`. New values use the highest number. Keep the old one until nothing in the database starts with its number.
- **If it's missing or wrong,** only the Plaid endpoints stop working.
- **On your PC,** put a different one in `.dev.vars`, which Git ignores.

This PowerShell command copies a new one to the clipboard without showing it:

```powershell
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); Set-Clipboard "1:$([Convert]::ToBase64String($b))"
```

## Keep it private

- Never return a Plaid key or bank token to the phone, or save one unencrypted.
- Store only the hash of a session token.
- Store only Google's account ID (`sub`) for a person, never a name or email.
- Never log a token, or an error message that could hold one.

## Deployment

GitHub deploys the server when a change to this folder reaches `main`, as described in [Shipping](../DEVELOPERS.md#shipping). It uses two repository secrets: `CLOUDFLARE_ACCOUNT_ID`, and `CLOUDFLARE_API_TOKEN`, which needs permission to edit Workers and D1 and expires on December 23, 2027.
