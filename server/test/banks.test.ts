import { afterEach, beforeEach, describe, expect, test, vi } from "vitest";
import { savePlaidKeys } from "../src/plaid";
import { call, emptyDatabase, env, expectReply, signIn } from "./helpers";

const keys = { clientId: "c1ient".repeat(4), secret: "s3cret".repeat(5) };
const realKeys = { clientId: "c1ient".repeat(4), secret: "r3als3cret".repeat(3) };
const PACKAGE = "io.github.cwripley1.chadhello";
const LINK = "public-sandbox-11111111-aaaa";
const ACCESS = "access-sandbox-hidden";
const REAL_LINK = "public-production-33333333-cccc";
const REAL_ACCESS = "access-production-hidden-0001";
const SECRETS: Record<string, string> = { "https://sandbox.plaid.com": keys.secret, "https://production.plaid.com": realKeys.secret };

type Answer = (body: Record<string, any>) => Response | Promise<Response>;
const refuse = (code: string) => () => Response.json({ error_code: code, error_message: ACCESS }, { status: 400 });

let answers: Record<string, Answer>;
let asked: { path: string; body: Record<string, any>; origin: string }[];
let shown: string; // Everything logged or sent to the phone.
let token: string;

beforeEach(async () => {
  asked = [];
  shown = "";
  answers = {
    "/link/token/create": () => Response.json({ link_token: "link-sandbox-1" }),
    "/item/public_token/exchange": () => Response.json({ item_id: "item-hidden", access_token: ACCESS }),
    "/accounts/get": () => Response.json({ accounts: [{ account_id: "a" }], item: { item_id: "item-hidden" } }),
    "/transactions/get": () => Response.json({ transactions: [{ transaction_id: "t" }], accounts: [] }),
    "/investments/holdings/get": () => Response.json({ holdings: [{ security_id: "s" }], securities: [{ security_id: "s" }] }),
    "/item/remove": () => Response.json({}),
    "/item/get": () => Response.json({ item: { item_id: "item-real-hidden" } }),
  };
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const url = new URL(String(input));
    // Each Plaid service gets its own keys, and nothing else is called.
    expect(SECRETS[url.origin]).toBeDefined();
    expect(new Headers(init?.headers as HeadersInit).get("PLAID-SECRET")).toBe(SECRETS[url.origin]);
    const body = JSON.parse(String(init?.body));
    asked.push({ path: url.pathname, body, origin: url.origin });
    return answers[url.pathname]!(body);
  });
  for (const level of ["log", "warn", "error"] as const) {
    vi.spyOn(console, level).mockImplementation((...line) => void (shown += JSON.stringify(line)));
  }
  await emptyDatabase();
  token = await signIn();
  await savePlaidKeys(env, "allowed-1", "sandbox", keys);
});

afterEach(() => {
  for (const hidden of [ACCESS, "item-hidden", LINK, keys.secret, keys.clientId, REAL_LINK, REAL_ACCESS, "item-real-hidden", realKeys.secret]) {
    expect(shown).not.toContain(hidden);
  }
  vi.restoreAllMocks();
});

async function ask(method: string, path: string, body?: unknown, as = token) {
  const response = await call(method, `/plaid${path}`, as, body);
  shown += await response.clone().text();
  return response;
}

const link = (publicToken = LINK, name: unknown = "My Bank", as = token) => ask("POST", "/banks", { publicToken, name }, as);
const linkBank = async (publicToken = LINK, as = token) => (await (await link(publicToken, "My Bank", as)).json<{ id: string }>()).id;
const list = async (as = token) => (await ask("GET", "/banks", undefined, as)).json<{ banks: { id: string; name: string; environment: string }[]; unfinished: string[]; expired: string[] }>();
const move = (accessToken = REAL_ACCESS, name: unknown = "Real Bank") => ask("POST", "/banks/import", { accessToken, name });
const realLinks = async () => (await (await ask("GET", "/real-links")).json<{ used: number }>()).used;
const rows = async () => (await env.DB.prepare("SELECT * FROM banks").all<Record<string, unknown>>()).results;
const paths = () => asked.map((request) => request.path);
const age = (minutes: number) => env.DB.prepare("UPDATE banks SET created_at = created_at - ?").bind(minutes * 60).run();

test("opens Plaid's linking screen for each kind of account", async () => {
  await expectReply(await ask("POST", "/link-token", { kind: "bank", packageName: PACKAGE }), 200, { linkToken: "link-sandbox-1" });
  await ask("POST", "/link-token", { kind: "brokerage", packageName: `${PACKAGE}.debug` });
  expect(asked[0]!.body).toMatchObject({
    products: ["transactions"], required_if_supported_products: ["investments"],
    android_package_name: PACKAGE, transactions: { days_requested: 730 },
  });
  expect(asked[1]!.body).toMatchObject({ products: ["investments"], required_if_supported_products: ["transactions"], android_package_name: `${PACKAGE}.debug` });
  // Plaid isn't told the Google account.
  expect(asked[0]!.body.user.client_user_id).toMatch(/^[0-9a-f]{64}$/);
});

test.each([
  [{ kind: "other", packageName: PACKAGE }],
  [{ kind: "toString", packageName: PACKAGE }],
  [{ kind: "bank", packageName: "com.example.other" }],
  [{ kind: "bank", packageName: `${PACKAGE}.evil` }],
  [{ kind: "bank" }],
])("refuses to open a link for %j", async (body) => {
  await expectReply(await ask("POST", "/link-token", body), 400, { error: "bad_request" });
  expect(asked).toHaveLength(0);
});

test("links a bank, with nothing readable in the database", async () => {
  const id = await linkBank();
  expect(id).toMatch(/^[0-9a-f-]{36}$/);
  expect(await list()).toEqual({ banks: [{ id, name: "My Bank", environment: "sandbox" }], unfinished: [], expired: [] });
  const saved = JSON.stringify(await rows());
  for (const hidden of ["My Bank", ACCESS, LINK, "item-hidden"]) expect(saved).not.toContain(hidden);
});

test.each([["public-development-11111111-aaaa"], ["access-sandbox-11111111"], ["public-sandbox-"], [`${LINK}\n`], [5], [undefined]])(
  "refuses %j as a link",
  async (publicToken) => {
    await expectReply(await ask("POST", "/banks", { publicToken, name: "x" }), 400, { error: "bad_request" });
    expect(await rows()).toHaveLength(0);
  },
);

test.each([[null, "Bank"], ["  ", "Bank"], [5, "Bank"], ["x".repeat(500), "x".repeat(100)]])("tidies the bank name %j", async (name, expected) => {
  await link(LINK, name);
  expect((await list()).banks[0]!.name).toBe(expected);
});

test("saves the link before asking Plaid for its token", async () => {
  let savedFirst: unknown;
  answers["/item/public_token/exchange"] = async () => {
    savedFirst = (await rows()).map((row) => row.status);
    return Response.json({ item_id: "item-hidden", access_token: ACCESS });
  };
  await link();
  expect(savedFirst).toEqual(["pending"]);
});

test("finishes a link later if the connection to Plaid drops", async () => {
  const working = answers["/item/public_token/exchange"]!;
  answers["/item/public_token/exchange"] = () => { throw new TypeError("Network trouble"); };
  await expectReply(await link(), 503, { error: "try_again" });
  expect(await list()).toEqual({ banks: [], unfinished: ["My Bank"], expired: [] });
  answers["/item/public_token/exchange"] = working;
  const { banks, unfinished } = await list();
  expect(banks.map((bank) => bank.name)).toEqual(["My Bank"]);
  expect(unfinished).toEqual([]);
  expect((await ask("GET", `/banks/${banks[0]!.id}`)).status).toBe(200);
});

test("keeps the bank's token through a brief database problem", async () => {
  const prepare = env.DB.prepare.bind(env.DB);
  let failures = 2;
  vi.spyOn(env.DB, "prepare").mockImplementation((sql) => {
    const statement = prepare(sql);
    if (!sql.startsWith("UPDATE banks")) return statement;
    const bind = statement.bind.bind(statement);
    statement.bind = (...values) => {
      const bound = bind(...values);
      const run = bound.run.bind(bound);
      bound.run = (async () => { if (failures-- > 0) throw new Error("D1 trouble"); return run(); }) as typeof bound.run;
      return bound;
    };
    return statement;
  });
  expect((await link()).status).toBe(200);
  expect(failures).toBe(-1);
  expect(paths()).toEqual(["/item/public_token/exchange"]);
});

test("sending the same link twice makes one bank", async () => {
  const first = await linkBank();
  answers["/item/public_token/exchange"] = refuse("INVALID_PUBLIC_TOKEN");
  expect(await linkBank()).toBe(first);
  expect(await rows()).toHaveLength(1);
});

test("two requests finishing one link at once can't lose it", async () => {
  // Plaid gives the token to whichever asks first, and is slow about it.
  let uses = 0;
  answers["/item/public_token/exchange"] = async () => {
    if (uses++ > 0) return refuse("INVALID_PUBLIC_TOKEN")();
    await new Promise((done) => setTimeout(done, 50));
    return Response.json({ item_id: "item-hidden", access_token: ACCESS });
  };
  await Promise.all([link(), link(), list()]);
  expect((await list()).banks).toHaveLength(1);
});

test("says a link worked if another request finished it first", async () => {
  const working = answers["/item/public_token/exchange"]!;
  answers["/item/public_token/exchange"] = async () => {
    answers["/item/public_token/exchange"] = working;
    await linkBank(); // A second request gets in and finishes before Plaid answers this one.
    return refuse("INVALID_PUBLIC_TOKEN")();
  };
  await expectReply(await link(), 200, { id: (await rows())[0]!.id, name: "My Bank", environment: "sandbox" });
  expect((await list()).banks).toHaveLength(1);
});

test("gives up on a link only once it's too old to work", async () => {
  answers["/item/public_token/exchange"] = refuse("INVALID_PUBLIC_TOKEN");
  await expectReply(await link(), 502, { error: "plaid_error", code: "INVALID_PUBLIC_TOKEN" });
  await age(20);
  expect(await list()).toMatchObject({ unfinished: ["My Bank"], expired: [] });
  await age(20);
  answers["/item/public_token/exchange"] = refuse("INTERNAL_SERVER_ERROR");
  expect(await list()).toMatchObject({ unfinished: ["My Bank"], expired: [] });
  answers["/item/public_token/exchange"] = refuse("INVALID_PUBLIC_TOKEN");
  expect(await list()).toEqual({ banks: [], unfinished: [], expired: ["My Bank"] });
  expect(await list()).toEqual({ banks: [], unfinished: [], expired: [] });
});

test("loads a bank's data and passes on nothing else", async () => {
  const id = await linkBank();
  await expectReply(await ask("GET", `/banks/${id}`), 200, {
    accounts: [{ account_id: "a" }], transactions: [{ transaction_id: "t" }],
    holdings: [{ security_id: "s" }], securities: [{ security_id: "s" }], errors: [], needsSignIn: false,
  });
  const { start_date, end_date } = asked.find((request) => request.path === "/transactions/get")!.body;
  expect(Date.parse(end_date) - Date.parse(start_date)).toBe(30 * 86_400_000);
});

test("one part failing doesn't hide the others", async () => {
  const id = await linkBank();
  answers["/transactions/get"] = refuse("PRODUCT_NOT_READY");
  answers["/investments/holdings/get"] = refuse("NO_INVESTMENT_ACCOUNTS");
  await expectReply(await ask("GET", `/banks/${id}`), 200, {
    accounts: [{ account_id: "a" }], transactions: [], holdings: [], securities: [], errors: ["PRODUCT_NOT_READY"], needsSignIn: false,
  });
  answers["/accounts/get"] = refuse("ITEM_LOGIN_REQUIRED");
  answers["/transactions/get"] = () => { throw new TypeError("Network trouble"); };
  expect(await (await ask("GET", `/banks/${id}`)).json()).toMatchObject({ accounts: [], errors: ["UNREACHABLE"], needsSignIn: true });
});

test("signs in again at the same bank without starting a new link", async () => {
  const id = await linkBank();
  await expectReply(await ask("POST", `/banks/${id}/link-token`, { packageName: PACKAGE }), 200, { linkToken: "link-sandbox-1" });
  expect(asked.at(-1)!.body.access_token).toBe(ACCESS);
  expect(asked.at(-1)!.body).not.toHaveProperty("products");
});

test("removes a bank at Plaid first, and keeps it if that fails", async () => {
  const id = await linkBank();
  answers["/item/remove"] = refuse("INTERNAL_SERVER_ERROR");
  await expectReply(await ask("DELETE", `/banks/${id}`), 502, { error: "plaid_error", code: "INTERNAL_SERVER_ERROR" });
  expect(await rows()).toHaveLength(1);
  answers["/item/remove"] = refuse("ITEM_NOT_FOUND");
  await expectReply(await ask("DELETE", `/banks/${id}`), 200, { ok: true });
  expect(await rows()).toHaveLength(0);
});

test("nobody can touch someone else's bank", async () => {
  const id = await linkBank();
  const other = await signIn("allowed-2");
  await savePlaidKeys(env, "allowed-2", "sandbox", keys);
  asked = [];
  for (const [method, path] of [["GET", ""], ["DELETE", ""], ["POST", "/link-token"]] as const) {
    await expectReply(await ask(method, `/banks/${id}${path}`, method === "POST" ? { packageName: PACKAGE } : undefined, other), 404, { error: "no_such_bank" });
  }
  expect((await list(other)).banks).toEqual([]);
  expect(asked).toHaveLength(0);
  // Even with the row itself copied over, it can't be decrypted.
  await env.DB.prepare("UPDATE banks SET user_sub = 'allowed-2'").run();
  await expectReply(await ask("GET", `/banks/${id}`, undefined, other), 503, { error: "try_again" });
  expect(asked).toHaveLength(0);
});

test("an unfinished link can't be loaded or removed", async () => {
  answers["/item/public_token/exchange"] = refuse("INTERNAL_SERVER_ERROR");
  await link();
  const id = (await rows())[0]!.id;
  await expectReply(await ask("GET", `/banks/${id}`), 404, { error: "no_such_bank" });
  await expectReply(await ask("DELETE", `/banks/${id}`), 404, { error: "no_such_bank" });
  expect(await rows()).toHaveLength(1);
});

test("asks for Plaid keys first, but still keeps a link", async () => {
  await env.DB.prepare("DELETE FROM plaid_keys").run();
  await expectReply(await ask("POST", "/link-token", { kind: "bank", packageName: PACKAGE }), 409, { error: "no_keys" });
  await expectReply(await link(), 409, { error: "no_keys" });
  await savePlaidKeys(env, "allowed-1", "sandbox", keys);
  expect((await list()).banks).toHaveLength(1);
});

test("every bank endpoint needs a session", async () => {
  const id = await linkBank();
  for (const [method, path] of [
    ["POST", "/link-token"], ["GET", "/banks"], ["POST", "/banks"], ["POST", "/banks/import"], ["GET", "/real-links"], ["POST", "/real-links"],
    ["GET", `/banks/${id}`], ["DELETE", `/banks/${id}`], ["POST", `/banks/${id}/link-token`],
  ] as const) {
    await expectReply(await call(method, `/plaid${path}`, null), 401, { error: "signed_out" });
  }
  await expectReply(await ask("GET", "/other"), 404, { error: "not_found" });
  await expectReply(await ask("PUT", `/banks/${id}`), 404, { error: "not_found" });
});

test("deleting my data deletes my banks, and nobody else's", async () => {
  await linkBank();
  const other = await signIn("allowed-2");
  await savePlaidKeys(env, "allowed-2", "sandbox", keys);
  await linkBank("public-sandbox-22222222-bbbb", other);
  await ask("POST", "/real-links", { used: 3 });
  await ask("POST", "/real-links", { used: 2 }, other);
  await expectReply(await call("DELETE", "/me", token), 200, { ok: true });
  expect((await rows()).map((row) => row.user_sub)).toEqual(["allowed-2"]);
  const counts = await env.DB.prepare("SELECT user_sub, used FROM real_links").all();
  expect(counts.results).toEqual([{ user_sub: "allowed-2", used: 2 }]);
});

describe("real banks", () => {
  beforeEach(() => savePlaidKeys(env, "allowed-1", "production", realKeys));

  test("links a new real bank through real Plaid, and counts its link once", async () => {
    await expectReply(await ask("POST", "/link-token", { kind: "bank", packageName: PACKAGE, environment: "production" }), 200, { linkToken: "link-sandbox-1" });
    expect(asked[0]!.origin).toBe("https://production.plaid.com");
    const reply = await (await link(REAL_LINK, "Real Bank")).json<{ id: string; environment: string }>();
    expect(reply.environment).toBe("production");
    expect(asked[1]).toMatchObject({ path: "/item/public_token/exchange", origin: "https://production.plaid.com", body: { public_token: REAL_LINK } });
    expect(await realLinks()).toBe(1);

    // Sending it again, as the phone does after a dropped connection, doesn't count it again.
    const working = answers["/item/public_token/exchange"]!;
    answers["/item/public_token/exchange"] = refuse("INVALID_PUBLIC_TOKEN");
    expect((await (await link(REAL_LINK, "Real Bank")).json<{ id: string }>()).id).toBe(reply.id);
    expect(await realLinks()).toBe(1);
    answers["/item/public_token/exchange"] = working;

    // Test banks don't use up real links.
    await link("public-sandbox-44444444-dddd");
    expect(await realLinks()).toBe(1);
    expect((await list()).banks.map((bank) => bank.environment).sort()).toEqual(["production", "sandbox"]);
    const saved = JSON.stringify(await rows());
    for (const hidden of ["Real Bank", REAL_ACCESS, REAL_LINK, "item-hidden"]) expect(saved).not.toContain(hidden);
  });

  test("a real link is counted even if Plaid never finishes it", async () => {
    answers["/item/public_token/exchange"] = refuse("INVALID_PUBLIC_TOKEN");
    await link(REAL_LINK, "Real Bank");
    await age(40);
    expect(await list()).toMatchObject({ expired: ["Real Bank"] });
    expect(await realLinks()).toBe(1);
  });

  test("opens test banks unless asked for real ones, and refuses anything else", async () => {
    await ask("POST", "/link-token", { kind: "bank", packageName: PACKAGE });
    expect(asked[0]!.origin).toBe("https://sandbox.plaid.com");
    for (const environment of ["development", "toString", 5, ""]) {
      await expectReply(await ask("POST", "/link-token", { kind: "bank", packageName: PACKAGE, environment }), 400, { error: "bad_request" });
    }
    expect(asked).toHaveLength(1);
  });

  test("moves in a bank the phone already has, checked with Plaid and unreadable in the database", async () => {
    const moved = await move();
    expect(moved.status).toBe(200);
    const bank = await moved.json<{ id: string; name: string; environment: string }>();
    expect(bank).toEqual({ id: expect.stringMatching(/^[0-9a-f-]{36}$/), name: "Real Bank", environment: "production" });
    expect(asked).toEqual([{ path: "/item/get", origin: "https://production.plaid.com", body: { access_token: REAL_ACCESS } }]);

    // Moving doesn't link it again, so it uses no link.
    expect(paths()).not.toContain("/item/public_token/exchange");
    expect(await realLinks()).toBe(0);

    expect(await list()).toEqual({ banks: [bank], unfinished: [], expired: [] });
    const saved = JSON.stringify(await rows());
    for (const hidden of ["Real Bank", REAL_ACCESS, "item-real-hidden"]) expect(saved).not.toContain(hidden);

    // It loads with the token it came with, from real Plaid.
    asked = [];
    const loaded = await (await ask("GET", `/banks/${bank.id}`)).json<{ accounts: unknown[] }>();
    expect(loaded.accounts).toEqual([{ account_id: "a" }]);
    expect(asked.map((request) => [request.origin, request.body.access_token])).toEqual(
      Array(3).fill(["https://production.plaid.com", REAL_ACCESS]),
    );
    await expectReply(await ask("POST", `/banks/${bank.id}/link-token`, { packageName: PACKAGE }), 200, { linkToken: "link-sandbox-1" });
  });

  test("moving the same bank twice keeps one copy", async () => {
    const first = await (await move()).json<{ id: string }>();
    const again = await (await move(REAL_ACCESS, "Other name")).json<{ id: string; name: string }>();
    expect(again).toEqual({ ...first, name: "Real Bank" });
    await Promise.all([move(), move(), move()]);
    expect(await rows()).toHaveLength(1);
  });

  test("moves test banks too, into the test environment", async () => {
    const bank = await (await move("access-sandbox-11111111-aaaa", "Test Bank")).json<{ environment: string }>();
    expect(bank.environment).toBe("sandbox");
    expect(asked[0]!.origin).toBe("https://sandbox.plaid.com");
  });

  test("a token Plaid refuses is not saved", async () => {
    answers["/item/get"] = refuse("INVALID_ACCESS_TOKEN");
    await expectReply(await move(), 502, { error: "plaid_error", code: "INVALID_ACCESS_TOKEN" });
    answers["/item/get"] = () => { throw new TypeError("Network trouble"); };
    await expectReply(await move(), 503, { error: "try_again" });
    answers["/item/get"] = () => Response.json({ item: {} });
    await expectReply(await move(), 502, { error: "plaid_error", code: "UNEXPECTED_REPLY" });
    expect(await rows()).toHaveLength(0);
  });

  test("needs that environment's keys first", async () => {
    await env.DB.prepare("DELETE FROM plaid_keys WHERE environment = 'production'").run();
    await expectReply(await move(), 409, { error: "no_keys" });
    await expectReply(await ask("POST", "/link-token", { kind: "bank", packageName: PACKAGE, environment: "production" }), 409, { error: "no_keys" });
    expect(asked).toHaveLength(0);
  });

  test.each([["public-production-11111111-aaaa"], ["access-development-11111111"], ["access-production-"], [`${REAL_ACCESS}\n`], [5], [undefined]])(
    "refuses %j as a token to move",
    async (accessToken) => {
      await expectReply(await ask("POST", "/banks/import", { accessToken, name: "Real Bank" }), 400, { error: "bad_request" });
      expect(asked).toHaveLength(0);
      expect(await rows()).toHaveLength(0);
    },
  );

  test("keeps the higher of the phone's link count and its own", async () => {
    expect(await realLinks()).toBe(0);
    await expectReply(await ask("POST", "/real-links", { used: 4 }), 200, { used: 4 });
    await expectReply(await ask("POST", "/real-links", { used: 2 }), 200, { used: 4 });
    await link(REAL_LINK);
    expect(await realLinks()).toBe(5);
    await expectReply(await ask("POST", "/real-links", { used: 5 }), 200, { used: 5 });
    for (const used of [-1, 1.5, "6", null, 1001]) {
      await expectReply(await ask("POST", "/real-links", { used }), 400, { error: "bad_request" });
    }
    expect(await realLinks()).toBe(5);
    // Nobody else's count changes.
    const other = await signIn("allowed-2");
    await expectReply(await ask("GET", "/real-links", undefined, other), 200, { used: 0 });
  });
});
