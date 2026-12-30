import {
  AppCheckVerificationError,
  verifyFirebaseAppCheckToken
} from "./appCheck.js";
import { ImageGuardDurableObject } from "./durableObject.js";
import {
  FLUX_2_KLEIN_MODEL,
  MAX_DIMENSION_PX,
  MAX_PROMPT_LENGTH,
  MAX_REFERENCE_IMAGE_BYTES,
  buildFlux2KleinMultipart,
  detectImageMimeFromMagicBytes,
  estimateOperationNeurons,
  normalizeFluxDimension,
  parseFlux2KleinResponse
} from "./fluxClient.js";

export { ImageGuardDurableObject };

const DEVICE_ID_REGEX = /^[A-Za-z0-9_-]{16,128}$/;
const MAX_REQUEST_BODY_BYTES = 2 * 1024 * 1024; // 2 MiB hard cap before buffering
const GUARD_SINGLETON_NAME = "yafatou-global-image-guard-v1";

function baseSecurityHeaders(extra = {}) {
  return {
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "no-referrer",
    ...extra
  };
}

function jsonError(status, code, message, options = {}) {
  const {
    detail = "",
    retryAfterSeconds = 0,
    scope = "server",
    resetAtUtc = null,
    quota = null
  } = options;
  const headers = baseSecurityHeaders({ "Content-Type": "application/json; charset=utf-8" });
  if (retryAfterSeconds > 0) {
    headers["Retry-After"] = String(Math.ceil(retryAfterSeconds));
  }
  if (quota) {
    headers["X-Quota-Limit"] = String(quota.limit);
    headers["X-Quota-Remaining"] = String(quota.remaining);
    if (quota.resetAtUtc) headers["X-Quota-Reset-Utc"] = String(quota.resetAtUtc);
  }
  return new Response(
    JSON.stringify({
      error: {
        code,
        scope,
        message,
        detail: detail || undefined,
        retryAfterSeconds: retryAfterSeconds > 0 ? Math.ceil(retryAfterSeconds) : 0,
        resetAtUtc: resetAtUtc || undefined
      }
    }),
    { status, headers }
  );
}

async function sha256Hex(value) {
  const data = new TextEncoder().encode(value);
  const digest = await crypto.subtle.digest("SHA-256", data);
  const bytes = new Uint8Array(digest);
  let out = "";
  for (let i = 0; i < bytes.length; i++) {
    out += bytes[i].toString(16).padStart(2, "0");
  }
  return out;
}

function getGuardStub(env) {
  const id = env.IMAGE_GUARD.idFromName(GUARD_SINGLETON_NAME);
  return env.IMAGE_GUARD.get(id);
}

async function callGuard(env, path, payload) {
  const stub = getGuardStub(env);
  const response = await stub.fetch(`https://image-guard.internal${path}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload)
  });
  const data = await response.json();
  return { status: response.status, data };
}

async function readBoundedMultipartForm(request) {
  const contentType = (request.headers.get("content-type") || "").toLowerCase();
  if (!contentType.includes("multipart/form-data")) {
    throw new RequestValidationError(
      415,
      "UNSUPPORTED_CONTENT_TYPE",
      "Le corps de la requête doit être au format multipart/form-data."
    );
  }

  const contentLengthHeader = request.headers.get("content-length");
  if (contentLengthHeader !== null) {
    const declaredLen = Number(contentLengthHeader);
    if (Number.isFinite(declaredLen) && declaredLen > MAX_REQUEST_BODY_BYTES) {
      throw new RequestValidationError(
        413,
        "PAYLOAD_TOO_LARGE",
        "La requête ou l’image de référence dépasse la taille maximale autorisée (1,5 Mo)."
      );
    }
  }

  // Enforce hard byte cap even when Content-Length is missing or chunked
  const reader = request.body?.getReader?.();
  if (!reader) {
    throw new RequestValidationError(400, "EMPTY_BODY", "Requête vide.");
  }

  const chunks = [];
  let totalBytes = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    totalBytes += value.byteLength;
    if (totalBytes > MAX_REQUEST_BODY_BYTES) {
      try {
        await reader.cancel();
      } catch {
        // Ignore cancel failure
      }
      throw new RequestValidationError(
        413,
        "PAYLOAD_TOO_LARGE",
        "La requête ou l’image de référence dépasse la taille maximale autorisée (1,5 Mo)."
      );
    }
    chunks.push(value);
  }

  const merged = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.byteLength;
  }

  const boundedRequest = new Request("https://local.invalid/upload", {
    method: "POST",
    headers: { "Content-Type": request.headers.get("content-type") || "" },
    body: merged
  });

  try {
    return await boundedRequest.formData();
  } catch {
    throw new RequestValidationError(
      400,
      "INVALID_MULTIPART",
      "Formulaire multipart/form-data illisible."
    );
  }
}

class RequestValidationError extends Error {
  constructor(status, code, message) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

export async function handleWorkerRequest(request, env, options = {}) {
  const url = new URL(request.url);
  const nowMs = options.nowMs ?? Date.now();
  const fetchImpl = options.fetchImpl ?? fetch;

  if (url.pathname === "/health" && request.method === "GET") {
    return new Response(
      JSON.stringify({
        ok: true,
        service: "yafatou-ai-image-worker",
        model: env.FLUX_MODEL || FLUX_2_KLEIN_MODEL,
        mode: "choice_b_unified_flux_2_klein_4b"
      }),
      {
        status: 200,
        headers: baseSecurityHeaders({ "Content-Type": "application/json; charset=utf-8" })
      }
    );
  }

  if (url.pathname !== "/v1/images/generate") {
    return jsonError(404, "NOT_FOUND", "Point de terminaison introuvable.");
  }

  if (request.method !== "POST") {
    return jsonError(405, "METHOD_NOT_ALLOWED", "Méthode HTTP non autorisée.");
  }

  // 1. Validate Firebase App Check JWT strictly BEFORE touching DO or Workers AI
  const rawAppCheckToken = request.headers.get("x-firebase-appcheck");
  let appCheckClaims;
  try {
    appCheckClaims = await verifyFirebaseAppCheckToken(rawAppCheckToken, env, {
      fetchImpl,
      nowSeconds: Math.floor(nowMs / 1000)
    });
  } catch (err) {
    if (err instanceof AppCheckVerificationError) {
      return jsonError(err.status, err.code, err.message, {
        detail: err.detail,
        scope: "app_check"
      });
    }
    return jsonError(500, "APP_CHECK_ERROR", "Erreur de vérification Firebase App Check.", {
      scope: "app_check"
    });
  }

  // 2. Validate anonymous installation ID header
  const deviceId = (request.headers.get("x-yafatou-device-id") || "").trim();
  if (!DEVICE_ID_REGEX.test(deviceId)) {
    return jsonError(
      400,
      "INVALID_DEVICE_ID",
      "Identifiant d’installation invalide ou manquant.",
      { scope: "request" }
    );
  }

  // 3. Parse and validate bounded multipart form BEFORE reserving quota/Neurons
  let form;
  try {
    form = await readBoundedMultipartForm(request);
  } catch (err) {
    if (err instanceof RequestValidationError) {
      return jsonError(err.status, err.code, err.message, { scope: "request" });
    }
    return jsonError(400, "INVALID_REQUEST", "Requête invalide.", { scope: "request" });
  }

  const rawPrompt = form.get("prompt");
  if (typeof rawPrompt !== "string") {
    return jsonError(400, "INVALID_PROMPT", "La description de l’image est requise.", { scope: "request" });
  }
  const prompt = rawPrompt.trim();
  if (prompt.length === 0 || prompt.length > MAX_PROMPT_LENGTH) {
    return jsonError(
      400,
      "INVALID_PROMPT",
      `La description doit contenir entre 1 et ${MAX_PROMPT_LENGTH} caractères.`,
      { scope: "request" }
    );
  }

  const defaultW = normalizeFluxDimension(env.DEFAULT_WIDTH, MAX_DIMENSION_PX);
  const defaultH = normalizeFluxDimension(env.DEFAULT_HEIGHT, MAX_DIMENSION_PX);
  const width = normalizeFluxDimension(form.get("width"), defaultW);
  const height = normalizeFluxDimension(form.get("height"), defaultH);

  let referenceImage = null;
  const rawImageField = form.get("input_image_0");
  if (rawImageField !== null && rawImageField !== undefined) {
    if (typeof rawImageField === "string") {
      return jsonError(400, "INVALID_IMAGE_FIELD", "Format d’image de référence invalide.", { scope: "request" });
    }
    if (typeof rawImageField.arrayBuffer === "function") {
      const imgBytes = new Uint8Array(await rawImageField.arrayBuffer());
      if (imgBytes.byteLength === 0) {
        return jsonError(400, "EMPTY_REFERENCE_IMAGE", "L’image de référence est vide.", { scope: "request" });
      }
      if (imgBytes.byteLength > MAX_REFERENCE_IMAGE_BYTES) {
        return jsonError(
          413,
          "PAYLOAD_TOO_LARGE",
          "L’image de référence dépasse 1,5 Mo. Choisissez une image plus légère.",
          { scope: "request" }
        );
      }
      const detectedMime = detectImageMimeFromMagicBytes(imgBytes);
      if (!detectedMime) {
        return jsonError(
          415,
          "UNSUPPORTED_MEDIA",
          "Format d’image non pris en charge (JPEG, PNG ou WebP requis).",
          { scope: "request" }
        );
      }
      referenceImage = { bytes: imgBytes, mimeType: detectedMime };
    }
  }

  // 4. Atomically enforce jti anti-replay, concurrency lock, 5/day device limit, IP cap, and 9,000 Neuron cap
  const clientIp = (request.headers.get("cf-connecting-ip") || "unknown").trim();
  const utcDay = new Date(nowMs).toISOString().slice(0, 10);
  const ipHash = await sha256Hex(`${utcDay}:${clientIp}:${env.FIREBASE_PROJECT_NUMBER || ""}`);
  const requestId = crypto.randomUUID();
  const estimatedNeurons = estimateOperationNeurons(referenceImage !== null);

  let reservation;
  try {
    reservation = await callGuard(env, "/reserve", {
      nowMs,
      jti: appCheckClaims.jti,
      expEpoch: appCheckClaims.exp,
      deviceId,
      ipHash,
      requestId,
      estimatedNeurons,
      deviceLimit: env.DAILY_DEVICE_LIMIT,
      ipLimit: env.DAILY_IP_LIMIT,
      globalNeuronLimit: env.DAILY_GLOBAL_NEURON_LIMIT,
      lockTtlMs: env.IN_FLIGHT_LOCK_TTL_MS
    });
  } catch {
    return jsonError(
      503,
      "QUOTA_GUARD_UNAVAILABLE",
      "Le contrôle de quota est temporairement indisponible. Réessayez.",
      { scope: "server", retryAfterSeconds: 5 }
    );
  }

  if (!reservation.data?.ok) {
    const r = reservation.data || {};
    return jsonError(
      reservation.status >= 400 ? reservation.status : 429,
      r.code || "QUOTA_EXCEEDED",
      r.message || "Limite temporaire atteinte. Réessayez plus tard.",
      {
        scope: r.scope || "quota",
        retryAfterSeconds: r.retryAfterSeconds || 0,
        resetAtUtc: r.resetAtUtc || null,
        quota: r.quota || null
      }
    );
  }

  // 5. Invoke Cloudflare Workers AI (@cf/black-forest-labs/flux-2-klein-4b)
  let succeeded = false;
  let dispatchStarted = false;
  let finalQuota = reservation.data.quota || null;
  const modelName = env.FLUX_MODEL || FLUX_2_KLEIN_MODEL;

  try {
    const fluxInput = buildFlux2KleinMultipart({
      prompt,
      width,
      height,
      referenceImage
    });
    dispatchStarted = true;
    const aiRaw = await env.AI.run(modelName, fluxInput);
    const parsedImage = await parseFlux2KleinResponse(aiRaw);
    if (!parsedImage) {
      return jsonError(
        502,
        "EMPTY_IMAGE",
        "Aucune image n’a été retournée par le modèle. Ajustez votre description et réessayez.",
        { scope: "upstream", quota: finalQuota }
      );
    }

    succeeded = true;
    const headers = baseSecurityHeaders({
      "Content-Type": "application/json; charset=utf-8",
      "X-Image-Model": modelName
    });
    if (finalQuota) {
      headers["X-Quota-Limit"] = String(finalQuota.limit);
      headers["X-Quota-Remaining"] = String(finalQuota.remaining);
      if (finalQuota.resetAtUtc) headers["X-Quota-Reset-Utc"] = String(finalQuota.resetAtUtc);
    }

    return new Response(
      JSON.stringify({
        image: parsedImage.base64,
        mimeType: parsedImage.mimeType,
        model: modelName,
        mode: referenceImage ? "image_to_image" : "text_to_image",
        width,
        height,
        quota: finalQuota
      }),
      { status: 200, headers }
    );
  } catch (err) {
    const msg = String(err?.message || "").toLowerCase();
    if (msg.includes("quota") || msg.includes("limit") || msg.includes("neurons") || msg.includes("429")) {
      return jsonError(
        429,
        "GLOBAL_DAILY_LIMIT",
        "Le service gratuit de génération d’images a atteint sa limite quotidienne globale. Réessayez après 00h00 UTC.",
        { scope: "global", retryAfterSeconds: 60, quota: finalQuota }
      );
    }
    return jsonError(
      502,
      "UPSTREAM_AI_ERROR",
      "Le service de génération d’images est momentanément indisponible. Réessayez dans quelques instants.",
      { scope: "upstream", retryAfterSeconds: 5, quota: finalQuota }
    );
  } finally {
    try {
      const released = await callGuard(env, "/release", {
        nowMs,
        requestId,
        succeeded,
        dispatchStarted,
        deviceLimit: env.DAILY_DEVICE_LIMIT
      });
      if (released.data?.quota) {
        finalQuota = released.data.quota;
      }
    } catch {
      // Lock TTL (75s) safely prevents permanent deadlock if DO release fails transiently
    }
  }
}

export default {
  fetch(request, env) {
    return handleWorkerRequest(request, env);
  }
};
