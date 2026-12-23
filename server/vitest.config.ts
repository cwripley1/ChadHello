import { cloudflareTest, readD1Migrations } from "@cloudflare/vitest-plugin";
import { randomBytes } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
import { parseEnv } from "node:util";
import { defineConfig } from "vitest/config";

// Only for test/plaid-live.test.ts, which is skipped without them.
const local = existsSync(".dev.vars") ? parseEnv(readFileSync(".dev.vars", "utf8")) : {};

export default defineConfig({
  plugins: [
    cloudflareTest(async () => ({
      wrangler: { configPath: "./wrangler.jsonc" },
      miniflare: {
        bindings: {
          ALLOWED_SUBS: "allowed-1, allowed-2",
          TOKEN_KEYS: `1:${randomBytes(32).toString("base64")}`,
          TEST_PLAID_CLIENT_ID: local.TEST_PLAID_CLIENT_ID ?? "",
          TEST_PLAID_SECRET: local.TEST_PLAID_SECRET ?? "",
          TEST_MIGRATIONS: await readD1Migrations("./migrations"),
        },
      },
    })),
  ],
  test: { setupFiles: ["./test/setup.ts"] },
});
