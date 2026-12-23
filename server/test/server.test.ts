import { exports } from "cloudflare:workers";
import { expect, test } from "vitest";

const call = (method: string, path: string) => exports.default.fetch(new Request(`https://server.test${path}`, { method }));

test("health check answers", async () => {
  const response = await call("GET", "/health");
  expect(response.status).toBe(200);
  expect(await response.json()).toEqual({ ok: true });
});

test("anything else is not found", async () => {
  expect((await call("GET", "/")).status).toBe(404);
  expect((await call("POST", "/health")).status).toBe(404);
});
