import { createExecutionContext, waitOnExecutionContext } from "cloudflare:test";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { CLAUDE_MODEL, loadBotanyKey, MAX_UPLOAD_BYTES } from "../src/botany";
import type { ServerEnv } from "../src/env";
import server from "../src/index";
import { call, emptyDatabase, env, expectReply, signIn } from "./helpers";

const PLANTNET_KEY = "2b10PlantNetTestKey000000";
const CLAUDE_KEY = "sk-ant-api03-ClaudeTestKey_0000000000";
const KEYS = [PLANTNET_KEY, CLAUDE_KEY];

type Answer = (request: Request) => Response | Promise<Response>;

const message = (answer: unknown, stop_reason = "end_turn") =>
  Response.json({
    id: "msg_1",
    type: "message",
    role: "assistant",
    model: CLAUDE_MODEL,
    content: [{ type: "thinking", thinking: "", signature: "s" }, { type: "text", text: JSON.stringify(answer) }],
    stop_reason,
    stop_sequence: null,
    usage: { input_tokens: 1, output_tokens: 1 },
  });

const plantNetChoice = {
  score: 0.83,
  species: { scientificNameWithoutAuthor: "Lantana camara", scientificName: "Lantana camara L.", commonNames: ["Lantana", "Big-sage"], family: {} },
  images: [
    { organ: "flower", author: "A. Botanist", license: "cc-by-sa", url: { o: "https://bs.plantnet.org/o/1", m: "https://bs.plantnet.org/m/1", s: "x" }, date: {} },
    { organ: "leaf", author: "Someone", license: "cc-by-sa", url: { m: "https://example.com/elsewhere.jpg" } },
  ],
  gbif: { id: 1 },
};

let answers: Record<string, Answer>;
let calls: Request[];
let shown: string; // Everything logged or sent to the phone.

beforeEach(async () => {
  calls = [];
  shown = "";
  answers = {
    "https://my-api.plantnet.org/v2/quota": () => Response.json({ quota: { identify: 500 } }),
    "https://my-api.plantnet.org/v2/identify/all": () =>
      Response.json({ query: {}, results: [plantNetChoice, plantNetChoice, plantNetChoice, plantNetChoice], remainingIdentificationRequests: 499 }),
    "https://api.anthropic.com/v1/models": () => Response.json({ data: [{ id: CLAUDE_MODEL, type: "model" }], has_more: false, first_id: CLAUDE_MODEL, last_id: CLAUDE_MODEL }),
    "https://api.anthropic.com/v1/messages": () => message({ plants: [{ common_name: "Lantana", scientific_name: "Lantana camara", confidence: "high" }] }),
  };
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const request = new Request(input as RequestInfo, init as RequestInit);
    calls.push(request.clone());
    const url = new URL(request.url);
    const answer = answers[url.origin + url.pathname];
    if (!answer) throw new Error(`Unexpected request to ${url.origin}${url.pathname}`);
    return answer(request);
  });
  for (const level of ["log", "warn", "error"] as const) vi.spyOn(console, level).mockImplementation((...line) => void (shown += JSON.stringify(line)));
  await emptyDatabase();
});

afterEach(() => {
  // Whatever a test did, no key may reach a log or the phone.
  for (const key of KEYS) expect(shown).not.toContain(key);
  vi.restoreAllMocks();
});

/** Calls the server and remembers everything it answered. */
async function send(response: Promise<Response>): Promise<Response> {
  const answered = await response;
  shown += await answered.clone().text();
  return answered;
}

const put = (token: string | null, body: unknown) => send(call("PUT", "/botany/keys", token, body));
const get = (token: string | null, changes?: Partial<ServerEnv>) => send(call("GET", "/botany/keys", token, undefined, changes));
const rows = async () => (await env.DB.prepare("SELECT * FROM botany_keys ORDER BY service").all<{ user_sub: string; service: string; key: string }>()).results;

/** A tiny fake JPEG: what matters is how it starts. */
function jpeg(fill: number, size = 64): File {
  const bytes = new Uint8Array(size).fill(fill);
  bytes.set([0xff, 0xd8, 0xff]);
  return new File([bytes], "photo.jpg", { type: "image/jpeg" });
}

const bytesOf = async (file: File) => new Uint8Array(await file.arrayBuffer());

/** Sends photos the way the app will: as multipart form data with its length. */
async function upload(path: string, token: string | null, fields: [string, string | File][], changes: Partial<ServerEnv> = {}) {
  const form = new FormData();
  for (const [name, value] of fields) form.append(name, value);
  const encoded = new Response(form);
  const body = await encoded.arrayBuffer();
  const headers: Record<string, string> = { "Content-Type": encoded.headers.get("Content-Type")!, "Content-Length": String(body.byteLength) };
  if (token) headers.Authorization = `Bearer ${token}`;
  const request = new Request(`https://server.test${path}`, { method: "POST", headers, body });
  const ctx = createExecutionContext();
  const response = server.fetch(request as Parameters<typeof server.fetch>[0], { ...env, ...changes }, ctx);
  await waitOnExecutionContext(ctx);
  return send(response);
}

const photos = (count: number) => Array.from({ length: count }, (_, n): [string, File] => ["images", jpeg(n + 1)]);

async function withBothKeys(sub = "allowed-1") {
  const token = await signIn(sub);
  await expectReply(await put(token, { service: "plantnet", key: PLANTNET_KEY }), 200, { ok: true });
  await expectReply(await put(token, { service: "claude", key: CLAUDE_KEY }), 200, { ok: true });
  calls = [];
  return token;
}

const claudeKeyOf = (request: Request) => request.headers.get("x-api-key") ?? request.headers.get("authorization");

const claudeBody = async (index = 0) => JSON.parse(await calls[index]!.text());

// ---- Keys ----

test("saves each key its service accepts, unreadable in the database", async () => {
  const token = await signIn();
  await expectReply(await get(token), 200, { plantnet: false, claude: false });
  await expectReply(await put(token, { service: "plantnet", key: PLANTNET_KEY }), 200, { ok: true });
  await expectReply(await get(token), 200, { plantnet: true, claude: false });
  await expectReply(await put(token, { service: "claude", key: CLAUDE_KEY }), 200, { ok: true });
  await expectReply(await get(token), 200, { plantnet: true, claude: true });

  // Each key was checked with its own service, in a way that costs nothing.
  const [plantNet, claude] = calls;
  expect(plantNet!.method).toBe("GET");
  expect(new URL(plantNet!.url).searchParams.get("api-key")).toBe(PLANTNET_KEY);
  expect(plantNet!.redirect).toBe("manual");
  expect(new URL(claude!.url).pathname).toBe("/v1/models");
  expect(claudeKeyOf(claude!)).toContain(CLAUDE_KEY);
  expect(claude!.redirect).toBe("manual");
  expect(calls).toHaveLength(2);

  const saved = await rows();
  expect(saved.map((row) => [row.user_sub, row.service])).toEqual([["allowed-1", "claude"], ["allowed-1", "plantnet"]]);
  for (const row of saved) expect(row.key).toMatch(/^1\.[\w-]+$/);
  for (const key of KEYS) expect(JSON.stringify(saved)).not.toContain(key);
  expect(await loadBotanyKey(env, "allowed-1", "plantnet")).toBe(PLANTNET_KEY);
  expect(await loadBotanyKey(env, "allowed-1", "claude")).toBe(CLAUDE_KEY);
});

test("saving again replaces the key", async () => {
  const token = await signIn();
  await put(token, { service: "plantnet", key: PLANTNET_KEY });
  await put(token, { service: "plantnet", key: "2b10AnotherKey0000000000" });
  expect(await rows()).toHaveLength(1);
  expect(await loadBotanyKey(env, "allowed-1", "plantnet")).toBe("2b10AnotherKey0000000000");
});

test("keys a service refuses aren't saved", async () => {
  const token = await signIn();
  answers["https://my-api.plantnet.org/v2/quota"] = () => Response.json({ statusCode: 401, message: "Bad token" }, { status: 401 });
  answers["https://api.anthropic.com/v1/models"] = () => Response.json({ type: "error", error: { type: "authentication_error", message: "invalid x-api-key" } }, { status: 401 });
  await expectReply(await put(token, { service: "plantnet", key: PLANTNET_KEY }), 400, { error: "invalid_key" });
  await expectReply(await put(token, { service: "claude", key: CLAUDE_KEY }), 400, { error: "invalid_key" });
  expect(await rows()).toHaveLength(0);
});

test("a failed check saves nothing and says which service failed", async () => {
  const token = await signIn();
  answers["https://my-api.plantnet.org/v2/quota"] = () => new Response("<html>", { status: 500 });
  await expectReply(await put(token, { service: "plantnet", key: PLANTNET_KEY }), 502, { error: "service_error", service: "plantnet", status: 500 });
  answers["https://my-api.plantnet.org/v2/quota"] = () => new Response(null, { status: 302, headers: { Location: "https://example.com" } });
  await expectReply(await put(token, { service: "plantnet", key: PLANTNET_KEY }), 502, { error: "service_error", service: "plantnet", status: 302 });
  answers["https://my-api.plantnet.org/v2/quota"] = () => {
    throw new TypeError(`Network trouble at https://my-api.plantnet.org/v2/quota?api-key=${PLANTNET_KEY}`);
  };
  await expectReply(await put(token, { service: "plantnet", key: PLANTNET_KEY }), 502, { error: "service_error", service: "plantnet", status: 0 });
  answers["https://api.anthropic.com/v1/models"] = () => Response.json({ type: "error", error: { type: "permission_error", message: CLAUDE_KEY } }, { status: 403 });
  await expectReply(await put(token, { service: "claude", key: CLAUDE_KEY }), 400, { error: "invalid_key" });
  answers["https://api.anthropic.com/v1/models"] = () => {
    throw new TypeError(`Network trouble with ${CLAUDE_KEY}`);
  };
  await expectReply(await put(token, { service: "claude", key: CLAUDE_KEY }), 502, { error: "service_error", service: "claude", status: 0 });
  expect(await rows()).toHaveLength(0);
});

test.each<[string, unknown]>([
  ["an unknown service", { service: "toString", key: PLANTNET_KEY }],
  ["a missing key", { service: "plantnet" }],
  ["a Claude key without its prefix", { service: "claude", key: "api03-ClaudeTestKey_0000000000" }],
  ["a line break in a key", { service: "plantnet", key: `${PLANTNET_KEY}\n` }],
  ["a number", { service: "plantnet", key: 5 }],
  ["nothing", null],
  ["a list", []],
])("refuses %s without asking the service", async (_, body) => {
  await expectReply(await put(await signIn(), body), 400, { error: "bad_request" });
  expect(calls).toHaveLength(0);
  expect(await rows()).toHaveLength(0);
});

test("needs a session from an account that still exists", async () => {
  for (const token of [null, "x".repeat(43)]) {
    await expectReply(await put(token, { service: "plantnet", key: PLANTNET_KEY }), 401, { error: "signed_out" });
    await expectReply(await get(token), 401, { error: "signed_out" });
    await expectReply(await upload("/botany/plantnet", token, photos(1)), 401, { error: "signed_out" });
  }
  const token = await withBothKeys();
  await env.DB.prepare("DELETE FROM users WHERE sub = 'allowed-1'").run();
  await expectReply(await get(token), 401, { error: "signed_out" });
  await expectReply(await upload("/botany/claude/identify", token, photos(1)), 401, { error: "signed_out" });
  await expectReply(await send(call("DELETE", "/botany/keys/claude", token)), 401, { error: "signed_out" });
  expect(calls).toHaveLength(0);
});

test("each person's calls use only their own keys", async () => {
  const OTHER_PLANTNET = "2b10FriendsPlantNetKey000";
  const OTHER_CLAUDE = "sk-ant-api03-FriendsClaudeKey_00000000";
  const mine = await withBothKeys("allowed-1");
  const friend = await signIn("friend-1");
  await expectReply(await get(friend), 200, { plantnet: false, claude: false });
  await expectReply(await upload("/botany/plantnet", friend, photos(1)), 409, { error: "no_key" });
  await expectReply(await upload("/botany/claude/identify", friend, photos(1)), 409, { error: "no_key" });
  expect(calls).toHaveLength(0);

  await expectReply(await put(friend, { service: "plantnet", key: OTHER_PLANTNET }), 200, { ok: true });
  await expectReply(await put(friend, { service: "claude", key: OTHER_CLAUDE }), 200, { ok: true });
  expect(await loadBotanyKey(env, "allowed-1", "plantnet")).toBe(PLANTNET_KEY);
  expect(await loadBotanyKey(env, "allowed-1", "claude")).toBe(CLAUDE_KEY);
  calls = [];

  await upload("/botany/plantnet", friend, photos(1));
  await upload("/botany/claude/identify", friend, photos(1));
  await upload("/botany/plantnet", mine, photos(1));
  await upload("/botany/claude/identify", mine, photos(1));
  const used = calls.map((request) => new URL(request.url).searchParams.get("api-key") ?? claudeKeyOf(request)?.replace(/^Bearer /, ""));
  expect(used).toEqual([OTHER_PLANTNET, OTHER_CLAUDE, PLANTNET_KEY, CLAUDE_KEY]);

  // Removing a key removes only the friend's.
  await expectReply(await send(call("DELETE", "/botany/keys/claude", friend)), 200, { ok: true });
  await expectReply(await get(mine), 200, { plantnet: true, claude: true });
});

test("removes one key at a time", async () => {
  const token = await withBothKeys();
  await expectReply(await send(call("DELETE", "/botany/keys/claude", token)), 200, { ok: true });
  await expectReply(await get(token), 200, { plantnet: true, claude: false });
  await expectReply(await send(call("DELETE", "/botany/keys/claude", token)), 200, { ok: true });
  await expectReply(await send(call("DELETE", "/botany/keys/other", token)), 404, { error: "not_found" });
  await expectReply(await upload("/botany/claude/identify", token, photos(1)), 409, { error: "no_key" });
  expect(calls).toHaveLength(0);
});

test("deleting my data deletes my keys, and nobody else's", async () => {
  const mine = await withBothKeys("allowed-1");
  await withBothKeys("allowed-2");
  await expectReply(await send(call("DELETE", "/me", mine)), 200, { ok: true });
  expect(new Set((await rows()).map((row) => row.user_sub))).toEqual(new Set(["allowed-2"]));
});

test("keys copied to someone else's row are useless", async () => {
  await withBothKeys("allowed-1");
  const thief = await signIn("allowed-2");
  await env.DB.prepare("INSERT INTO botany_keys SELECT 'allowed-2', service, key FROM botany_keys").run();
  await expectReply(await get(thief), 503, { error: "try_again" });
  await expectReply(await upload("/botany/claude/identify", thief, photos(1)), 503, { error: "try_again" });
  expect(calls).toHaveLength(0);
});

// ---- Pl@ntNet ----

test("a test plant identifies through Pl@ntNet, which gets the photos but never the phone's key", async () => {
  const token = await withBothKeys();
  const response = await upload("/botany/plantnet", token, photos(2));
  const choice = {
    score: 0.83,
    species: { scientificNameWithoutAuthor: "Lantana camara", commonNames: ["Lantana", "Big-sage"] },
    // Only Pl@ntNet's own photos, and only the parts the app shows.
    images: [{ url: { m: "https://bs.plantnet.org/m/1" }, author: "A. Botanist", license: "cc-by-sa", organ: "flower" }],
  };
  await expectReply(response, 200, { results: [choice, choice, choice] });

  expect(calls).toHaveLength(1);
  const url = new URL(calls[0]!.url);
  expect(url.origin + url.pathname).toBe("https://my-api.plantnet.org/v2/identify/all");
  expect(url.searchParams.get("api-key")).toBe(PLANTNET_KEY);
  expect(url.searchParams.get("nb-results")).toBe("3");
  expect(url.searchParams.get("include-related-images")).toBe("true");
  expect(calls[0]!.redirect).toBe("manual");
  const sent = (await calls[0]!.formData()).getAll("images") as File[];
  expect(await Promise.all(sent.map(bytesOf))).toEqual(await Promise.all([jpeg(1), jpeg(2)].map(bytesOf)));
});

test("says so when Pl@ntNet sees no plant, and passes on only its status otherwise", async () => {
  const token = await withBothKeys();
  answers["https://my-api.plantnet.org/v2/identify/all"] = () => Response.json({ statusCode: 404, message: "Species not found" }, { status: 404 });
  await expectReply(await upload("/botany/plantnet", token, photos(1)), 200, { results: [] });
  answers["https://my-api.plantnet.org/v2/identify/all"] = () => Response.json({ message: `Too many requests for ${PLANTNET_KEY}` }, { status: 429 });
  await expectReply(await upload("/botany/plantnet", token, photos(1)), 502, { error: "service_error", service: "plantnet", status: 429 });
  answers["https://my-api.plantnet.org/v2/identify/all"] = () => new Response("not json");
  await expectReply(await upload("/botany/plantnet", token, photos(1)), 502, { error: "service_error", service: "plantnet", status: 0 });
});

test("needs a saved Pl@ntNet key", async () => {
  const token = await signIn();
  await expectReply(await upload("/botany/plantnet", token, photos(1)), 409, { error: "no_key" });
  expect(calls).toHaveLength(0);
});

// ---- Claude ----

test("a test plant identifies through Claude, with the photos, the app's prompt and the place as a hint", async () => {
  const token = await withBothKeys();
  const response = await upload("/botany/claude/identify", token, [...photos(2), ["place", "Phoenix,\n  AZ"]]);
  await expectReply(response, 200, { plants: [{ common_name: "Lantana", scientific_name: "Lantana camara", confidence: "high" }] });

  expect(calls).toHaveLength(1);
  expect(calls[0]!.url).toBe("https://api.anthropic.com/v1/messages");
  expect(claudeKeyOf(calls[0]!)).toContain(CLAUDE_KEY);
  expect(calls[0]!.redirect).toBe("manual");
  const body = await claudeBody();
  expect(body).toMatchObject({ model: "claude-haiku-5-5", max_tokens: 4096, output_config: { effort: "low", format: { type: "json_schema" } } });
  const content = body.messages[0].content;
  expect(content.slice(0, 2)).toEqual(
    await Promise.all([jpeg(1), jpeg(2)].map(async (file) => ({ type: "image", source: { type: "base64", media_type: "image/jpeg", data: (await bytesOf(file)).toBase64() } }))),
  );
  expect(content[2].text).toMatch(/^Identify the one main plant shown here\./);
  expect(content[2].text).toContain("taken near Phoenix, AZ. Use that only as a hint");
});

test("leaves out empty plants, and calls an unknown confidence low", async () => {
  const token = await withBothKeys();
  answers["https://api.anthropic.com/v1/messages"] = () =>
    message({ plants: [{ common_name: "", scientific_name: "", confidence: "high" }, { common_name: " Oak ", scientific_name: "", confidence: "sure" }] });
  await expectReply(await upload("/botany/claude/identify", token, photos(1)), 200, { plants: [{ common_name: "Oak", scientific_name: "", confidence: "low" }] });
});

test("Claude picks which of Pl@ntNet's choices the photos show", async () => {
  const token = await withBothKeys();
  answers["https://api.anthropic.com/v1/messages"] = () =>
    message({ choice: 2, common_name: "Big-sage", confidence: "medium", reason: "The flower clusters match.", next_photo: "A leaf from below." });
  const fields: [string, string | File][] = [
    ...photos(1),
    ["choice", "Lantana camara"],
    ["choice", "Lantana montevidensis"],
    ["reference2", jpeg(7)],
    ["reference2", jpeg(8)],
  ];
  await expectReply(await upload("/botany/claude/pick", token, fields), 200, {
    choice: 2,
    common_name: "Big-sage",
    confidence: "medium",
    reason: "The flower clusters match.",
    next_photo: "A leaf from below.",
  });

  const body = await claudeBody();
  const content = body.messages[0].content as { type: string; text?: string }[];
  expect(content.map((block) => block.text ?? block.type)).toEqual([
    "The user's photos, all of the same plant:",
    "image",
    "Choice 1: Lantana camara (no reference photo)",
    "Choice 2: Lantana montevidensis. Reference photos:",
    "image",
    "image",
    expect.stringMatching(/^Which numbered choice is the user's plant\?/),
  ]);
  expect(body.output_config.format.schema.properties.choice.enum).toEqual([0, 1, 2]);
});

test("a pick of none of them has no name", async () => {
  const token = await withBothKeys();
  answers["https://api.anthropic.com/v1/messages"] = () => message({ choice: 0, common_name: "Oak", confidence: "low", reason: "Nothing fits.", next_photo: "" });
  await expectReply(await upload("/botany/claude/pick", token, [...photos(1), ["choice", "Lantana camara"]]), 200, {
    choice: 0,
    common_name: "",
    confidence: "low",
    reason: "Nothing fits.",
    next_photo: "",
  });
});

test("an incomplete or odd answer from Claude, or its error, comes back as the service's status only", async () => {
  const token = await withBothKeys();
  const pick = [...photos(1), ["choice", "Lantana camara"]] as [string, string | File][];
  const failed = { error: "service_error", service: "claude", status: 0 };

  answers["https://api.anthropic.com/v1/messages"] = () => message({ plants: [] }, "refusal");
  await expectReply(await upload("/botany/claude/identify", token, photos(1)), 502, failed);
  answers["https://api.anthropic.com/v1/messages"] = () => message({ plants: [] }, "max_tokens");
  await expectReply(await upload("/botany/claude/identify", token, photos(1)), 502, failed);
  answers["https://api.anthropic.com/v1/messages"] = () => message({ choice: 5, common_name: "", confidence: "low", reason: "", next_photo: "" });
  await expectReply(await upload("/botany/claude/pick", token, pick), 502, failed);
  answers["https://api.anthropic.com/v1/messages"] = () => message("just text");
  await expectReply(await upload("/botany/claude/identify", token, photos(1)), 502, failed);

  calls = [];
  answers["https://api.anthropic.com/v1/messages"] = () =>
    Response.json({ type: "error", error: { type: "billing_error", message: `Billing trouble for ${CLAUDE_KEY}` } }, { status: 402 });
  await expectReply(await upload("/botany/claude/identify", token, photos(1)), 502, { error: "service_error", service: "claude", status: 402 });
  expect(calls).toHaveLength(1); // Not worth trying again.
});

test("needs a saved Claude key", async () => {
  const token = await signIn();
  await expectReply(await upload("/botany/claude/pick", token, [...photos(1), ["choice", "Lantana camara"]]), 409, { error: "no_key" });
  expect(calls).toHaveLength(0);
});

// ---- Photo limits ----

test.each<[string, string, [string, string | File][]]>([
  ["no photos", "/botany/plantnet", []],
  ["six photos", "/botany/plantnet", photos(6)],
  ["six photos to Claude", "/botany/claude/identify", photos(6)],
  ["a photo that isn't a JPEG", "/botany/plantnet", [["images", new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47, 1, 2])], "photo.png")]]],
  ["text instead of a photo", "/botany/claude/identify", [["images", "\xff\xd8\xff"]]],
  ["a photo that's too big", "/botany/plantnet", [["images", jpeg(1, 3_500_001)]]],
  ["a place that's too long", "/botany/claude/identify", [...photos(1), ["place", "x".repeat(201)]]],
  ["no choices", "/botany/claude/pick", photos(1)],
  ["four choices", "/botany/claude/pick", [...photos(1), ...Array.from({ length: 4 }, (_, n): [string, string] => ["choice", `Plant ${n}`])]],
  ["an empty choice", "/botany/claude/pick", [...photos(1), ["choice", " "]]],
  ["three reference photos", "/botany/claude/pick", [...photos(1), ["choice", "A"], ["reference1", jpeg(1)], ["reference1", jpeg(2)], ["reference1", jpeg(3)]]],
  ["a reference photo for a missing choice", "/botany/claude/pick", [...photos(1), ["choice", "A"], ["reference2", jpeg(1)]]],
])("refuses %s without asking anyone", async (_, path, fields) => {
  const token = await withBothKeys();
  await expectReply(await upload(path, token, fields), 400, { error: "bad_request" });
  expect(calls).toHaveLength(0);
});

test("refuses uploads that are too big, or that don't say their size, before reading them", async () => {
  const token = await withBothKeys();
  const big = Array.from({ length: 4 }, (_, n): [string, File] => ["images", jpeg(n, Math.ceil(MAX_UPLOAD_BYTES / 4))]);
  await expectReply(await upload("/botany/plantnet", token, big), 413, { error: "too_large" });

  const stream = new Request("https://server.test/botany/plantnet", {
    method: "POST",
    headers: { Authorization: `Bearer ${token}`, "Content-Type": "multipart/form-data; boundary=x" },
    body: new ReadableStream({ start: (controller) => (controller.enqueue(new TextEncoder().encode("--x--\r\n")), controller.close()) }),
  });
  const ctx = createExecutionContext();
  await expectReply(await send(server.fetch(stream as Parameters<typeof server.fetch>[0], env, ctx)), 411, { error: "length_required" });
  expect(calls).toHaveLength(0);
});
