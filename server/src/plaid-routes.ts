import { finishLink, listBanks, loadBank, plaidClient, plaidUser, removeBank, signInAgain } from "./banks";
import type { ServerEnv } from "./env";
import { readBody, Refusal, refuse, reply } from "./http";
import { loadPlaidKeys, looksLikePlaidKey, PlaidClient, PlaidError, savePlaidKeys } from "./plaid";

/** Everything under /plaid/. The caller has already checked who [sub] is. */
export async function plaidRoute(request: Request, env: ServerEnv, ctx: ExecutionContext, sub: string): Promise<Response> {
  const path = new URL(request.url).pathname;
  switch (`${request.method} ${path}`) {
    case "GET /plaid/keys":
      // Decrypts them to be sure they still work, but only says that they're there.
      return reply({ sandbox: (await loadPlaidKeys(env, sub, "sandbox")) !== null });

    case "PUT /plaid/keys":
      return setPlaidKeys(request, env, sub);

    case "POST /plaid/link-token": {
      const body = await readBody(request);
      if (body.kind !== "bank" && body.kind !== "brokerage") return refuse(400, "bad_request");
      const plaid = await plaidClient(env, sub, "sandbox");
      return reply({ linkToken: await plaid.linkToken(await plaidUser(sub), packageName(body), body.kind) });
    }

    case "GET /plaid/banks":
      return reply(await finishAnyway(ctx, listBanks(env, sub)));

    case "POST /plaid/banks": {
      const { publicToken, name } = await readBody(request);
      // Real-bank links start with public-production-, and those stay on the phone for now.
      if (typeof publicToken !== "string" || !/^public-sandbox-[\w-]{10,100}$/.test(publicToken)) return refuse(400, "bad_request");
      const bankName = (typeof name === "string" && name.trim().slice(0, 100)) || "Bank";
      return reply(await finishAnyway(ctx, finishLink(env, sub, "sandbox", { publicToken, name: bankName })));
    }
  }

  const [, id, signIn] = path.match(/^\/plaid\/banks\/([0-9a-f-]{36})(\/link-token)?$/) ?? [];
  if (id && signIn && request.method === "POST") {
    return reply({ linkToken: await signInAgain(env, sub, id, packageName(await readBody(request))) });
  }
  if (id && !signIn && request.method === "GET") return reply(await loadBank(env, sub, id));
  if (id && !signIn && request.method === "DELETE") {
    await finishAnyway(ctx, removeBank(env, sub, id));
    return reply({ ok: true });
  }
  return refuse(404, "not_found");
}

/** Lets the work finish even if the phone hangs up partway, so a new bank's token isn't lost. */
function finishAnyway<T>(ctx: ExecutionContext, work: Promise<T>): Promise<T> {
  ctx.waitUntil(work.catch(() => {}));
  return work;
}

/** Plaid opens its linking screen only for the app named here, so only this app's three builds will do. */
function packageName(body: Record<string, unknown>): string {
  const name = body.packageName;
  if (typeof name !== "string" || !/^io\.github\.cwripley1\.chadhello(\.debug|\.staging)?$/.test(name)) throw new Refusal(400, "bad_request");
  return name;
}

/** Saves Plaid keys only once Plaid has accepted them. */
async function setPlaidKeys(request: Request, env: ServerEnv, sub: string): Promise<Response> {
  const { environment, clientId, secret } = await readBody(request);
  if (environment !== "sandbox" || !looksLikePlaidKey(clientId) || !looksLikePlaidKey(secret)) return refuse(400, "bad_request");
  try {
    await new PlaidClient({ clientId, secret }, environment).checkKeys();
  } catch (e) {
    if (e instanceof PlaidError && e.code === "INVALID_API_KEYS") return refuse(400, "invalid_keys");
    throw e;
  }
  await savePlaidKeys(env, sub, environment, { clientId, secret });
  return reply({ ok: true });
}
