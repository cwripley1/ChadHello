-- Times are in seconds since 1970.
CREATE TABLE banks (
  id TEXT PRIMARY KEY, -- Random, and all the phone ever sees of a bank's identity.
  user_sub TEXT NOT NULL REFERENCES users (sub) ON DELETE CASCADE,
  environment TEXT NOT NULL CHECK (environment IN ('sandbox', 'production')),
  status TEXT NOT NULL CHECK (status IN ('pending', 'linked')), -- Pending until Plaid gives us its token.
  link_hash TEXT NOT NULL, -- SHA-256 of the one-time link, so sending it twice doesn't make two banks.
  data TEXT NOT NULL, -- The bank's name and tokens, encrypted by src/encryption.ts.
  created_at INTEGER NOT NULL,
  UNIQUE (user_sub, link_hash)
) STRICT;
