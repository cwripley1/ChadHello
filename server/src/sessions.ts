const NONCE_SECONDS = 10 * 60;
const SESSION_SECONDS = 30 * 24 * 60 * 60;

export const now = () => Math.floor(Date.now() / 1000);

const randomToken = () => crypto.getRandomValues(new Uint8Array(32)).toBase64({ alphabet: "base64url", omitPadding: true });

export async function hash(token: string): Promise<string> {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token))).toHex();
}

export async function createNonce(db: D1Database): Promise<string> {
  const nonce = randomToken();
  await db.batch([
    db.prepare("DELETE FROM nonces WHERE expires_at <= ?").bind(now()),
    db.prepare("INSERT INTO nonces (nonce, expires_at) VALUES (?, ?)").bind(nonce, now() + NONCE_SECONDS),
  ]);
  return nonce;
}

/** True only the first time, and only while the nonce is fresh. */
export async function useNonce(db: D1Database, nonce: string): Promise<boolean> {
  const row = await db.prepare("DELETE FROM nonces WHERE nonce = ? RETURNING expires_at").bind(nonce).first<{ expires_at: number }>();
  return row !== null && row.expires_at > now();
}

/**
 * Saves the user if there's room, and says whether they're saved. Someone already saved always gets back in, and
 * [always] gets in even when the server is full. Counting and saving are one statement, so two new people signing in
 * at once can't both take the last place.
 */
export async function admitUser(db: D1Database, sub: string, always: boolean, max: number): Promise<boolean> {
  const saved = await db
    .prepare("INSERT OR IGNORE INTO users (sub, created_at) SELECT ?1, ?2 WHERE ?3 OR (SELECT COUNT(*) FROM users) < ?4 RETURNING sub")
    .bind(sub, now(), always ? 1 : 0, max)
    .first<string>("sub");
  return saved !== null || (await db.prepare("SELECT 1 AS found FROM users WHERE sub = ?").bind(sub).first()) !== null;
}

/** Saves the user if they're new. The returned token exists only on their phone: the database has its hash. */
export async function createSession(db: D1Database, sub: string): Promise<{ token: string; expiresAt: number }> {
  const token = randomToken();
  const expiresAt = now() + SESSION_SECONDS;
  await db.batch([
    db.prepare("DELETE FROM sessions WHERE expires_at <= ?").bind(now()),
    db.prepare("INSERT INTO users (sub, created_at) VALUES (?, ?) ON CONFLICT DO NOTHING").bind(sub, now()),
    db.prepare("INSERT INTO sessions (token_hash, user_sub, expires_at) VALUES (?, ?, ?)").bind(await hash(token), sub, expiresAt),
  ]);
  return { token, expiresAt };
}

/** Who the session belongs to, or null if it has ended. */
export async function sessionUser(db: D1Database, token: string): Promise<string | null> {
  return db
    .prepare("SELECT user_sub FROM sessions WHERE token_hash = ? AND expires_at > ?")
    .bind(await hash(token), now())
    .first<string>("user_sub");
}

export async function endSession(db: D1Database, token: string): Promise<void> {
  await db.prepare("DELETE FROM sessions WHERE token_hash = ?").bind(await hash(token)).run();
}

/** Deletes everything stored about the user, and signs them out everywhere. */
export async function deleteUser(db: D1Database, sub: string): Promise<void> {
  await db.batch([
    db.prepare("DELETE FROM sessions WHERE user_sub = ?").bind(sub),
    db.prepare("DELETE FROM banks WHERE user_sub = ?").bind(sub),
    db.prepare("DELETE FROM plaid_keys WHERE user_sub = ?").bind(sub),
    db.prepare("DELETE FROM botany_keys WHERE user_sub = ?").bind(sub),
    db.prepare("DELETE FROM real_links WHERE user_sub = ?").bind(sub),
    db.prepare("DELETE FROM users WHERE sub = ?").bind(sub),
  ]);
}
