CREATE TABLE plaid_keys (
  user_sub TEXT NOT NULL REFERENCES users (sub) ON DELETE CASCADE,
  environment TEXT NOT NULL CHECK (environment IN ('sandbox', 'production')),
  keys TEXT NOT NULL, -- The client_id and secret together, encrypted by src/encryption.ts.
  PRIMARY KEY (user_sub, environment)
) STRICT;
