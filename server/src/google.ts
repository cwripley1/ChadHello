import { createRemoteJWKSet, errors, jwtVerify } from "jose";

// Keeps Google's public keys between requests and fetches them again when they change.
const googleKeys = createRemoteJWKSet(new URL("https://www.googleapis.com/oauth2/v3/certs"));

/**
 * Returns who a Google ID token belongs to, or null if it's forged, expired or meant for another app.
 * Throws if Google's keys can't be fetched. The caller must still use up the nonce.
 */
export async function verifyGoogleToken(token: string, clientId: string): Promise<{ sub: string; nonce: string } | null> {
  try {
    const { payload } = await jwtVerify(token, googleKeys, {
      algorithms: ["RS256"],
      issuer: ["https://accounts.google.com", "accounts.google.com"],
      audience: clientId,
      requiredClaims: ["sub", "exp", "iat", "nonce"],
    });
    const { sub, nonce } = payload;
    return typeof sub === "string" && sub !== "" && typeof nonce === "string" ? { sub, nonce } : null;
  } catch (e) {
    if (
      e instanceof errors.JWTClaimValidationFailed ||
      e instanceof errors.JWTExpired ||
      e instanceof errors.JWTInvalid ||
      e instanceof errors.JWSInvalid ||
      e instanceof errors.JWSSignatureVerificationFailed ||
      e instanceof errors.JWKSNoMatchingKey ||
      e instanceof errors.JOSEAlgNotAllowed ||
      e instanceof errors.JOSENotSupported
    ) {
      return null;
    }
    throw e;
  }
}
