import crypto from "node:crypto";

const GOOGLE_CERTS_URL =
  "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com";

export class AuthError extends Error {
  constructor(message = "Authentification Google requise.") {
    super(message);
    this.name = "AuthError";
    this.code = "UNAUTHORIZED";
    this.statusCode = 401;
  }
}

function decodeBase64Url(segment) {
  return Buffer.from(segment, "base64url");
}

function parseJsonSegment(segment) {
  try {
    return JSON.parse(decodeBase64Url(segment).toString("utf8"));
  } catch {
    throw new AuthError("Jeton d'authentification invalide.");
  }
}

export function createFirebaseAuthVerifier(projectId, fetchImpl = globalThis.fetch) {
  let cachedCerts = null;
  let cacheExpiresAtMs = 0;

  async function getPublicCerts(forceRefresh = false) {
    if (!forceRefresh && cachedCerts && Date.now() < cacheExpiresAtMs) {
      return cachedCerts;
    }
    const response = await fetchImpl(GOOGLE_CERTS_URL, {
      method: "GET",
      signal: AbortSignal.timeout(10000),
    });
    if (!response.ok) {
      throw new AuthError("Impossible de vérifier la signature du jeton Firebase.");
    }
    const cacheControl = response.headers.get("cache-control") || "";
    const maxAgeMatch = cacheControl.match(/max-age=(\d+)/i);
    const maxAgeSeconds = maxAgeMatch ? Number.parseInt(maxAgeMatch[1], 10) : 3600;
    cachedCerts = await response.json();
    cacheExpiresAtMs = Date.now() + Math.max(60, maxAgeSeconds) * 1000;
    return cachedCerts;
  }

  return async function verifyAuthorizationHeader(authHeader) {
    if (typeof authHeader !== "string" || !authHeader.startsWith("Bearer ")) {
      throw new AuthError("Connectez-vous avec Google pour effectuer un abonnement.");
    }
    const token = authHeader.slice(7).trim();
    const parts = token.split(".");
    if (parts.length !== 3) {
      throw new AuthError("Format de jeton Firebase invalide.");
    }

    const header = parseJsonSegment(parts[0]);
    const payload = parseJsonSegment(parts[1]);
    if (header?.alg !== "RS256" || typeof header?.kid !== "string" || !header.kid) {
      throw new AuthError("Algorithme ou identifiant de clé Firebase invalide.");
    }

    let certs = await getPublicCerts(false);
    let certPem = certs?.[header.kid];
    if (!certPem) {
      certs = await getPublicCerts(true);
      certPem = certs?.[header.kid];
    }
    if (!certPem) {
      throw new AuthError("Clé de signature Firebase introuvable.");
    }

    const signedData = Buffer.from(`${parts[0]}.${parts[1]}`, "utf8");
    const signature = decodeBase64Url(parts[2]);
    const verifier = crypto.createVerify("RSA-SHA256");
    verifier.update(signedData);
    verifier.end();
    if (!verifier.verify(certPem, signature)) {
      throw new AuthError("Signature du jeton Firebase invalide.");
    }

    const nowSec = Math.floor(Date.now() / 1000);
    const expectedIssuer = `https://securetoken.google.com/${projectId}`;
    if (payload?.iss !== expectedIssuer) {
      throw new AuthError("Émetteur du jeton Firebase incorrect.");
    }
    if (payload?.aud !== projectId) {
      throw new AuthError("Audience du jeton Firebase incorrecte.");
    }
    if (typeof payload?.exp !== "number" || payload.exp <= nowSec) {
      throw new AuthError("Votre session Google a expiré. Reconnectez-vous.");
    }
    if (typeof payload?.iat !== "number" || payload.iat > nowSec + 60) {
      throw new AuthError("Date d'émission du jeton Firebase invalide.");
    }
    if (typeof payload?.sub !== "string" || !/^[a-zA-Z0-9_-]{1,128}$/.test(payload.sub)) {
      throw new AuthError("Identifiant utilisateur Firebase invalide.");
    }

    return {
      uid: payload.sub,
      email: typeof payload.email === "string" ? payload.email : null,
      emailVerified: Boolean(payload.email_verified),
    };
  };
}
