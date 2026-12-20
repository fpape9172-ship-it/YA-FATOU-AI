const DEFAULT_PORT = 8080;
const DEFAULT_NODE_ENV = "production";
const DEFAULT_GEMINI_BASE_URL = "https://generativelanguage.googleapis.com";
const DEFAULT_PRIMARY_MODEL = "gemini-3.8-flash";
const DEFAULT_FALLBACK_MODEL = "gemini-3.5-flash-lite";
const DEFAULT_IMAGE_MODEL = "gemini-nano-banana-2.1";
const DEFAULT_RATE_LIMIT_PER_MINUTE = 30;
const MAX_BODY_BYTES = 12 * 1024 * 1024;

function trimString(value) {
  return typeof value === "string" ? value.trim() : "";
}

function parsePositiveInt(rawValue, fallback, maxValue = Number.MAX_SAFE_INTEGER) {
  const cleaned = trimString(rawValue);
  if (!/^\d+$/.test(cleaned)) return fallback;
  const parsed = Number.parseInt(cleaned, 10);
  if (!Number.isSafeInteger(parsed) || parsed <= 0 || parsed > maxValue) {
    return fallback;
  }
  return parsed;
}

function normalizeBaseUrl(rawUrl) {
  const cleaned = trimString(rawUrl).replace(/\/+$/, "");
  if (!cleaned) return DEFAULT_GEMINI_BASE_URL;
  try {
    const parsed = new URL(cleaned);
    if (parsed.protocol !== "https:" && parsed.protocol !== "http:") {
      return DEFAULT_GEMINI_BASE_URL;
    }
    return `${parsed.origin}${parsed.pathname}`.replace(/\/+$/, "");
  } catch {
    return DEFAULT_GEMINI_BASE_URL;
  }
}

export function loadConfig(env = process.env) {
  const source = env && typeof env === "object" ? env : {};
  const allowedOrigins = Object.freeze(
    trimString(source.ALLOWED_ORIGINS)
      .split(",")
      .map((origin) => origin.trim())
      .filter(Boolean)
  );

  const geminiApiKey = trimString(source.GEMINI_API_KEY);
  const config = {
    port: parsePositiveInt(source.PORT, DEFAULT_PORT, 65535),
    nodeEnv: trimString(source.NODE_ENV) || DEFAULT_NODE_ENV,
    allowedOrigins,
    geminiBaseUrl: normalizeBaseUrl(source.GEMINI_API_BASE_URL),
    primaryModel: trimString(source.GEMINI_PRIMARY_MODEL) || DEFAULT_PRIMARY_MODEL,
    fallbackModel: trimString(source.GEMINI_FALLBACK_MODEL) || DEFAULT_FALLBACK_MODEL,
    imageModel: trimString(source.GEMINI_IMAGE_MODEL) || DEFAULT_IMAGE_MODEL,
    rateLimitPerMinute: parsePositiveInt(source.RATE_LIMIT_PER_MINUTE, DEFAULT_RATE_LIMIT_PER_MINUTE),
    maxBodyBytes: MAX_BODY_BYTES,
  };

  Object.defineProperty(config, "geminiApiKey", {
    value: geminiApiKey,
    enumerable: false,
    writable: false,
    configurable: false,
  });

  return Object.freeze(config);
}

export function isValidModelId(modelName) {
  return typeof modelName === "string" && /^[a-zA-Z0-9._-]{3,100}$/.test(modelName);
}

export function redactSecrets(text) {
  if (typeof text !== "string") return "";
  return text
    .replace(/AIza[0-9A-Za-z_-]{20,}/g, "[CLÉ_MASQUÉE]")
    .replace(/(x-goog-api-key["']?\s*[:=]\s*["']?)[^\s"',}]+/gi, "$1[CLÉ_MASQUÉE]")
    .replace(/(GEMINI_API_KEY\s*[:=]\s*["']?)[^\s"',}]+/gi, "$1[CLÉ_MASQUÉE]")
    .replace(/([?&]key=)[^&\s"']+/gi, "$1[CLÉ_MASQUÉE]");
}
