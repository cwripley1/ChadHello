import { decrypt, encrypt } from "./encryption";
import type { ServerEnv } from "./env";

/** Real banks stay on the phone for now, so nothing accepts "production" yet. */
export type PlaidEnvironment = "sandbox";

export type PlaidKeys = { clientId: string; secret: string };

const HOSTS: Record<PlaidEnvironment, string> = { sandbox: "https://sandbox.plaid.com" };

/** Plaid said no. [code] is its error code. Never contains a key or token. */
export class PlaidError extends Error {
  constructor(readonly code: string) {
    super(code);
    this.name = "PlaidError";
  }
}

export const looksLikePlaidKey = (key: unknown): key is string => typeof key === "string" && /^[A-Za-z0-9]{20,64}$/.test(key);

/** Throws [PlaidError] if Plaid doesn't accept the keys. */
export async function checkKeys(keys: PlaidKeys, environment: PlaidEnvironment): Promise<void> {
  await post(keys, environment, "/institutions/get", { count: 1, offset: 0, country_codes: ["US"] });
}

async function post(keys: PlaidKeys, environment: PlaidEnvironment, path: string, body: unknown): Promise<unknown> {
  const response = await fetch(HOSTS[environment] + path, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "Plaid-Version": "2020-09-14",
      "PLAID-CLIENT-ID": keys.clientId,
      "PLAID-SECRET": keys.secret,
    },
    body: JSON.stringify(body),
    redirect: "manual", // Never pass the keys along to another address.
    signal: AbortSignal.timeout(20_000),
  });
  const reply = await response.json<{ error_code?: unknown } | null>().catch(() => null);
  if (response.status === 200 && reply) return reply;
  const code = reply?.error_code;
  // Only something shaped like a code, so nothing private can end up in a log.
  throw new PlaidError(typeof code === "string" && /^[A-Z_]{1,60}$/.test(code) ? code : `HTTP_${response.status}`);
}

const context = (sub: string, environment: PlaidEnvironment) => ["plaid_keys", sub, environment];

export async function savePlaidKeys(env: ServerEnv, sub: string, environment: PlaidEnvironment, keys: PlaidKeys): Promise<void> {
  const saved = await encrypt(env.TOKEN_KEYS, context(sub, environment), JSON.stringify(keys));
  await env.DB
    .prepare("INSERT INTO plaid_keys (user_sub, environment, keys) VALUES (?, ?, ?) ON CONFLICT DO UPDATE SET keys = excluded.keys")
    .bind(sub, environment, saved)
    .run();
}

/** For calling Plaid only. Never send these to the phone. Null if none are saved. */
export async function loadPlaidKeys(env: ServerEnv, sub: string, environment: PlaidEnvironment): Promise<PlaidKeys | null> {
  const saved = await env.DB
    .prepare("SELECT keys FROM plaid_keys WHERE user_sub = ? AND environment = ?")
    .bind(sub, environment)
    .first<string>("keys");
  return saved === null ? null : (JSON.parse(await decrypt(env.TOKEN_KEYS, context(sub, environment), saved)) as PlaidKeys);
}
