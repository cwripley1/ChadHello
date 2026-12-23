import { afterAll, beforeAll, expect, test } from "vitest";
import { call, emptyDatabase, env, expectReply, signIn } from "./helpers";

const { TEST_PLAID_CLIENT_ID: clientId, TEST_PLAID_SECRET: secret } = env as unknown as Record<string, string>;

beforeAll(emptyDatabase);
afterAll(emptyDatabase);

// Uses Plaid's real test service, so it needs Sandbox keys in .dev.vars. See README.md.
test.skipIf(!clientId || !secret)("links, loads and removes a test bank with the real Plaid", { timeout: 90_000 }, async () => {
  const token = await signIn();
  await expectReply(await call("PUT", "/plaid/keys", token, { environment: "sandbox", clientId, secret }), 200, { ok: true });

  // Plaid's own shortcut for what its linking screen does on the phone.
  const link = await fetch("https://sandbox.plaid.com/sandbox/public_token/create", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ client_id: clientId, secret, institution_id: "ins_109508", initial_products: ["transactions"] }),
  });
  const { public_token: publicToken } = await link.json<{ public_token: string }>();

  const linked = await call("POST", "/plaid/banks", token, { publicToken, name: "Test bank" });
  expect(linked.status).toBe(200);
  const bank = await linked.json<{ id: string; name: string }>();
  await expectReply(await call("GET", "/plaid/banks", token), 200, { banks: [bank], unfinished: [], expired: [] });

  const loaded = await call("GET", `/plaid/banks/${bank.id}`, token);
  const data = await loaded.json<{ accounts: { balances: unknown }[]; errors: string[]; needsSignIn: boolean }>();
  expect(data.accounts.length).toBeGreaterThan(0);
  expect(data.needsSignIn).toBe(false);
  // Plaid can still be collecting a new bank's transactions.
  expect(data.errors.filter((code) => code !== "PRODUCT_NOT_READY")).toEqual([]);

  await expectReply(await call("DELETE", `/plaid/banks/${bank.id}`, token), 200, { ok: true });
  await expectReply(await call("GET", "/plaid/banks", token), 200, { banks: [], unfinished: [], expired: [] });
});
