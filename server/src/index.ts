import { BotanyServiceError } from "./botany";
import { botanyRoute } from "./botany-routes";
import type { ServerEnv } from "./env";
import { verifyGoogleToken } from "./google";
import { MAX_BODY, readBody, Refusal, refuse, reply } from "./http";
import { PlaidError } from "./plaid";
import { plaidRoute } from "./plaid-routes";
import { admitUser, createNonce, createSession, deleteUser, endSession, sessionUser, useNonce } from "./sessions";

export default {
  async fetch(request, env, ctx): Promise<Response> {
    try {
      return await route(request, env, ctx);
    } catch (e) {
      if (e instanceof Refusal) return refuse(e.status, e.error);
      if (e instanceof PlaidError) {
        console.warn("Plaid refused:", e.code);
        return reply({ error: "plaid_error", code: e.code }, 502);
      }
      if (e instanceof BotanyServiceError) {
        console.warn("Botany service refused:", e.service, e.status);
        return reply({ error: "service_error", service: e.service, status: e.status }, 502);
      }
      // The kind of error only, because a message could hold a token.
      console.error("Request failed:", e instanceof Error ? e.name : "unknown");
      return refuse(503, "try_again");
    }
  },
} satisfies ExportedHandler<ServerEnv>;

async function route(request: Request, env: ServerEnv, ctx: ExecutionContext): Promise<Response> {
  const path = new URL(request.url).pathname;
  if (path.startsWith("/plaid/")) {
    const sub = await signedInUser(request, env);
    return sub ? plaidRoute(request, env, ctx, sub) : refuse(401, "signed_out");
  }
  if (path.startsWith("/botany/")) {
    const sub = await signedInUser(request, env);
    return sub ? botanyRoute(request, env, sub) : refuse(401, "signed_out");
  }
  switch (`${request.method} ${path}`) {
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
      const sub = await signedInUser(request, env);
      if (!sub) return refuse(401, "signed_out");
      await deleteUser(env.DB, sub);
      return reply({ ok: true });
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
  if (!(await admitUser(env.DB, account.sub, alwaysAllowed(account.sub, env), maxUsers(env)))) return refuse(403, "server_full");
  return reply(await createSession(env.DB, account.sub));
}

/** Accounts in ALLOWED_SUBS get in even when the server is full, so its owner is never locked out. */
function alwaysAllowed(sub: string, env: ServerEnv): boolean {
  return (env.ALLOWED_SUBS ?? "").split(",").some((entry) => entry.trim() === sub);
}

/** How many accounts the server keeps. A guardrail against strangers piling in, set in wrangler.jsonc. */
function maxUsers(env: ServerEnv): number {
  const max = Number(env.MAX_USERS);
  return Number.isInteger(max) && max >= 0 ? max : 5;
}

/** Who is signed in. Deleting someone's account ends their sessions with it, so it locks them out at once. */
async function signedInUser(request: Request, env: ServerEnv): Promise<string | null> {
  const token = bearer(request);
  return token ? sessionUser(env.DB, token) : null;
}

async function readIdToken(request: Request): Promise<string | null> {
  const { idToken } = await readBody(request);
  return typeof idToken === "string" && idToken.length <= MAX_BODY ? idToken : null;
}

function bearer(request: Request): string | null {
  return request.headers.get("Authorization")?.match(/^Bearer ([\w-]{43})$/)?.[1] ?? null;
}

async function tooMany(request: Request, env: ServerEnv): Promise<boolean> {
  const { success } = await env.SIGN_IN_LIMIT.limit({ key: request.headers.get("CF-Connecting-IP") ?? "unknown" });
  return !success;
}
