import {
  ClaudePlants,
  deleteBotanyKey,
  isBotanyService,
  jpeg,
  keyWorks,
  loadBotanyKey,
  looksLikeKey,
  MAX_CHOICES,
  MAX_PHOTOS,
  MAX_REFERENCES,
  MAX_UPLOAD_BYTES,
  PlantNet,
  saveBotanyKey,
  type BotanyService,
  type PickChoice,
} from "./botany";
import type { ServerEnv } from "./env";
import { readBody, Refusal, refuse, reply } from "./http";

/** Everything under /botany/. The caller has already checked who [sub] is. */
export async function botanyRoute(request: Request, env: ServerEnv, sub: string): Promise<Response> {
  const path = new URL(request.url).pathname;
  switch (`${request.method} ${path}`) {
    case "GET /botany/keys":
      // Decrypts them to be sure they still work, but only says that they're there.
      return reply({
        plantnet: (await loadBotanyKey(env, sub, "plantnet")) !== null,
        claude: (await loadBotanyKey(env, sub, "claude")) !== null,
      });

    case "PUT /botany/keys": {
      const { service, key } = await readBody(request);
      if (!isBotanyService(service) || !looksLikeKey(service, key)) return refuse(400, "bad_request");
      if (!(await keyWorks(service, key))) return refuse(400, "invalid_key");
      await saveBotanyKey(env, sub, service, key);
      return reply({ ok: true });
    }

    case "POST /botany/plantnet": {
      const form = await readForm(request);
      const plantNet = new PlantNet(await key(env, sub, "plantnet"));
      return reply({ results: await plantNet.identify(await photos(form, "images", 1, MAX_PHOTOS)) });
    }

    case "POST /botany/claude/identify": {
      const form = await readForm(request);
      const claude = new ClaudePlants(await key(env, sub, "claude"), place(form));
      return reply({ plants: await claude.identify(await photos(form, "images", 1, MAX_PHOTOS)) });
    }

    case "POST /botany/claude/pick": {
      const form = await readForm(request);
      const claude = new ClaudePlants(await key(env, sub, "claude"), place(form));
      return reply(await claude.pick(await photos(form, "images", 1, MAX_PHOTOS), await choices(form)));
    }
  }

  const [, service] = path.match(/^\/botany\/keys\/([a-z]+)$/) ?? [];
  if (request.method === "DELETE" && isBotanyService(service)) {
    await deleteBotanyKey(env, sub, service);
    return reply({ ok: true });
  }
  return refuse(404, "not_found");
}

async function key(env: ServerEnv, sub: string, service: BotanyService): Promise<string> {
  const saved = await loadBotanyKey(env, sub, service);
  if (saved === null) throw new Refusal(409, "no_key");
  return saved;
}

/** The photos come as multipart form data, so they needn't be encoded twice. The size must be given up front. */
async function readForm(request: Request): Promise<FormData> {
  const length = Number(request.headers.get("Content-Length") ?? NaN);
  if (!Number.isInteger(length) || length <= 0) throw new Refusal(411, "length_required");
  if (length > MAX_UPLOAD_BYTES) throw new Refusal(413, "too_large");
  if (!request.headers.get("Content-Type")?.startsWith("multipart/form-data")) throw new Refusal(400, "bad_request");
  try {
    return await request.formData();
  } catch {
    throw new Refusal(400, "bad_request");
  }
}

async function photos(form: FormData, field: string, least: number, most: number): Promise<File[]> {
  const files = form.getAll(field);
  if (files.length < least || files.length > most) throw new Refusal(400, "bad_request");
  return Promise.all(files.map(jpeg));
}

/** Where the phone is, as a hint. Optional. */
function place(form: FormData): string {
  const value = form.get("place") ?? "";
  if (typeof value !== "string" || value.length > 200) throw new Refusal(400, "bad_request");
  return value;
}

/** Each choice is a "choice" field with its name, in order, and its reference photos are "reference1", "reference2" and so on. */
async function choices(form: FormData): Promise<PickChoice[]> {
  const names = form.getAll("choice");
  if (names.length < 1 || names.length > MAX_CHOICES) throw new Refusal(400, "bad_request");
  for (const field of form.keys()) {
    const number = field.match(/^reference(\d+)$/)?.[1];
    if (number !== undefined && !(Number(number) >= 1 && Number(number) <= names.length)) throw new Refusal(400, "bad_request");
  }
  return Promise.all(
    names.map(async (name, index) => {
      if (typeof name !== "string" || !name.trim() || name.length > 200) throw new Refusal(400, "bad_request");
      return { name: name.trim(), photos: await photos(form, `reference${index + 1}`, 0, MAX_REFERENCES) };
    }),
  );
}
