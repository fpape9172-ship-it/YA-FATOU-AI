/**
 * Strict Firebase App Check RS256 JWT verification using Web Crypto API.
 * Enforces algorithm, header type, issuer, audience, subject (exact Android App ID),
 * expiration, not-before, issued-at, and non-empty jti for replay protection.
 *
 * Tokens are NEVER logged or echoed in error payloads.
 */

const DEFAULT_JWKS_URL = "https://firebaseappcheck.googleapis.com/v1/jwks";
const JWKS_CACHE_TTL_MS = 6 * 60 * 60 * 1000; // 6 hours
const CLOCK_SKEW_SECONDS = 30;
const DUMMY_ERROR_TOKEN = "eyJlcnJvciI6IlVOS05PV05fRVJST1IifQ==";

let memoryJwksCache = {
  url: null,
  expiresAtMs: 0,
  keysByKid: new Map()
};

export function resetJwksCacheForTest() {
  memoryJwksCache = {
    url: null,
    expiresAtMs: 0,
    keysByKid: new Map()
  };
}

export class AppCheckVerificationError extends Error {
  constructor(status, code, message, detail = "") {
    super(message);
    this.name = "AppCheckVerificationError";
    this.status = status;
    this.code = code;
    this.detail = detail;
  }
}

function base64UrlToUint8Array(input) {
  if (typeof input !== "string" || input.length === 0) {
    throw new Error("Empty base64url segment");
  }
  const normalized = input.replace(/-/g, "+").replace(/_/g, "/");
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(normalized)) {
    throw new Error("Invalid base64url characters");
  }
  const padLen = (4 - (normalized.length % 4)) % 4;
  const padded = normalized + "=".repeat(padLen);
  const binary = atob(padded);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function decodeJwtJsonSegment(segment) {
  const bytes = base64UrlToUint8Array(segment);
  const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  const parsed = JSON.parse(text);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("JWT segment must be a JSON object");
  }
  return parsed;
}

function parseMaxAgeMs(cacheControlHeader) {
  if (!cacheControlHeader) return JWKS_CACHE_TTL_MS;
  const match = /max-age\s*=\s*(\d+)/i.exec(cacheControlHeader);
  if (!match) return JWKS_CACHE_TTL_MS;
  const seconds = Number(match[1]);
  if (!Number.isFinite(seconds) || seconds <= 0) return 60_000;
  return Math.min(seconds * 1000, JWKS_CACHE_TTL_MS);
}

async function importRsaKeyFromJwk(jwk) {
  return crypto.subtle.importKey(
    "jwk",
    jwk,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"]
  );
}

function validateAllowedJwksUrl(rawUrl) {
  let parsed;
  try {
    parsed = new URL(rawUrl || DEFAULT_JWKS_URL);
  } catch {
    throw new AppCheckVerificationError(500, "APP_CHECK_CONFIG_ERROR", "Configuration JWKS invalide.");
  }
  if (parsed.protocol !== "https:" || parsed.hostname !== "firebaseappcheck.googleapis.com") {
    throw new AppCheckVerificationError(500, "APP_CHECK_CONFIG_ERROR", "Hôte JWKS non autorisé.");
  }
  return parsed.toString();
}

async function fetchJwksKeys(jwksUrl, fetchImpl, forceRefresh = false) {
  const safeUrl = validateAllowedJwksUrl(jwksUrl);
  const nowMs = Date.now();
  if (
    !forceRefresh &&
    memoryJwksCache.url === safeUrl &&
    memoryJwksCache.expiresAtMs > nowMs &&
    memoryJwksCache.keysByKid.size > 0
  ) {
    return memoryJwksCache.keysByKid;
  }

  let response;
  const cacheStorage = typeof caches !== "undefined" && caches?.default ? caches.default : null;
  const cacheKey = new Request(safeUrl, { method: "GET" });

  if (!forceRefresh && cacheStorage) {
    const cached = await cacheStorage.match(cacheKey);
    if (cached && cached.ok) {
      response = cached;
    }
  }

  if (!response) {
    response = await fetchImpl(safeUrl, {
      method: "GET",
      headers: { Accept: "application/json" }
    });
    if (!response.ok) {
      throw new AppCheckVerificationError(
        503,
        "APP_CHECK_JWKS_UNAVAILABLE",
        "Impossible de vérifier la sécurité App Check actuellement. Réessayez.",
        `jwks_http_${response.status}`
      );
    }
    if (cacheStorage) {
      try {
        await cacheStorage.put(cacheKey, response.clone());
      } catch {
        // Non-fatal in runtimes without writable default cache
      }
    }
  }

  let jwksJson;
  try {
    jwksJson = await response.json();
  } catch {
    throw new AppCheckVerificationError(
      503,
      "APP_CHECK_JWKS_INVALID",
      "Clés publiques App Check illisibles.",
      "jwks_parse_error"
    );
  }

  if (!jwksJson || !Array.isArray(jwksJson.keys) || jwksJson.keys.length === 0) {
    throw new AppCheckVerificationError(
      503,
      "APP_CHECK_JWKS_EMPTY",
      "Aucune clé publique App Check disponible.",
      "jwks_empty"
    );
  }

  const keysByKid = new Map();
  for (const jwk of jwksJson.keys) {
    if (
      jwk &&
      jwk.kty === "RSA" &&
      typeof jwk.kid === "string" &&
      jwk.kid.length > 0 &&
      typeof jwk.n === "string" &&
      typeof jwk.e === "string" &&
      (!jwk.alg || jwk.alg === "RS256")
    ) {
      try {
        const cryptoKey = await importRsaKeyFromJwk(jwk);
        keysByKid.set(jwk.kid, cryptoKey);
      } catch {
        // Skip malformed individual key
      }
    }
  }

  if (keysByKid.size === 0) {
    throw new AppCheckVerificationError(
      503,
      "APP_CHECK_JWKS_EMPTY",
      "Aucune clé RS256 valide trouvée dans les clés App Check."
    );
  }

  const ttlMs = parseMaxAgeMs(response.headers?.get?.("cache-control"));
  memoryJwksCache = {
    url: safeUrl,
    expiresAtMs: nowMs + ttlMs,
    keysByKid
  };
  return keysByKid;
}

/**
 * Verifies a Firebase App Check JWT and returns sanitized claims.
 * Rejects:
 * - missing / blank / whitespace / dummy UNKNOWN_ERROR tokens -> 401
 * - malformed / invalid signature / wrong alg or typ / expired / future nbf or iat / missing jti -> 401
 * - wrong iss / aud / sub (project or Android app mismatch) -> 403
 */
export async function verifyFirebaseAppCheckToken(token, config, options = {}) {
  const fetchImpl = options.fetchImpl ?? fetch;
  const nowSeconds = options.nowSeconds ?? Math.floor(Date.now() / 1000);
  const projectNumber = String(config?.FIREBASE_PROJECT_NUMBER ?? "").trim();
  const appId = String(config?.FIREBASE_APP_ID ?? "").trim();
  const jwksUrl = config?.APP_CHECK_JWKS_URL || DEFAULT_JWKS_URL;

  if (!projectNumber || !appId) {
    throw new AppCheckVerificationError(
      500,
      "APP_CHECK_CONFIG_ERROR",
      "Configuration serveur App Check incomplète."
    );
  }

  if (typeof token !== "string") {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_MISSING",
      "Jeton de sécurité Firebase App Check manquant."
    );
  }

  const trimmed = token.trim();
  if (!trimmed || /\s/.test(trimmed) || trimmed === DUMMY_ERROR_TOKEN) {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_INVALID",
      "Jeton de sécurité Firebase App Check invalide."
    );
  }

  const parts = trimmed.split(".");
  if (parts.length !== 3 || parts.some((p) => p.length === 0)) {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_MALFORMED",
      "Format du jeton Firebase App Check invalide."
    );
  }

  let header;
  let payload;
  let signatureBytes;
  try {
    header = decodeJwtJsonSegment(parts[0]);
    payload = decodeJwtJsonSegment(parts[1]);
    signatureBytes = base64UrlToUint8Array(parts[2]);
  } catch {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_MALFORMED",
      "Contenu du jeton Firebase App Check illisible."
    );
  }

  if (header.alg !== "RS256" || header.typ !== "JWT") {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_INVALID_ALG",
      "Algorithme ou type de jeton App Check non autorisé."
    );
  }

  if (typeof header.kid !== "string" || header.kid.trim().length === 0) {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_MISSING_KID",
      "Identifiant de clé App Check (kid) manquant."
    );
  }

  let keysByKid = await fetchJwksKeys(jwksUrl, fetchImpl, false);
  let publicKey = keysByKid.get(header.kid);
  if (!publicKey) {
    // Handle key rotation by forcing a single JWKS refresh
    keysByKid = await fetchJwksKeys(jwksUrl, fetchImpl, true);
    publicKey = keysByKid.get(header.kid);
  }
  if (!publicKey) {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_UNKNOWN_KID",
      "Clé de signature Firebase App Check inconnue."
    );
  }

  const signedData = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  const signatureValid = await crypto.subtle.verify(
    "RSASSA-PKCS1-v1_5",
    publicKey,
    signatureBytes,
    signedData
  );
  if (!signatureValid) {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_BAD_SIGNATURE",
      "Signature du jeton Firebase App Check invalide."
    );
  }

  // Time claims validation
  if (typeof payload.exp !== "number" || !Number.isFinite(payload.exp)) {
    throw new AppCheckVerificationError(401, "APP_CHECK_INVALID_EXP", "Expiration App Check invalide.");
  }
  if (payload.exp <= nowSeconds - CLOCK_SKEW_SECONDS) {
    throw new AppCheckVerificationError(401, "APP_CHECK_EXPIRED", "Jeton Firebase App Check expiré.");
  }
  if (payload.nbf !== undefined) {
    if (typeof payload.nbf !== "number" || !Number.isFinite(payload.nbf)) {
      throw new AppCheckVerificationError(401, "APP_CHECK_INVALID_NBF", "Horodatage nbf App Check invalide.");
    }
    if (payload.nbf > nowSeconds + CLOCK_SKEW_SECONDS) {
      throw new AppCheckVerificationError(401, "APP_CHECK_NOT_YET_VALID", "Jeton App Check pas encore valide.");
    }
  }
  if (payload.iat !== undefined) {
    if (typeof payload.iat !== "number" || !Number.isFinite(payload.iat)) {
      throw new AppCheckVerificationError(401, "APP_CHECK_INVALID_IAT", "Horodatage iat App Check invalide.");
    }
    if (payload.iat > nowSeconds + CLOCK_SKEW_SECONDS) {
      throw new AppCheckVerificationError(401, "APP_CHECK_INVALID_IAT", "Horodatage d’émission App Check incohérent.");
    }
  }

  // Project and Android app identity validation
  const expectedIssuer = `https://firebaseappcheck.googleapis.com/${projectNumber}`;
  if (payload.iss !== expectedIssuer) {
    throw new AppCheckVerificationError(
      403,
      "APP_CHECK_WRONG_ISSUER",
      "Émetteur Firebase App Check non autorisé."
    );
  }

  const expectedAudience = `projects/${projectNumber}`;
  const audList = Array.isArray(payload.aud)
    ? payload.aud
    : typeof payload.aud === "string"
      ? [payload.aud]
      : [];
  if (!audList.includes(expectedAudience)) {
    throw new AppCheckVerificationError(
      403,
      "APP_CHECK_WRONG_AUDIENCE",
      "Audience Firebase App Check non autorisée."
    );
  }

  if (payload.sub !== appId) {
    throw new AppCheckVerificationError(
      403,
      "APP_CHECK_WRONG_APP",
      "Application Firebase App Check non autorisée."
    );
  }

  if (typeof payload.jti !== "string" || payload.jti.trim().length === 0 || payload.jti.length > 256) {
    throw new AppCheckVerificationError(
      401,
      "APP_CHECK_MISSING_JTI",
      "Identifiant anti-rejeu (jti) manquant dans le jeton App Check."
    );
  }

  return {
    iss: payload.iss,
    aud: audList,
    sub: payload.sub,
    jti: payload.jti.trim(),
    exp: Math.floor(payload.exp),
    iat: typeof payload.iat === "number" ? Math.floor(payload.iat) : nowSeconds
  };
}
