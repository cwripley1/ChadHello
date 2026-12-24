-- How many real-bank links each person has used. Plaid's free Trial allows 10 in total,
-- and removing a bank doesn't give its link back, so this only ever goes up.
CREATE TABLE real_links (
  user_sub TEXT PRIMARY KEY REFERENCES users (sub) ON DELETE CASCADE,
  used INTEGER NOT NULL CHECK (used >= 0)
) STRICT;
