import type { ServerEnv } from "./env";
import { verifyGoogleToken } from "./google";
import { checkKeys, loadPlaidKeys, looksLikePlaidKey, PlaidError, savePlaidKeys } from "./plaid";
import { createNonce, createSession, deleteUser, endSession, sessionUser, useNonce } from "./sessions";

const MAX_BODY = 10_000;

const reply = (body: unknown, status = 200) => Response.json(body, { status, headers: { "Cache-Control": "no-store" } });
const refuse = (status: number, error: string) => reply({ error }, status);

export default {
  async fetch(request, env): Promise<Response> {
    try {
      return await route(request, env);
    } catch (e) {
      // The kind of error only, because a message could hold a token.
      console.error("Request failed:", e instanceof Error ? e.name : "unknown");
      return refuse(503, "try_again");
    }
  },
} satisfies ExportedHandler<ServerEnv>;

async function route(request: Request, env: ServerEnv): Promise<Response> {
  switch (`${request.method} ${new URL(request.url).pathname}`) {
    case "GET /health":
      // Also proves the database answers and has its tables.
      await env.DB.prepare("SELECT 1 FROM users LIMIT 1").first();
      return reply({ ok: true });

    case "POST /auth/nonce":
      if (await tooMany(request, env)) return refuse(429, "too_many_tries");
      return reply({ nonce: await createNonce(env.DB) });

    case "POST /auth/google":
      if (await tooMany(request, env)) return refuse(429, "too_many_tries");
      return signIn(request, env);

    case "POST /auth/sign-out": {
      const token = bearer(request);
      if (token) await endSession(env.DB, token);
      return reply({ ok: true }); // The same answer either way, since the session is over.
    }

    case "DELETE /me": {
      const token = bearer(request);
      const sub = token && (await sessionUser(env.DB, token));
      if (!sub) return refuse(401, "signed_out");
      await deleteUser(env.DB, sub);
      return reply({ ok: true });
    }

    case "GET /plaid/keys": {
      const sub = await allowedUser(request, env);
      if (!sub) return refuse(401, "signed_out");
      // Decrypts them to be sure they still work, but only says that they're there.
      return reply({ sandbox: (await loadPlaidKeys(env, sub, "sandbox")) !== null });
    }

    case "PUT /plaid/keys": {
      const sub = await allowedUser(request, env);
      if (!sub) return refuse(401, "signed_out");
      return setPlaidKeys(request, env, sub);
    }

    default:
      return refuse(404, "not_found");
  }
}

async function signIn(request: Request, env: ServerEnv): Promise<Response> {
  const idToken = await readIdToken(request);
  if (!idToken) return refuse(400, "bad_request");
  const account = await verifyGoogleToken(idToken, env.GOOGLE_CLIENT_ID);
  if (!account || !(await useNonce(env.DB, account.nonce))) return refuse(401, "invalid_token");
  if (!allowed(account.sub, env)) return refuse(403, "not_allowed");
  return reply(await createSession(env.DB, account.sub));
}

function allowed(sub: string, env: ServerEnv): boolean {
  return (env.ALLOWED_SUBS ?? "").split(",").some((entry) => entry.trim() === sub);
}

/** Who is signed in, if they're still on the allowed list. Taking someone off it locks them out at once. */
async function allowedUser(request: Request, env: ServerEnv): Promise<string | null> {
  const token = bearer(request);
  const sub = token && (await sessionUser(env.DB, token));
  return sub && allowed(sub, env) ? sub : null;
}

/** Saves Plaid keys only once Plaid has accepted them. */
async function setPlaidKeys(request: Request, env: ServerEnv, sub: string): Promise<Response> {
  const { environment, clientId, secret } = await readBody(request);
  if (environment !== "sandbox" || !looksLikePlaidKey(clientId) || !looksLikePlaidKey(secret)) return refuse(400, "bad_request");
  try {
    await checkKeys({ clientId, secret }, environment);
  } catch (e) {
    if (!(e instanceof PlaidError)) throw e;
    if (e.code === "INVALID_API_KEYS") return refuse(400, "invalid_keys");
    console.warn("Plaid refused:", e.code);
    return refuse(502, "plaid_error");
  }
  await savePlaidKeys(env, sub, environment, { clientId, secret });
  return reply({ ok: true });
}

async function readIdToken(request: Request): Promise<string | null> {
  const { idToken } = await readBody(request);
  return typeof idToken === "string" && idToken.length <= MAX_BODY ? idToken : null;
}

/** The JSON object in a request, or an empty one if there isn't one. */
async function readBody(request: Request): Promise<Record<string, unknown>> {
  if (Number(request.headers.get("Content-Length") ?? 0) > MAX_BODY) return {};
  try {
    return (await request.json<Record<string, unknown> | null>()) ?? {};
  } catch {
    return {};
  }
}

function bearer(request: Request): string | null {
  return request.headers.get("Authorization")?.match(/^Bearer ([\w-]{43})$/)?.[1] ?? null;
}

async function tooMany(request: Request, env: ServerEnv): Promise<boolean> {
  const { success } = await env.SIGN_IN_LIMIT.limit({ key: request.headers.get("CF-Connecting-IP") ?? "unknown" });
  return !success;
}
