import http from "node:http";
import { fileURLToPath } from "node:url";
import { loadConfig } from "./config.js";
import { createGeminiProxyClient, ProxyError } from "./geminiProxy.js";

function readRawBody(req, maxBodyBytes) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on("data", (chunk) => {
      total += chunk.length;
      if (total > maxBodyBytes) {
        req.destroy();
        reject(new ProxyError(413, "PAYLOAD_TOO_LARGE", "Requête trop volumineuse (limite dépassée)."));
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => resolve(Buffer.concat(chunks)));
    req.on("error", reject);
  });
}

function parseJsonBody(raw) {
  if (!raw || raw.length === 0) return {};
  try {
    const parsed = JSON.parse(raw.toString("utf8"));
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      throw new ProxyError(400, "INVALID_JSON", "Le corps JSON doit être un objet.");
    }
    return parsed;
  } catch (err) {
    if (err instanceof ProxyError) throw err;
    throw new ProxyError(400, "INVALID_JSON", "Format JSON invalide.");
  }
}

function setSecurityHeaders(res, origin, allowedOrigins) {
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("Cache-Control", "no-store");
  if (origin && allowedOrigins.includes(origin)) {
    res.setHeader("Access-Control-Allow-Origin", origin);
    res.setHeader("Vary", "Origin");
    res.setHeader("Access-Control-Allow-Headers", "Content-Type");
    res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  }
}

function sendJson(res, statusCode, payload) {
  res.statusCode = statusCode;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.end(JSON.stringify(payload));
}

function createRateLimiter(limitPerMinute) {
  const buckets = new Map();
  const windowMs = 60_000;
  return function check(ip) {
    const key = String(ip || "unknown");
    const now = Date.now();
    const list = (buckets.get(key) || []).filter((ts) => now - ts < windowMs);
    if (list.length >= limitPerMinute) {
      return false;
    }
    list.push(now);
    buckets.set(key, list);
    if (buckets.size > 5000) {
      for (const [k, v] of buckets.entries()) {
        if (v.every((ts) => now - ts >= windowMs)) buckets.delete(k);
      }
    }
    return true;
  };
}

export function createAiProxyServer({
  config = loadConfig(),
  geminiClient = createGeminiProxyClient(config),
} = {}) {
  const allowRequest = createRateLimiter(config.rateLimitPerMinute);

  return http.createServer(async (req, res) => {
    const origin = req.headers.origin || "";
    setSecurityHeaders(res, origin, config.allowedOrigins);

    if (req.method === "OPTIONS") {
      res.statusCode = 204;
      res.end();
      return;
    }

    const url = new URL(req.url || "/", "http://localhost");
    const path = url.pathname;

    try {
      if (req.method === "GET" && path === "/health") {
        sendJson(res, 200, {
          status: "ok",
          service: "ya-fatou-ai-proxy",
          geminiConfigured: geminiClient.isConfigured(),
          primaryModel: config.primaryModel,
          fallbackModel: config.fallbackModel,
          imageModel: config.imageModel,
          firebaseRequired: false,
          premiumRequired: false,
        });
        return;
      }

      const clientIp =
        String(req.headers["x-forwarded-for"] || "").split(",")[0].trim() ||
        req.socket?.remoteAddress ||
        "unknown";

      if (path.startsWith("/api/ai/")) {
        if (!allowRequest(clientIp)) {
          sendJson(res, 429, {
            error: "RATE_LIMITED",
            message: "Trop de requêtes en une minute. Veuillez patienter quelques secondes.",
          });
          return;
        }
      }

      if (req.method === "GET" && path === "/api/ai/models") {
        const result = await geminiClient.listModels();
        sendJson(res, 200, result);
        return;
      }

      if (req.method === "POST" && path === "/api/ai/chat") {
        const raw = await readRawBody(req, config.maxBodyBytes);
        const body = parseJsonBody(raw);
        const result = await geminiClient.chat(body);
        sendJson(res, 200, result);
        return;
      }

      if (req.method === "POST" && path === "/api/ai/generate") {
        const raw = await readRawBody(req, config.maxBodyBytes);
        const body = parseJsonBody(raw);
        const result = await geminiClient.generate(body);
        sendJson(res, 200, result);
        return;
      }

      if (req.method === "POST" && path === "/api/ai/image") {
        const raw = await readRawBody(req, config.maxBodyBytes);
        const body = parseJsonBody(raw);
        const result = await geminiClient.generateImage(body);
        sendJson(res, 200, result);
        return;
      }

      sendJson(res, 404, { error: "NOT_FOUND", message: "Route introuvable." });
    } catch (err) {
      if (err instanceof ProxyError) {
        sendJson(res, err.statusCode, { error: err.code, message: err.message });
        return;
      }
      sendJson(res, 500, {
        error: "INTERNAL_ERROR",
        message: "Erreur interne du serveur intermédiaire YA FATOU AI.",
      });
    }
  });
}

const isEntrypoint = process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1];
if (isEntrypoint) {
  const config = loadConfig();
  const server = createAiProxyServer({ config });
  server.listen(config.port, "0.0.0.0", () => {
    console.log(
      JSON.stringify({
        event: "ai_proxy_started",
        port: config.port,
        geminiConfigured: Boolean(config.geminiApiKey),
        primaryModel: config.primaryModel,
        fallbackModel: config.fallbackModel,
        imageModel: config.imageModel,
      })
    );
  });
}
