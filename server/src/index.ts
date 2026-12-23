import { verifyGoogleToken } from "./google";
import { createNonce, createSession, deleteUser, endSession, sessionUser, useNonce } from "./sessions";

/** ALLOWED_SUBS is a secret, so the generated types don't know it. It's missing until someone sets it. */
type ServerEnv = Env & { ALLOWED_SUBS?: string };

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

async function readIdToken(request: Request): Promise<string | null> {
  if (Number(request.headers.get("Content-Length") ?? 0) > MAX_BODY) return null;
  try {
    const body = await request.json<{ idToken?: unknown } | null>();
    return typeof body?.idToken === "string" && body.idToken.length <= MAX_BODY ? body.idToken : null;
  } catch {
    return null;
  }
}

function bearer(request: Request): string | null {
  return request.headers.get("Authorization")?.match(/^Bearer ([\w-]{43})$/)?.[1] ?? null;
}

async function tooMany(request: Request, env: ServerEnv): Promise<boolean> {
  const { success } = await env.SIGN_IN_LIMIT.limit({ key: request.headers.get("CF-Connecting-IP") ?? "unknown" });
  return !success;
}
