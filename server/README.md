# Server

A small Cloudflare Worker that checks Google sign-ins and remembers who is signed in. It's online at `https://chadhello.cwripley1.workers.dev`, but the app doesn't use it yet.

## How signing in works

1. The app asks for a one-time code: `POST /auth/nonce`.
2. Google puts that code inside a signed ID token.
3. The app sends the token to `POST /auth/google`.
4. The server checks the token, the code and the allowed list, then returns a session token that lasts 30 days.

The other endpoints are `GET /health`, `POST /auth/sign-out` and `DELETE /me`, which deletes everything stored about you.

| File | What it does |
|---|---|
| `src/index.ts` | The endpoints |
| `src/google.ts` | Checks Google's ID token |
| `src/sessions.ts` | One-time codes, sessions and users in the database |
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

## Keep it private

- Store only the hash of a session token.
- Store only Google's account ID (`sub`) for a person, never a name or email.
- Never log a token, or an error message that could hold one.

## Deployment

GitHub deploys the server when a change to this folder reaches `main`, as described in [Shipping](../DEVELOPERS.md#shipping). It uses two repository secrets: `CLOUDFLARE_ACCOUNT_ID`, and `CLOUDFLARE_API_TOKEN`, which needs permission to edit Workers and D1 and expires on December 23, 2027.
