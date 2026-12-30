import { expect, test } from "vitest";
import { decrypt, encrypt } from "../src/encryption";

const newKey = () => crypto.getRandomValues(new Uint8Array(32)).toBase64();

test("needs a good encryption key", async () => {
  for (const missing of [undefined, "", " "]) await expect(encrypt(missing, ["a"], "text")).rejects.toThrow("TokenKeysMissing");
  for (const bad of ["1:short", newKey(), `1:${newKey()},1:${newKey()}`, `0:${newKey()}`, `1:${newKey()},`]) {
    await expect(encrypt(bad, ["a"], "text")).rejects.toThrow("TokenKeysInvalid");
  }
});

test("encrypting the same text twice looks different", async () => {
  const tokenKeys = `1:${newKey()}`;
  expect(await encrypt(tokenKeys, ["a"], "same")).not.toBe(await encrypt(tokenKeys, ["a"], "same"));
});

test("any change to a saved value is noticed", async () => {
  const tokenKeys = `1:${newKey()}`;
  const saved = await encrypt(tokenKeys, ["a", "b"], "héllo");
  expect(await decrypt(tokenKeys, ["a", "b"], saved)).toBe("héllo");
  const at = (index: number) => saved.slice(0, index) + (saved[index] === "A" ? "B" : "A") + saved.slice(index + 1);
  for (const changed of [at(2), at(20), at(saved.length - 3), saved.slice(0, 12), "", "1.", "hello"]) {
    await expect(decrypt(tokenKeys, ["a", "b"], changed), changed).rejects.toThrow("DecryptionFailed");
  }
  for (const context of [["a"], ["b", "a"], ["ab"], ["a", "b", ""]]) {
    await expect(decrypt(tokenKeys, context, saved)).rejects.toThrow("DecryptionFailed");
  }
  await expect(decrypt(`1:${newKey()}`, ["a", "b"], saved)).rejects.toThrow("DecryptionFailed");
});

test("a new key takes over while the old one still reads old values", async () => {
  const first = `1:${newKey()}`;
  const second = `2:${newKey()}`;
  const old = await encrypt(first, ["a"], "old");
  const both = `${second}, ${first}`;
  expect(await decrypt(both, ["a"], old)).toBe("old");
  const fresh = await encrypt(both, ["a"], "new");
  expect(fresh).toMatch(/^2\./);
  expect(await decrypt(second, ["a"], fresh)).toBe("new");
  await expect(decrypt(second, ["a"], old)).rejects.toThrow("TokenKeyRetired");
});
