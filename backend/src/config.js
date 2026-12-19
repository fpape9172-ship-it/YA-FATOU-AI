export function loadConfig(env = process.env) {
  const trim = (v) => (typeof v === "string" ? v.trim() : "");
  const allowedOrigins = trim(env.ALLOWED_ORIGINS)
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);

  const parsedRate = Number.parseInt(trim(env.RATE_LIMIT_PER_MINUTE) || "30", 10);
  const rateLimitPerMinute = Number.isFinite(parsedRate) && parsedRate > 0 ? parsedRate : 30;

  return Object.freeze({
    port: Number.parseInt(trim(env.PORT) || "8080", 10) || 8080,
    nodeEnv: trim(env.NODE_ENV) || "production",
    allowedOrigins,
    geminiApiKey: trim(env.GEMINI_API_KEY),
    geminiBaseUrl: (
      trim(env.GEMINI_API_BASE_URL) || "https://generativelanguage.googleapis.com"
    ).replace(/\/+$/, ""),
    primaryModel: trim(env.GEMINI_PRIMARY_MODEL) || "gemini-3.8-flash",
    fallbackModel: trim(env.GEMINI_FALLBACK_MODEL) || "gemini-3.5-flash-lite",
    imageModel: trim(env.GEMINI_IMAGE_MODEL) || "gemini-nano-banana-2.1",
    rateLimitPerMinute,
    maxBodyBytes: 12 * 1024 * 1024,
  });
}

export function isValidModelId(modelName) {
  return typeof modelName === "string" && /^[a-zA-Z0-9._-]{3,100}$/.test(modelName);
}

export function redactSecrets(text) {
  if (typeof text !== "string") return "";
  return text.replace(/AIza[0-9A-Za-z_-]{20,}/g, "[CLÉ_MASQUÉE]");
}
