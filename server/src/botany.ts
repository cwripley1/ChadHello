import Anthropic from "@anthropic-ai/sdk";
import { decrypt, encrypt } from "./encryption";
import type { ServerEnv } from "./env";
import { Refusal } from "./http";

/** The two services Botany uses, each with the person's own key. */
export type BotanyService = "plantnet" | "claude";

export const SERVICES: readonly BotanyService[] = ["plantnet", "claude"];

export const isBotanyService = (value: unknown): value is BotanyService => SERVICES.includes(value as BotanyService);

/** A service said no, or couldn't be reached. Never holds a key, or anything the service wrote. */
export class BotanyServiceError extends Error {
  /** [status] is the service's HTTP status, or 0 if it couldn't be reached or gave no usable answer. */
  constructor(readonly service: BotanyService, readonly status: number) {
    super(`${service} ${status}`);
    this.name = "BotanyServiceError";
  }
}

const KEY_PATTERNS: Record<BotanyService, RegExp> = {
  plantnet: /^[A-Za-z0-9]{10,100}$/,
  claude: /^sk-ant-[A-Za-z0-9_-]{20,200}$/,
};

export const looksLikeKey = (service: BotanyService, key: unknown): key is string => typeof key === "string" && KEY_PATTERNS[service].test(key);

// ---- Saved keys ----

const context = (sub: string, service: BotanyService) => ["botany_keys", sub, service];

export async function saveBotanyKey(env: ServerEnv, sub: string, service: BotanyService, key: string): Promise<void> {
  const saved = await encrypt(env.TOKEN_KEYS, context(sub, service), key);
  await env.DB
    .prepare("INSERT INTO botany_keys (user_sub, service, key) VALUES (?, ?, ?) ON CONFLICT DO UPDATE SET key = excluded.key")
    .bind(sub, service, saved)
    .run();
}

/** For calling the service only. Never send it to the phone. Null if none is saved. */
export async function loadBotanyKey(env: ServerEnv, sub: string, service: BotanyService): Promise<string | null> {
  const saved = await env.DB
    .prepare("SELECT key FROM botany_keys WHERE user_sub = ? AND service = ?")
    .bind(sub, service)
    .first<string>("key");
  return saved === null ? null : decrypt(env.TOKEN_KEYS, context(sub, service), saved);
}

export async function deleteBotanyKey(env: ServerEnv, sub: string, service: BotanyService): Promise<void> {
  await env.DB.prepare("DELETE FROM botany_keys WHERE user_sub = ? AND service = ?").bind(sub, service).run();
}

/** Asks the service whether it accepts [key]. False if it says the key is wrong. */
export async function keyWorks(service: BotanyService, key: string): Promise<boolean> {
  try {
    if (service === "plantnet") await new PlantNet(key).checkKey();
    else await new ClaudePlants(key, "").checkKey();
    return true;
  } catch (e) {
    if (e instanceof BotanyServiceError && (e.status === 401 || e.status === 403)) return false;
    throw e;
  }
}

// ---- Photos ----

/** The most photos of one plant, the same as the app and Pl@ntNet allow. */
export const MAX_PHOTOS = 5;
/** Pl@ntNet's choices that Claude picks from, and each one's reference photos, as the app sends them. */
export const MAX_CHOICES = 3;
export const MAX_REFERENCES = 2;
/** Claude takes images up to 5 MB once encoded, and the app's photos are well under 1 MB. */
export const MAX_PHOTO_BYTES = 3_500_000;
/** The most a request with photos may be, all parts together. */
export const MAX_UPLOAD_BYTES = 12_000_000;

/** Checks that [file] is a JPEG of a sensible size. */
export async function jpeg(file: File | string | null): Promise<File> {
  if (!(file instanceof File) || file.size < 3 || file.size > MAX_PHOTO_BYTES) throw new Refusal(400, "bad_request");
  const start = new Uint8Array(await file.slice(0, 3).arrayBuffer());
  if (start[0] !== 0xff || start[1] !== 0xd8 || start[2] !== 0xff) throw new Refusal(400, "bad_request");
  return file;
}

// ---- Pl@ntNet ----

const PLANTNET = "https://my-api.plantnet.org/v2";
const PLANTNET_CHOICES = 3;
const PHOTO_PREFIX = "https://bs.plantnet.org/";

type Json = Record<string, unknown>;

/** Asks Pl@ntNet which plant photos show, with one person's key. Every call throws [BotanyServiceError] if it says no. */
export class PlantNet {
  constructor(private readonly key: string) {}

  /** Costs nothing: it reads the key's daily quota. */
  async checkKey(): Promise<void> {
    await this.call("/quota", { method: "GET" });
  }

  /** The best choices first, in the shape Pl@ntNet gives them, or none if it sees no plant. */
  async identify(photos: File[]): Promise<Json[]> {
    const form = new FormData();
    photos.forEach((photo, index) => form.append("images", photo, `photo${index + 1}.jpg`));
    const reply = await this.call(
      `/identify/all?include-related-images=true&nb-results=${PLANTNET_CHOICES}&lang=en`,
      { method: "POST", body: form },
      { 404: { results: [] } }, // Pl@ntNet's way of saying it sees no plant.
    );
    return Array.isArray(reply.results) ? reply.results.slice(0, PLANTNET_CHOICES).map(choice) : [];
  }

  private async call(path: string, init: RequestInit, answers: Record<number, Json> = {}): Promise<Json> {
    const url = new URL(PLANTNET + path);
    url.searchParams.set("api-key", this.key);
    let response: Response;
    try {
      // Never pass the key along to another address.
      response = await fetch(url, { ...init, redirect: "manual", signal: AbortSignal.timeout(60_000) });
    } catch {
      // The error could include the address, which holds the key.
      throw new BotanyServiceError("plantnet", 0);
    }
    const reply = await response.json<Json | null>().catch(() => null);
    if (response.status === 200 && reply) return reply;
    if (answers[response.status]) return answers[response.status]!;
    throw new BotanyServiceError("plantnet", response.status === 200 ? 0 : response.status);
  }
}

/** Only the parts the app shows, so nothing else Pl@ntNet sends reaches the phone. */
function choice(value: unknown): Json {
  const raw = (value ?? {}) as Json;
  const species = (raw.species ?? {}) as Json;
  const names = Array.isArray(species.commonNames) ? species.commonNames.filter((name) => typeof name === "string").slice(0, 5) : [];
  const images = Array.isArray(raw.images) ? raw.images.map(reference).filter((image) => image !== null).slice(0, 20) : [];
  return {
    score: typeof raw.score === "number" ? raw.score : 0,
    species: { scientificNameWithoutAuthor: String(species.scientificNameWithoutAuthor ?? ""), commonNames: names },
    images,
  };
}

function reference(value: unknown): Json | null {
  const raw = (value ?? {}) as Json;
  const url = ((raw.url ?? {}) as Json).m;
  if (typeof url !== "string" || !url.startsWith(PHOTO_PREFIX)) return null;
  const text = (field: unknown) => (typeof field === "string" ? field.slice(0, 200) : "");
  return { url: { m: url }, author: text(raw.author), license: text(raw.license), organ: text(raw.organ) };
}

// ---- Claude ----

/** The same model and prompts as the app. */
export const CLAUDE_MODEL = "claude-haiku-5-5";

const PROMPT =
  "Identify the one main plant shown here. If there are several photos, they all show that same plant from different " +
  "distances or angles. Ignore other plants in the background. Use details from every photo, such as the overall " +
  "shape, how leaves attach to the branch, both sides of the leaf, flowers and fruit. Name the species when " +
  "you're confident, and otherwise just the genus or family. Don't guess a species to seem precise. Use \"low\" " +
  "confidence when similar plants are easy to confuse with it. Return a list with that one plant, or an empty " +
  "list if you can't recognize it.";

const PICK_PROMPT =
  "Which numbered choice is the user's plant? Compare details you can actually see: overall shape, leaf shape and how " +
  "leaves attach, petal width and shape, stamens, fruit and bark. The reference photos may show different parts " +
  "or growing conditions, so weigh what you know of each species as well. The order of the choices means nothing. " +
  "Judge only from what is large and sharp enough to see in the user's photos. If a part is too small, far away, " +
  "dark or blurry, or isn't shown, treat it as unknown: don't describe it, and don't assume it looks the way the " +
  "chosen species should. Never describe something seen only in a reference photo as if it were on the user's plant. " +
  "Answer 0 if none of them fits. Use \"low\" confidence if the photos don't show what separates the choices. " +
  "In common_name, give the plain English name most people in the United States use for the plant you chose, " +
  "never the scientific name, or leave it empty for 0. " +
  "In reason, give one short sentence in everyday words naming only details clearly visible in the user's photos that decided it. " +
  "If they don't fully settle it, say what couldn't be seen. In next_photo, give one short " +
  "sentence saying which photo of the plant would help most to be sure, or leave it empty if you're already sure.";

export function placeHint(place: string): string {
  const cleaned = place.replace(/\s+/g, " ").trim().slice(0, 80);
  return cleaned
    ? ` The photo may have been taken near ${cleaned}. Use that only as a hint, because gardens often have plants from elsewhere.`
    : "";
}

type Confidence = "low" | "medium" | "high";
export type Plant = { common_name: string; scientific_name: string; confidence: Confidence };
export type Pick = { choice: number; common_name: string; confidence: Confidence; reason: string; next_photo: string };
/** One of Pl@ntNet's choices, with its reference photos. */
export type PickChoice = { name: string; photos: File[] };

const textType = { type: "string" };
const confidence = { type: "string", enum: ["low", "medium", "high"] };
const object = (properties: Record<string, unknown>) => ({
  type: "object",
  properties,
  required: Object.keys(properties),
  additionalProperties: false,
});

/** Asks Claude which plant photos show, on the account the key belongs to. */
export class ClaudePlants {
  private readonly client: Anthropic;

  constructor(key: string, private readonly place: string) {
    this.client = new Anthropic({
      apiKey: key,
      baseURL: "https://api.anthropic.com",
      timeout: 60_000,
      maxRetries: 1,
      logLevel: "off", // Nothing about a request reaches the logs.
      // Never pass the key along to another address.
      fetch: (url, init) => fetch(url, { ...(init as RequestInit), redirect: "manual" }),
    });
  }

  /** Costs nothing: it lists one model. */
  async checkKey(): Promise<void> {
    await this.ask(() => this.client.models.list({ limit: 1 }));
  }

  /** Names the plant without any suggestions. An empty list if Claude doesn't recognize it. */
  async identify(photos: File[]): Promise<Plant[]> {
    const content: Anthropic.ContentBlockParam[] = [...(await images(photos)), { type: "text", text: PROMPT + placeHint(this.place) }];
    const plant = object({ common_name: textType, scientific_name: textType, confidence });
    const answer = await this.answer(content, object({ plants: { type: "array", items: plant } }));
    if (!Array.isArray(answer.plants)) throw new BotanyServiceError("claude", 0);
    return answer.plants.flatMap((value: unknown) => {
      const plant = (value ?? {}) as Json;
      const common = text(plant.common_name);
      const scientific = text(plant.scientific_name);
      return common || scientific ? [{ common_name: common, scientific_name: scientific, confidence: level(plant.confidence) }] : [];
    });
  }

  /** Picks which of Pl@ntNet's choices the photos show, counting from 1, or 0 for none of them. Leaves out Pl@ntNet's scores, so Claude judges the photos. */
  async pick(photos: File[], choices: PickChoice[]): Promise<Pick> {
    const content: Anthropic.ContentBlockParam[] = [{ type: "text", text: "The user's photos, all of the same plant:" }, ...(await images(photos))];
    for (const [index, { name, photos }] of choices.entries()) {
      const label = photos.length === 0 ? " (no reference photo)" : ". Reference photos:";
      content.push({ type: "text", text: `Choice ${index + 1}: ${name}${label}` }, ...(await images(photos)));
    }
    content.push({ type: "text", text: PICK_PROMPT + placeHint(this.place) });
    const schema = object({
      choice: { type: "integer", enum: Array.from({ length: choices.length + 1 }, (_, n) => n) },
      common_name: textType,
      confidence,
      reason: textType,
      next_photo: textType,
    });
    const answer = await this.answer(content, schema);
    const number = answer.choice;
    if (typeof number !== "number" || !Number.isInteger(number) || number < 0 || number > choices.length) throw new BotanyServiceError("claude", 0);
    return {
      choice: number,
      common_name: number === 0 ? "" : text(answer.common_name),
      confidence: level(answer.confidence),
      reason: text(answer.reason),
      next_photo: text(answer.next_photo),
    };
  }

  /** The JSON Claude answered with, only if it gave a complete answer. */
  private async answer(content: Anthropic.ContentBlockParam[], schema: Json): Promise<Json> {
    const message = await this.ask(() =>
      this.client.messages.create({
        model: CLAUDE_MODEL,
        max_tokens: 4096, // Includes the model's thinking.
        messages: [{ role: "user", content }],
        output_config: { effort: "low", format: { type: "json_schema", schema } },
      }),
    );
    // A refusal or a cut-off reply isn't guaranteed to match the format.
    if (message.stop_reason !== "end_turn") throw new BotanyServiceError("claude", 0);
    const reply = message.content.flatMap((block) => (block.type === "text" ? [block.text] : [])).join("");
    try {
      const answer: unknown = JSON.parse(reply);
      if (answer && typeof answer === "object" && !Array.isArray(answer)) return answer as Json;
    } catch {
      // Falls through to the error below.
    }
    throw new BotanyServiceError("claude", 0);
  }

  /** Turns the SDK's errors into ones that hold only a status, since a message could quote the request. */
  private async ask<T>(call: () => Promise<T>): Promise<T> {
    try {
      return await call();
    } catch (e) {
      if (e instanceof Anthropic.APIError) throw new BotanyServiceError("claude", typeof e.status === "number" ? e.status : 0);
      throw e;
    }
  }
}

async function images(photos: File[]): Promise<Anthropic.ImageBlockParam[]> {
  return Promise.all(
    photos.map(async (photo) => ({
      type: "image" as const,
      source: { type: "base64" as const, media_type: "image/jpeg" as const, data: new Uint8Array(await photo.arrayBuffer()).toBase64() },
    })),
  );
}

const text = (value: unknown) => (typeof value === "string" ? value.trim().slice(0, 500) : "");

const level = (value: unknown): Confidence => (value === "high" || value === "medium" ? value : "low");
