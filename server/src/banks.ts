import { decrypt, encrypt } from "./encryption";
import type { ServerEnv } from "./env";
import { Refusal } from "./http";
import { loadPlaidKeys, PlaidClient, PlaidError, type PlaidEnvironment } from "./plaid";
import { hash, now } from "./sessions";

/** How long to keep trying a link. Plaid allows 30 minutes, and the rest is a margin. */
const LINK_SECONDS = 35 * 60;

/** Errors that mean the bank simply doesn't have that kind of data. */
const NOT_OFFERED = ["PRODUCTS_NOT_SUPPORTED", "NO_INVESTMENT_ACCOUNTS", "ADDITIONAL_CONSENT_REQUIRED"];

type Row = { id: string; environment: PlaidEnvironment; status: "pending" | "linked"; data: string; created_at: number };
type Pending = { name: string; publicToken: string };
type Linked = { name: string; itemId: string; accessToken: string };

/** What the phone may know about a bank. */
export type Bank = { id: string; name: string; environment: PlaidEnvironment };

const context = (sub: string, id: string) => ["banks", sub, id];

const open = async <T>(env: ServerEnv, sub: string, row: Row) =>
  JSON.parse(await decrypt(env.TOKEN_KEYS, context(sub, row.id), row.data)) as T;

export async function plaidClient(env: ServerEnv, sub: string, environment: PlaidEnvironment): Promise<PlaidClient> {
  const keys = await loadPlaidKeys(env, sub, environment);
  if (!keys) throw new Refusal(409, "no_keys");
  return new PlaidClient(keys, environment);
}

/** Turns a finished link into a bank. Safe to repeat with the same link. */
export async function finishLink(env: ServerEnv, sub: string, environment: PlaidEnvironment, link: Pending): Promise<Bank> {
  const id = crypto.randomUUID();
  const linkHash = await hash(link.publicToken);
  // The link is already used up by now, so save it before anything else can fail.
  const save = env.DB
    .prepare("INSERT INTO banks (id, user_sub, environment, status, link_hash, data, created_at) VALUES (?, ?, ?, 'pending', ?, ?, ?) ON CONFLICT DO NOTHING")
    .bind(id, sub, environment, linkHash, await encrypt(env.TOKEN_KEYS, context(sub, id), JSON.stringify(link)), now());
  // A real link is counted in the same step as it's saved, and only the first time it's sent.
  await env.DB.batch(environment === "production" ? [save, countNewLink(env, sub)] : [save]);
  const read = () => env.DB.prepare("SELECT * FROM banks WHERE user_sub = ? AND link_hash = ?").bind(sub, linkHash).first<Row>();

  const row = await read();
  if (!row) throw new Refusal(404, "no_such_bank"); // Deleted in the meantime.
  if (row.status === "pending") {
    try {
      await exchange(env, sub, row);
    } catch (e) {
      // Another request may have finished the same link first.
      if ((await read())?.status !== "linked") throw e;
    }
  }
  return { id: row.id, name: link.name, environment: row.environment };
}

/** Adds one to the real links used, but only if the statement just before it saved a new bank. */
const countNewLink = (env: ServerEnv, sub: string) =>
  env.DB
    .prepare("INSERT INTO real_links (user_sub, used) SELECT ?, 1 WHERE changes() = 1 ON CONFLICT DO UPDATE SET used = used + 1")
    .bind(sub);

/** How many real links this person has used, as far as the server knows. */
export async function realLinksUsed(env: ServerEnv, sub: string): Promise<number> {
  return (await env.DB.prepare("SELECT used FROM real_links WHERE user_sub = ?").bind(sub).first<number>("used")) ?? 0;
}

/** Records links the phone used before the server held its banks. Never lowers the count. */
export async function addPhoneLinks(env: ServerEnv, sub: string, used: number): Promise<number> {
  await env.DB
    .prepare("INSERT INTO real_links (user_sub, used) VALUES (?, ?) ON CONFLICT DO UPDATE SET used = MAX(used, excluded.used)")
    .bind(sub, used)
    .run();
  return realLinksUsed(env, sub);
}

/**
 * Takes over a bank whose token the phone already has, so it doesn't need linking again.
 * Checks the token with Plaid first. Safe to repeat: the same bank is saved once, by Plaid's ID for it.
 */
export async function importBank(env: ServerEnv, sub: string, environment: PlaidEnvironment, bank: { accessToken: string; name: string }): Promise<Bank> {
  const itemId = await (await plaidClient(env, sub, environment)).item(bank.accessToken);
  // Hashed apart from link hashes, so the two can't collide.
  const linkHash = await hash(`item:${itemId}`);
  const id = crypto.randomUUID();
  const linked: Linked = { name: bank.name, itemId, accessToken: bank.accessToken };
  await env.DB
    .prepare("INSERT INTO banks (id, user_sub, environment, status, link_hash, data, created_at) VALUES (?, ?, ?, 'linked', ?, ?, ?) ON CONFLICT DO NOTHING")
    .bind(id, sub, environment, linkHash, await encrypt(env.TOKEN_KEYS, context(sub, id), JSON.stringify(linked)), now())
    .run();
  const row = await env.DB.prepare("SELECT * FROM banks WHERE user_sub = ? AND link_hash = ?").bind(sub, linkHash).first<Row>();
  if (!row) throw new Refusal(404, "no_such_bank"); // Deleted in the meantime.
  const { name } = await open<Linked>(env, sub, row);
  return { id: row.id, name, environment: row.environment };
}

async function exchange(env: ServerEnv, sub: string, row: Row): Promise<void> {
  const { name, publicToken } = await open<Pending>(env, sub, row);
  const item = await (await plaidClient(env, sub, row.environment)).exchange(publicToken);
  const linked: Linked = { name, ...item };
  const save = env.DB
    .prepare("UPDATE banks SET status = 'linked', data = ? WHERE id = ? AND user_sub = ?")
    .bind(await encrypt(env.TOKEN_KEYS, context(sub, row.id), JSON.stringify(linked)), row.id, sub);
  // Plaid gives this token only once, so don't lose it to a brief database problem.
  for (let tries = 3; ; tries--) {
    try {
      await save.run();
      return;
    } catch (e) {
      if (tries === 1) throw e;
      await scheduler.wait(200);
    }
  }
}

/** Every bank, after trying again to finish any link that was cut short. */
export async function listBanks(env: ServerEnv, sub: string): Promise<{ banks: Bank[]; unfinished: string[]; expired: string[] }> {
  const { results } = await env.DB.prepare("SELECT * FROM banks WHERE user_sub = ? ORDER BY created_at, id").bind(sub).all<Row>();
  const list = { banks: [] as Bank[], unfinished: [] as string[], expired: [] as string[] };
  const states = await Promise.all(results.map((row) => (row.status === "linked" ? "banks" : retryLink(env, sub, row))));
  for (const [index, row] of results.entries()) {
    const { name } = await open<{ name: string }>(env, sub, row);
    const state = states[index]!;
    if (state === "banks") list.banks.push({ id: row.id, name, environment: row.environment });
    else list[state].push(name);
  }
  return list;
}

async function retryLink(env: ServerEnv, sub: string, row: Row): Promise<"banks" | "unfinished" | "expired"> {
  try {
    await exchange(env, sub, row);
    return "banks";
  } catch (e) {
    console.warn("Link not finished:", e instanceof PlaidError ? e.code : e instanceof Error ? e.name : "unknown");
    // Until it's too old to work, another request could still be finishing it.
    if (!(e instanceof PlaidError && e.code === "INVALID_PUBLIC_TOKEN" && row.created_at < now() - LINK_SECONDS)) return "unfinished";
    await env.DB.prepare("DELETE FROM banks WHERE id = ? AND status = 'pending'").bind(row.id).run();
    return "expired";
  }
}

async function linkedBank(env: ServerEnv, sub: string, id: string): Promise<{ plaid: PlaidClient; accessToken: string }> {
  const row = await env.DB.prepare("SELECT * FROM banks WHERE id = ? AND user_sub = ? AND status = 'linked'").bind(id, sub).first<Row>();
  if (!row) throw new Refusal(404, "no_such_bank");
  const { accessToken } = await open<Linked>(env, sub, row);
  return { plaid: await plaidClient(env, sub, row.environment), accessToken };
}

export async function signInAgain(env: ServerEnv, sub: string, id: string, packageName: string): Promise<string> {
  const { plaid, accessToken } = await linkedBank(env, sub, id);
  return plaid.signInToken(await plaidUser(sub), packageName, accessToken);
}

/** What Plaid knows a person by. It asks for something that doesn't identify them. */
export const plaidUser = (sub: string) => hash(`plaid:${sub}`);

/** A bank's accounts, recent transactions and holdings, as Plaid sends them. Never saved here. */
export async function loadBank(env: ServerEnv, sub: string, id: string) {
  const { plaid, accessToken } = await linkedBank(env, sub, id);
  const errors = new Set<string>();

  // One part failing shouldn't hide the others.
  const part = async (request: Promise<Record<string, unknown>>) => {
    try {
      return await request;
    } catch (e) {
      const code = e instanceof PlaidError ? e.code : "UNREACHABLE";
      if (!NOT_OFFERED.includes(code)) errors.add(code);
      return {};
    }
  };
  const [accounts, transactions, investments] = await Promise.all([
    part(plaid.accounts(accessToken)),
    part(plaid.transactions(accessToken)),
    part(plaid.holdings(accessToken)),
  ]);
  const needsSignIn = errors.delete("ITEM_LOGIN_REQUIRED");
  // Only these lists, so nothing else Plaid sends is passed on.
  const list = (value: unknown) => (Array.isArray(value) ? value : []);
  return {
    accounts: list(accounts.accounts),
    transactions: list(transactions.transactions),
    holdings: list(investments.holdings),
    securities: list(investments.securities),
    errors: [...errors],
    needsSignIn,
  };
}

/** Ends Plaid's access to the bank, then forgets it. Keeps it if Plaid couldn't be told. */
export async function removeBank(env: ServerEnv, sub: string, id: string): Promise<void> {
  const { plaid, accessToken } = await linkedBank(env, sub, id);
  try {
    await plaid.remove(accessToken);
  } catch (e) {
    // Already gone at Plaid, so only our copy is left to remove.
    if (!(e instanceof PlaidError && (e.code === "ITEM_NOT_FOUND" || e.code === "INVALID_ACCESS_TOKEN"))) throw e;
  }
  await env.DB.prepare("DELETE FROM banks WHERE id = ? AND user_sub = ?").bind(id, sub).run();
}
