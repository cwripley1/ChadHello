-- Times are in seconds since 1970.
CREATE TABLE users (
  sub TEXT PRIMARY KEY, -- Google's permanent ID for the account. No name or email is stored.
  created_at INTEGER NOT NULL
) STRICT;

CREATE TABLE sessions (
  token_hash TEXT PRIMARY KEY, -- SHA-256, so a leaked database can't be used to sign in.
  user_sub TEXT NOT NULL REFERENCES users (sub) ON DELETE CASCADE,
  expires_at INTEGER NOT NULL
) STRICT;
CREATE INDEX sessions_by_user ON sessions (user_sub);
CREATE INDEX sessions_by_expiry ON sessions (expires_at);

-- Each is deleted when used, so a stolen Google token can't be replayed.
CREATE TABLE nonces (
  nonce TEXT PRIMARY KEY,
  expires_at INTEGER NOT NULL
) STRICT;
CREATE INDEX nonces_by_expiry ON nonces (expires_at);
