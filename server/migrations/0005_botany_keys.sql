CREATE TABLE botany_keys (
  user_sub TEXT NOT NULL REFERENCES users (sub) ON DELETE CASCADE,
  service TEXT NOT NULL CHECK (service IN ('plantnet', 'claude')),
  key TEXT NOT NULL, -- Encrypted by src/encryption.ts.
  PRIMARY KEY (user_sub, service)
) STRICT;
