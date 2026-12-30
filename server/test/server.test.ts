import { env, exports } from "cloudflare:workers";
import { exportJWK, generateKeyPair, SignJWT, UnsecuredJWT, type JWTPayload } from "jose";
import { afterEach, beforeAll, beforeEach, expect, test, vi } from "vitest";

// Stands in for Google: the server gets these public keys instead of the real ones.
let google: CryptoKeyPair;
let stranger: CryptoKeyPair;
let ip = 0;

beforeAll(async () => {
  google = await generateKeyPair("RS256");
  stranger = await generateKeyPair("RS256");
});

beforeEach(async () => {
  ip++; // A new address each time, so tests don't share a rate limit.
  const key = { ...(await exportJWK(google.publicKey)), kid: "google", alg: "RS256", use: "sig" };
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
    const url = input instanceof Request ? input.url : String(input);
    if (url !== "https://www.googleapis.com/oauth2/v3/certs") throw new Error(`Unexpected request to ${url}`);
    return Response.json({ keys: [key] });
  });
  await env.DB.batch(["sessions", "users", "nonces"].map((table) => env.DB.prepare(`DELETE FROM ${table}`)));
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});

function call(method: string, path: string, options: { body?: unknown; token?: string } = {}) {
  const headers: Record<string, string> = { "CF-Connecting-IP": `192.0.2.${ip}` };
  if (options.token) headers.Authorization = `Bearer ${options.token}`;
  const body = options.body === undefined ? undefined : typeof options.body === "string" ? options.body : JSON.stringify(options.body);
  return exports.default.fetch(new Request(`https://server.test${path}`, { method, headers, body }));
}

async function newNonce() {
  return (await (await call("POST", "/auth/nonce")).json<{ nonce: string }>()).nonce;
}

const seconds = () => Math.floor(Date.now() / 1000);

function claims(nonce: string, changes: JWTPayload = {}): JWTPayload {
  return { iss: "https://accounts.google.com", aud: env.GOOGLE_CLIENT_ID, sub: "allowed-1", iat: seconds(), exp: seconds() + 3600, nonce, ...changes };
}

const sign = (payload: JWTPayload, key = google.privateKey, kid = "google") =>
  new SignJWT(payload).setProtectedHeader({ alg: "RS256", kid }).sign(key);

const signIn = (idToken: string) => call("POST", "/auth/google", { body: { idToken } });

async function session(sub = "allowed-1") {
  const response = await signIn(await sign(claims(await newNonce(), { sub })));
  expect(response.status).toBe(200);
  return response.json<{ token: string; expiresAt: number }>();
}

const count = (table: string) => env.DB.prepare(`SELECT COUNT(*) AS n FROM ${table}`).first<number>("n");

async function expectRefused(response: Response, status: number, error: string, left = { users: 0, sessions: 0 }) {
  expect(response.status).toBe(status);
  expect(await response.json()).toEqual({ error });
  expect(await count("users")).toBe(left.users);
  expect(await count("sessions")).toBe(left.sessions);
}

test("health check answers", async () => {
  const response = await call("GET", "/health");
  expect(response.status).toBe(200);
  expect(await response.json()).toEqual({ ok: true });
});

test("a genuine login gets a session, and only its hash is stored", async () => {
  const { token, expiresAt } = await session();
  expect(token).toMatch(/^[\w-]{43}$/);
  expect(expiresAt).toBeGreaterThan(seconds() + 29 * 24 * 3600);
  const saved = await env.DB.prepare("SELECT * FROM sessions").first<{ token_hash: string; user_sub: string }>();
  expect(saved?.user_sub).toBe("allowed-1");
  expect(saved?.token_hash).toMatch(/^[0-9a-f]{64}$/);
  expect(JSON.stringify(saved)).not.toContain(token);
});

test("signing in twice keeps one user with two sessions", async () => {
  await session();
  await session();
  expect(await count("users")).toBe(1);
  expect(await count("sessions")).toBe(2);
});

test("refuses a token signed by someone else", async () => {
  await expectRefused(await signIn(await sign(claims(await newNonce()), stranger.privateKey)), 401, "invalid_token");
});

test("refuses a token whose contents were changed", async () => {
  const [header, , signature] = (await sign(claims(await newNonce(), { sub: "someone-else" }))).split(".");
  const forged = new TextEncoder().encode(JSON.stringify(claims(await newNonce()))).toBase64({ alphabet: "base64url", omitPadding: true });
  await expectRefused(await signIn(`${header}.${forged}.${signature}`), 401, "invalid_token");
});

test("refuses an unsigned token", async () => {
  await expectRefused(await signIn(new UnsecuredJWT(claims(await newNonce())).encode()), 401, "invalid_token");
});

test.each<[string, JWTPayload]>([
  ["expired", { iat: seconds() - 7200, exp: seconds() - 3600 }],
  ["for another app", { aud: "another-app.apps.googleusercontent.com" }],
  ["from another issuer", { iss: "https://accounts.example.com" }],
  ["without an expiry", { exp: undefined }],
  ["without an account", { sub: undefined }],
  ["without a nonce", { nonce: undefined }],
  ["with a made-up nonce", { nonce: "made-up" }],
])("refuses a token %s", async (_, changes) => {
  await expectRefused(await signIn(await sign(claims(await newNonce(), changes))), 401, "invalid_token");
});

test("refuses a token used a second time", async () => {
  const idToken = await sign(claims(await newNonce()));
  expect((await signIn(idToken)).status).toBe(200);
  expect((await signIn(idToken)).status).toBe(401);
  expect(await count("sessions")).toBe(1);
});

test("only one of two simultaneous uses of a token works", async () => {
  const idToken = await sign(claims(await newNonce()));
  const statuses = (await Promise.all([signIn(idToken), signIn(idToken)])).map((response) => response.status);
  expect(statuses.sort()).toEqual([200, 401]);
});

test("refuses a nonce that is too old", async () => {
  const idToken = await sign(claims(await newNonce()));
  await env.DB.prepare("UPDATE nonces SET expires_at = ?").bind(seconds() - 1).run();
  await expectRefused(await signIn(idToken), 401, "invalid_token");
});

const subs = async () => (await env.DB.prepare("SELECT sub FROM users ORDER BY sub").all<{ sub: string }>()).results.map((row) => row.sub);
const signInAs = async (sub: string) => signIn(await sign(claims(await newNonce(), { sub })));
const fill = (count: number) =>
  env.DB.batch(Array.from({ length: count }, (_, i) => env.DB.prepare("INSERT INTO users (sub, created_at) VALUES (?, 0)").bind(`friend-${i + 1}`)));

test("any genuine account gets in while there's room", async () => {
  for (const sub of ["not-on-the-list", "friend-a"]) expect((await signInAs(sub)).status).toBe(200);
  expect(await subs()).toEqual(["friend-a", "not-on-the-list"]);
});

test("refuses a new account once 5 are saved, and doesn't save it", async () => {
  await fill(5);
  await expectRefused(await signInAs("number-6"), 403, "server_full", { users: 5, sessions: 0 });
  expect(await subs()).not.toContain("number-6");
});

test("an account already saved gets back in when the server is full", async () => {
  await fill(5);
  expect((await signInAs("friend-3")).status).toBe(200);
});

test("an account in ALLOWED_SUBS gets in even when the server is full", async () => {
  await fill(5);
  await session("allowed-2");
  expect(await subs()).toContain("allowed-2");
});

test("two new accounts signing in at once can't both take the last place", async () => {
  await fill(4);
  const tokens = await Promise.all(["late-a", "late-b"].map(async (sub) => sign(claims(await newNonce(), { sub }))));
  const statuses = (await Promise.all(tokens.map((token) => signIn(token)))).map((response) => response.status);
  expect(statuses.sort()).toEqual([200, 403]);
  expect(await count("users")).toBe(5);
});

test("deleting an account frees its place", async () => {
  await fill(4);
  const mine = await session("friend-5");
  await expectRefused(await signInAs("waiting"), 403, "server_full", { users: 5, sessions: 1 });
  expect((await call("DELETE", "/me", { token: mine.token })).status).toBe(200);
  expect((await signInAs("waiting")).status).toBe(200);
});

test("deleting someone's row in the database ends their sessions at once", async () => {
  const theirs = await session("friend-x");
  await env.DB.prepare("DELETE FROM users WHERE sub = 'friend-x'").run();
  expect(await count("sessions")).toBe(0);
  expect((await call("DELETE", "/me", { token: theirs.token })).status).toBe(401);
});

test.each([["not JSON", "hello"], ["null", "null"], ["no token", {}], ["a number", { idToken: 5 }], ["too long", { idToken: "x".repeat(20_000) }]])(
  "refuses a request that is %s",
  async (_, body) => expectRefused(await call("POST", "/auth/google", { body }), 400, "bad_request"),
);

test("refuses text that isn't a token", async () => {
  await expectRefused(await signIn("hello"), 401, "invalid_token");
});

test("signing out ends only that session", async () => {
  const first = await session();
  const second = await session();
  expect((await call("POST", "/auth/sign-out", { token: first.token })).status).toBe(200);
  expect((await call("DELETE", "/me", { token: first.token })).status).toBe(401);
  expect((await call("DELETE", "/me", { token: second.token })).status).toBe(200);
});

test("deleting my data removes me and all my sessions, and nobody else", async () => {
  const mine = await session("allowed-1");
  const alsoMine = await session("allowed-1");
  await session("allowed-2");
  expect((await call("DELETE", "/me", { token: mine.token })).status).toBe(200);
  expect((await env.DB.prepare("SELECT sub FROM users").all()).results).toEqual([{ sub: "allowed-2" }]);
  expect(await count("sessions")).toBe(1);
  expect((await call("DELETE", "/me", { token: alsoMine.token })).status).toBe(401);
});

test("an expired session no longer works", async () => {
  const { token } = await session();
  await env.DB.prepare("UPDATE sessions SET expires_at = ?").bind(seconds() - 1).run();
  expect((await call("DELETE", "/me", { token })).status).toBe(401);
  expect(await count("users")).toBe(1);
});

test("deleting needs a session", async () => {
  expect((await call("DELETE", "/me")).status).toBe(401);
  expect((await call("DELETE", "/me", { token: "x".repeat(43) })).status).toBe(401);
});

test("limits sign-in attempts from one address", async () => {
  const statuses = [];
  for (let i = 0; i < 25; i++) statuses.push((await call("POST", "/auth/nonce")).status);
  expect(statuses[0]).toBe(200);
  expect(statuses.at(-1)).toBe(429);
});

test("anything else is not found", async () => {
  expect((await call("GET", "/")).status).toBe(404);
  expect((await call("GET", "/auth/google")).status).toBe(404);
});

test("there's nothing under /plaid/ any more, even for someone signed in", async () => {
  const { token } = await session();
  for (const [method, path] of [
    ["GET", "/plaid/keys"],
    ["PUT", "/plaid/keys"],
    ["POST", "/plaid/link-token"],
    ["GET", "/plaid/banks"],
    ["POST", "/plaid/banks"],
    ["POST", "/plaid/banks/import"],
    ["GET", "/plaid/real-links"],
    ["DELETE", "/plaid/banks/11111111-2222-4333-8444-555555555555"],
  ] as const) {
    const response = await call(method, path, { token, body: method === "GET" ? undefined : {} });
    expect(response.status, `${method} ${path}`).toBe(404);
    expect(await response.json()).toEqual({ error: "not_found" });
  }
});

test("the database has no finance tables, and keeps the rest", async () => {
  const { results } = await env.DB.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").all<{ name: string }>();
  const tables = results.map((table) => table.name).filter((name) => !/^(sqlite_|_cf_|d1_)/.test(name));
  expect(tables.sort()).toEqual(["botany_keys", "nonces", "sessions", "users"]);
});
