import { env, exports } from "cloudflare:workers";
import { generateKeyPair, SignJWT } from "jose";
import { afterEach, expect, test, vi } from "vitest";

afterEach(() => vi.restoreAllMocks());

// In its own file, because the server keeps Google's keys once it has them.
test("says to try again, not that the login is bad, when Google's keys can't be fetched", async () => {
  vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("down", { status: 500 }));
  const log = vi.spyOn(console, "error").mockImplementation(() => {});
  const idToken = await new SignJWT({ sub: "allowed-1", nonce: "n", aud: env.GOOGLE_CLIENT_ID, iss: "https://accounts.google.com" })
    .setProtectedHeader({ alg: "RS256", kid: "google" }).setIssuedAt().setExpirationTime("1h")
    .sign((await generateKeyPair("RS256")).privateKey);
  const response = await exports.default.fetch(new Request("https://server.test/auth/google", { method: "POST", body: JSON.stringify({ idToken }) }));
  expect(response.status).toBe(503);
  expect(await response.json()).toEqual({ error: "try_again" });
  expect(JSON.stringify(log.mock.calls)).not.toContain(idToken);
});
