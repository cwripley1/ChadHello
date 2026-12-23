import { env as testEnv } from "cloudflare:workers";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { decrypt, encrypt } from "../src/encryption";
import type { ServerEnv } from "../src/env";
import server from "../src/index";
import { loadPlaidKeys } from "../src/plaid";
import { createSession } from "../src/sessions";

const env = testEnv as ServerEnv;
const newKey = () => crypto.getRandomValues(new Uint8Array(32)).toBase64();

const clientId = "c1ient".repeat(4);
const secret = "s3cret".repeat(5);
const keys = { environment: "sandbox", clientId, secret };

let plaid: (request: Request) => Response | Promise<Response>;
let plaidCalls: Request[];
let logs: unknown[][];

beforeEach(async () => {
  plaid = () => Response.json({ institutions: [] });
  plaidCalls = [];
  logs = [];
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const request = new Request(input as RequestInfo, init as RequestInit);
    plaidCalls.push(request);
    return plaid(request);
  });
  for (const level of ["log", "warn", "error"] as const) vi.spyOn(console, level).mockImplementation((...line) => void logs.push(line));
  await env.DB.batch(["plaid_keys", "sessions", "users"].map((table) => env.DB.prepare(`DELETE FROM ${table}`)));
});

afterEach(() => {
  // Whatever a test did, no key may reach a log.
  expect(JSON.stringify(logs)).not.toContain(secret);
  expect(JSON.stringify(logs)).not.toContain(clientId);
  vi.restoreAllMocks();
});

const signIn = async (sub = "allowed-1") => (await createSession(env.DB, sub)).token;

function call(method: string, path: string, token: string | null, body?: unknown, changes: Partial<ServerEnv> = {}) {
  const headers: Record<string, string> = token ? { Authorization: `Bearer ${token}` } : {};
  const request = new Request(`https://server.test${path}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  return server.fetch(request as Parameters<typeof server.fetch>[0], { ...env, ...changes });
}

const put = (token: string | null, body: unknown = keys, changes?: Partial<ServerEnv>) => call("PUT", "/plaid/keys", token, body, changes);
const get = (token: string | null, changes?: Partial<ServerEnv>) => call("GET", "/plaid/keys", token, undefined, changes);
const rows = async () => (await env.DB.prepare("SELECT * FROM plaid_keys").all<{ user_sub: string; environment: string; keys: string }>()).results;

async function expectReply(response: Response, status: number, body: unknown) {
  expect(await response.json()).toEqual(body);
  expect(response.status).toBe(status);
}

test("saves keys Plaid accepts, unreadable in the database", async () => {
  const token = await signIn();
  await expectReply(await get(token), 200, { sandbox: false });
  await expectReply(await put(token), 200, { ok: true });
  await expectReply(await get(token), 200, { sandbox: true });

  expect(plaidCalls.map((request) => request.url)).toEqual(["https://sandbox.plaid.com/institutions/get"]);
  expect(plaidCalls[0]!.headers.get("PLAID-CLIENT-ID")).toBe(clientId);
  expect(plaidCalls[0]!.headers.get("PLAID-SECRET")).toBe(secret);
  expect(plaidCalls[0]!.redirect).toBe("manual");

  const [row] = await rows();
  expect(row).toMatchObject({ user_sub: "allowed-1", environment: "sandbox", keys: expect.stringMatching(/^1\.[\w-]+$/) });
  expect(JSON.stringify(row)).not.toContain(secret);
  expect(JSON.stringify(row)).not.toContain(clientId);
  expect(await loadPlaidKeys(env, "allowed-1", "sandbox")).toEqual({ clientId, secret });
});

test("saving again replaces the keys", async () => {
  const token = await signIn();
  await put(token);
  await put(token, { ...keys, secret: "n3w".repeat(10) });
  expect(await rows()).toHaveLength(1);
  expect((await loadPlaidKeys(env, "allowed-1", "sandbox"))?.secret).toBe("n3w".repeat(10));
});

test("needs a session", async () => {
  for (const token of [null, "x".repeat(43)]) {
    await expectReply(await put(token), 401, { error: "signed_out" });
    await expectReply(await get(token), 401, { error: "signed_out" });
  }
  expect(plaidCalls).toHaveLength(0);
});

test("someone taken off the allowed list is locked out at once, but can still delete their data", async () => {
  const token = await signIn();
  await put(token);
  const changes = { ALLOWED_SUBS: "allowed-2" };
  await expectReply(await get(token, changes), 401, { error: "signed_out" });
  await expectReply(await put(token, keys, changes), 401, { error: "signed_out" });
  await expectReply(await call("DELETE", "/me", token, undefined, changes), 200, { ok: true });
  expect(await rows()).toHaveLength(0);
});

test.each<[string, unknown]>([
  ["real-bank keys", { ...keys, environment: "production" }],
  ["an unknown environment", { ...keys, environment: "toString" }],
  ["a missing secret", { ...keys, secret: undefined }],
  ["a Plaid token instead of a key", { ...keys, secret: "access-sandbox-1234567890" }],
  ["a line break in a key", { ...keys, secret: `${secret}\n` }],
  ["a number", { ...keys, clientId: 5 }],
  ["nothing", null],
  ["a list", []],
])("refuses %s without asking Plaid", async (_, body) => {
  await expectReply(await put(await signIn(), body), 400, { error: "bad_request" });
  expect(plaidCalls).toHaveLength(0);
  expect(await rows()).toHaveLength(0);
});

test("a refused or failed check changes nothing", async () => {
  const token = await signIn();
  await put(token);
  const before = await rows();
  const other = { ...keys, secret: "0ther".repeat(5) };

  plaid = () => Response.json({ error_code: "INVALID_API_KEYS", error_message: secret }, { status: 400 });
  await expectReply(await put(token, other), 400, { error: "invalid_keys" });
  plaid = () => Response.json({ error_code: `Bad ${secret}` }, { status: 500 });
  await expectReply(await put(token, other), 502, { error: "plaid_error" });
  plaid = () => new Response("<html>", { status: 200 });
  await expectReply(await put(token, other), 502, { error: "plaid_error" });
  plaid = () => new Response(null, { status: 302, headers: { Location: "https://example.com" } });
  await expectReply(await put(token, other), 502, { error: "plaid_error" });
  plaid = () => { throw new TypeError(`Network trouble with ${secret}`); };
  await expectReply(await put(token, other), 503, { error: "try_again" });

  expect(await rows()).toEqual(before);
});

test("saves nothing without a good encryption key", async () => {
  const token = await signIn();
  for (const TOKEN_KEYS of [undefined, "", "1:short", newKey(), `1:${newKey()},1:${newKey()}`, `0:${newKey()}`, `1:${newKey()},`]) {
    await expectReply(await put(token, keys, { TOKEN_KEYS }), 503, { error: "try_again" });
  }
  expect(await rows()).toHaveLength(0);
  expect(JSON.stringify(logs)).toContain("TokenKeysMissing");
  expect(JSON.stringify(logs)).toContain("TokenKeysInvalid");
});

test("keys copied to someone else's row are useless", async () => {
  await put(await signIn("allowed-1"));
  const thief = await signIn("allowed-2");
  await expectReply(await get(thief), 200, { sandbox: false });
  await env.DB.prepare("INSERT INTO plaid_keys SELECT 'allowed-2', environment, keys FROM plaid_keys").run();
  await expectReply(await get(thief), 503, { error: "try_again" });
  await expect(loadPlaidKeys(env, "allowed-2", "sandbox")).rejects.toThrow("DecryptionFailed");
});

test("deleting my data deletes my keys, and nobody else's", async () => {
  const mine = await signIn("allowed-1");
  await put(mine);
  await put(await signIn("allowed-2"));
  await expectReply(await call("DELETE", "/me", mine), 200, { ok: true });
  expect((await rows()).map((row) => row.user_sub)).toEqual(["allowed-2"]);
});

test("encrypting the same text twice looks different", async () => {
  const tokenKeys = `1:${newKey()}`;
  expect(await encrypt(tokenKeys, ["a"], "same")).not.toBe(await encrypt(tokenKeys, ["a"], "same"));
});

test("any change to a saved value is noticed", async () => {
  const tokenKeys = `1:${newKey()}`;
  const saved = await encrypt(tokenKeys, ["a", "b"], "héllo");
  expect(await decrypt(tokenKeys, ["a", "b"], saved)).toBe("héllo");
  const at = (index: number) => saved.slice(0, index) + (saved[index] === "A" ? "B" : "A") + saved.slice(index + 1);
  for (const changed of [at(2), at(20), at(saved.length - 3), saved.slice(0, 12), "", "1.", "hello"]) {
    await expect(decrypt(tokenKeys, ["a", "b"], changed), changed).rejects.toThrow("DecryptionFailed");
  }
  for (const context of [["a"], ["b", "a"], ["ab"], ["a", "b", ""]]) {
    await expect(decrypt(tokenKeys, context, saved)).rejects.toThrow("DecryptionFailed");
  }
  await expect(decrypt(`1:${newKey()}`, ["a", "b"], saved)).rejects.toThrow("DecryptionFailed");
});

test("a new key takes over while the old one still reads old values", async () => {
  const first = `1:${newKey()}`;
  const second = `2:${newKey()}`;
  const old = await encrypt(first, ["a"], "old");
  const both = `${second}, ${first}`;
  expect(await decrypt(both, ["a"], old)).toBe("old");
  const fresh = await encrypt(both, ["a"], "new");
  expect(fresh).toMatch(/^2\./);
  expect(await decrypt(second, ["a"], fresh)).toBe("new");
  await expect(decrypt(second, ["a"], old)).rejects.toThrow("TokenKeyRetired");
});
