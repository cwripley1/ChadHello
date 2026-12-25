# Database

The server uses one Cloudflare D1 (SQLite) database, named `chadhello`.

| Table | Holds |
|---|---|
| `users` | Google account IDs, and when each was added. The server keeps at most `MAX_USERS` |
| `sessions` | A hash of each session token, whose it is and when it ends |
| `nonces` | One-time sign-in codes that haven't been used yet |
| `plaid_keys` | Each person's Plaid keys, encrypted. One row each for test and real banks |
| `banks` | Each linked bank's name and token, encrypted, and links that aren't finished yet |
| `real_links` | How many of Plaid's real links each person has used |
| `botany_keys` | Each person's Pl@ntNet and Claude keys, encrypted. One row for each |

## Changing the tables

Each numbered SQL file here is a migration. Cloudflare's tool, Wrangler, runs each one once and records it in a table called `d1_migrations`. GitHub does this for the real database on each deploy, and `npm run dev` does it for the one on your PC. Tests start with a fresh database every time.

- **Never edit a migration that has reached `main`.** It has already run, so the edit would be skipped. Add a new file, such as `0004_add_last_seen.sql`.
- **Keep it working with the server code already online.** The database changes first, so the old code runs on the new tables for a moment.
