/** The Worker secrets, which the generated types don't know. Each is missing until someone sets it. */
export type ServerEnv = Env & {
  /** Google account IDs that may always sign in, even when the server is full, separated by commas. */
  ALLOWED_SUBS?: string;
  /** The encryption keys, like "1:<base64>" or "1:<base64>,2:<base64>". The highest number encrypts. */
  TOKEN_KEYS?: string;
};
