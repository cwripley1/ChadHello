export const MAX_BODY = 10_000;

export const reply = (body: unknown, status = 200) => Response.json(body, { status, headers: { "Cache-Control": "no-store" } });
export const refuse = (status: number, error: string) => reply({ error }, status);

/** Throw this from anywhere to answer the request with an error. */
export class Refusal extends Error {
  constructor(readonly status: number, readonly error: string) {
    super(error);
    this.name = "Refusal";
  }
}

/** The JSON object in a request, or an empty one if there isn't one. */
export async function readBody(request: Request): Promise<Record<string, unknown>> {
  if (Number(request.headers.get("Content-Length") ?? 0) > MAX_BODY) return {};
  try {
    return (await request.json<Record<string, unknown> | null>()) ?? {};
  } catch {
    return {};
  }
}
