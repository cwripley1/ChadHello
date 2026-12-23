const IV_BYTES = 12;

/** TOKEN_KEYS is missing or wrong, or a saved value can't be decrypted. The name is logged, so it says which. */
export class EncryptionError extends Error {
  constructor(name: "TokenKeysMissing" | "TokenKeysInvalid" | "TokenKeyRetired" | "DecryptionFailed") {
    super(name);
    this.name = name;
  }
}

/**
 * Encrypts text as "<key number>.<base64url>". [context] says what the value is and whose.
 * Decrypting needs the same context, so a value copied to another row is useless there.
 */
export async function encrypt(tokenKeys: string | undefined, context: string[], text: string): Promise<string> {
  const keys = parseKeys(tokenKeys);
  const version = Math.max(...keys.keys());
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES));
  const sealed = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv, additionalData: bind(version, context) },
    await importKey(keys.get(version)!),
    new TextEncoder().encode(text),
  );
  const bytes = new Uint8Array(IV_BYTES + sealed.byteLength);
  bytes.set(iv);
  bytes.set(new Uint8Array(sealed), IV_BYTES);
  return `${version}.${bytes.toBase64({ alphabet: "base64url", omitPadding: true })}`;
}

export async function decrypt(tokenKeys: string | undefined, context: string[], saved: string): Promise<string> {
  const keys = parseKeys(tokenKeys);
  const [, number, sealed] = saved.match(/^(\d+)\.([\w-]+)$/) ?? [];
  if (!number || !sealed) throw new EncryptionError("DecryptionFailed");
  const version = Number(number);
  const key = keys.get(version);
  if (!key) throw new EncryptionError("TokenKeyRetired");
  try {
    const bytes = Uint8Array.fromBase64(sealed, { alphabet: "base64url" });
    const text = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: bytes.slice(0, IV_BYTES), additionalData: bind(version, context) },
      await importKey(key),
      bytes.slice(IV_BYTES),
    );
    return new TextDecoder().decode(text);
  } catch {
    throw new EncryptionError("DecryptionFailed");
  }
}

function parseKeys(tokenKeys: string | undefined): Map<number, Uint8Array<ArrayBuffer>> {
  if (!tokenKeys?.trim()) throw new EncryptionError("TokenKeysMissing");
  const keys = new Map<number, Uint8Array<ArrayBuffer>>();
  for (const entry of tokenKeys.split(",")) {
    const [, number, key] = entry.trim().match(/^([1-9]\d{0,3}):([A-Za-z0-9+/]{43}=)$/) ?? [];
    if (!number || !key || keys.has(Number(number))) throw new EncryptionError("TokenKeysInvalid");
    keys.set(Number(number), Uint8Array.fromBase64(key));
  }
  return keys;
}

const importKey = (key: Uint8Array<ArrayBuffer>) => crypto.subtle.importKey("raw", key, "AES-GCM", false, ["encrypt", "decrypt"]);

// JSON keeps the parts apart, so no two contexts can come out the same.
const bind = (version: number, context: string[]) => new TextEncoder().encode(JSON.stringify([version, ...context]));
