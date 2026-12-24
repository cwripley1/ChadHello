import { decrypt, encrypt } from "./encryption";
import type { ServerEnv } from "./env";

/** Sandbox is Plaid's test service with fake banks. Production is real banks. */
export type PlaidEnvironment = "sandbox" | "production";

export const ENVIRONMENTS: readonly PlaidEnvironment[] = ["sandbox", "production"];

export const isPlaidEnvironment = (value: unknown): value is PlaidEnvironment => ENVIRONMENTS.includes(value as PlaidEnvironment);

export type PlaidKeys = { clientId: string; secret: string };

const HOSTS: Record<PlaidEnvironment, string> = { sandbox: "https://sandbox.plaid.com", production: "https://production.plaid.com" };

/** Plaid said no. [code] is its error code. Never contains a key or token. */
export class PlaidError extends Error {
  constructor(readonly code: string) {
    super(code);
    this.name = "PlaidError";
  }
}

export const looksLikePlaidKey = (key: unknown): key is string => typeof key === "string" && /^[A-Za-z0-9]{20,64}$/.test(key);

export type LinkKind = "bank" | "brokerage";

/** The bank must support the first. Plaid adds the second where it can, so one link covers both. */
const PRODUCTS: Record<LinkKind, [string, string]> = { bank: ["transactions", "investments"], brokerage: ["investments", "transactions"] };

/** How far back the transaction list goes. */
const TRANSACTION_DAYS = 30;

type Reply = Record<string, unknown>;

/** Calls Plaid with one person's keys. Every call throws [PlaidError] if Plaid says no. */
export class PlaidClient {
  constructor(private readonly keys: PlaidKeys, private readonly environment: PlaidEnvironment) {}

  async checkKeys(): Promise<void> {
    await this.post("/institutions/get", { count: 1, offset: 0, country_codes: ["US"] });
  }

  /** A one-time token that opens Plaid's linking screen on the phone. */
  linkToken(user: string, packageName: string, kind: LinkKind): Promise<string> {
    const [product, extra] = PRODUCTS[kind];
    return this.createLinkToken(user, packageName, {
      products: [product],
      required_if_supported_products: [extra],
      // The most Plaid allows. It can't be raised later.
      transactions: { days_requested: 730 },
    });
  }

  /** The same, for signing in again at a linked bank, which doesn't use up another link. Plaid doesn't allow products here. */
  signInToken(user: string, packageName: string, accessToken: string): Promise<string> {
    return this.createLinkToken(user, packageName, { access_token: accessToken });
  }

  private async createLinkToken(user: string, packageName: string, options: Reply): Promise<string> {
    const reply = await this.post("/link/token/create", {
      client_name: "ChadHello",
      language: "en",
      country_codes: ["US"],
      user: { client_user_id: user },
      android_package_name: packageName,
      ...options,
    });
    return text(reply.link_token);
  }

  /** Trades a finished link for the token that reads the bank. */
  async exchange(publicToken: string): Promise<{ itemId: string; accessToken: string }> {
    const reply = await this.post("/item/public_token/exchange", { public_token: publicToken });
    return { itemId: text(reply.item_id), accessToken: text(reply.access_token) };
  }

  /** Checks that a bank's token still works, and says which bank it reads. */
  async item(accessToken: string): Promise<string> {
    const reply = await this.post("/item/get", { access_token: accessToken });
    const item = reply.item as Reply | undefined;
    return text(item?.item_id);
  }

  accounts(accessToken: string): Promise<Reply> {
    return this.post("/accounts/get", { access_token: accessToken });
  }

  transactions(accessToken: string): Promise<Reply> {
    const day = (daysAgo: number) => new Date(Date.now() - daysAgo * 86_400_000).toISOString().slice(0, 10);
    return this.post("/transactions/get", {
      access_token: accessToken,
      start_date: day(TRANSACTION_DAYS),
      end_date: day(0),
      options: { count: 500, offset: 0 },
    });
  }

  holdings(accessToken: string): Promise<Reply> {
    return this.post("/investments/holdings/get", { access_token: accessToken });
  }

  async remove(accessToken: string): Promise<void> {
    await this.post("/item/remove", { access_token: accessToken });
  }

  private async post(path: string, body: Reply): Promise<Reply> {
    const response = await fetch(HOSTS[this.environment] + path, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "Plaid-Version": "2020-09-14",
        "PLAID-CLIENT-ID": this.keys.clientId,
        "PLAID-SECRET": this.keys.secret,
      },
      body: JSON.stringify(body),
      redirect: "manual", // Never pass the keys along to another address.
      signal: AbortSignal.timeout(20_000),
    });
    const reply = await response.json<Reply | null>().catch(() => null);
    if (response.status === 200 && reply) return reply;
    const code = reply?.error_code;
    // Only something shaped like a code, so nothing private can end up in a log.
    throw new PlaidError(typeof code === "string" && /^[A-Z_]{1,60}$/.test(code) ? code : `HTTP_${response.status}`);
  }
}

function text(value: unknown): string {
  if (typeof value !== "string" || !value) throw new PlaidError("UNEXPECTED_REPLY");
  return value;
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
