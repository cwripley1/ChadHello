import { createExecutionContext, waitOnExecutionContext } from "cloudflare:test";
import { env as testEnv } from "cloudflare:workers";
import { expect } from "vitest";
import type { ServerEnv } from "../src/env";
import server from "../src/index";
import { createSession } from "../src/sessions";

export const env = testEnv as ServerEnv;

export const signIn = async (sub = "allowed-1") => (await createSession(env.DB, sub)).token;

/** Sends a request straight to the server, optionally with different secrets. */
export async function call(method: string, path: string, token: string | null, body?: unknown, changes: Partial<ServerEnv> = {}) {
  const headers: Record<string, string> = token ? { Authorization: `Bearer ${token}` } : {};
  const request = new Request(`https://server.test${path}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  const ctx = createExecutionContext();
  const response = await server.fetch(request as Parameters<typeof server.fetch>[0], { ...env, ...changes }, ctx);
  await waitOnExecutionContext(ctx);
  return response;
}

export async function expectReply(response: Response, status: number, body: unknown) {
  expect(await response.json()).toEqual(body);
  expect(response.status).toBe(status);
}

export const emptyDatabase = () =>
  env.DB.batch(["banks", "botany_keys", "plaid_keys", "real_links", "sessions", "users"].map((table) => env.DB.prepare(`DELETE FROM ${table}`)));
