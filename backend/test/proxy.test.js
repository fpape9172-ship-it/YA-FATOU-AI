import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { isValidModelId, loadConfig, redactSecrets } from "../src/config.js";
import { createGeminiProxyClient, sanitizeHistory } from "../src/geminiProxy.js";
import { createAiProxyServer } from "../src/server.js";

async function startServer(server) {
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const addr = server.address();
  return {
    baseUrl: `http://127.0.0.1:${addr.port}`,
    close: () => new Promise((resolve) => server.close(resolve)),
  };
}

test("health reports non-secret status with firebaseRequired=false and premiumRequired=false", async () => {
  const config = loadConfig({ GEMINI_API_KEY: "AIzaSecretTestKeyThatMustNeverLeak12345" });
  const srv = await startServer(createAiProxyServer({ config }));
  try {
    const res = await fetch(`${srv.baseUrl}/health`);
    assert.equal(res.status, 200);
    const body = await res.text();
    assert.ok(!body.includes("AIzaSecretTestKey"), "API key must never leak");
    const json = JSON.parse(body);
    assert.equal(json.geminiConfigured, true);
    assert.equal(json.firebaseRequired, false);
    assert.equal(json.premiumRequired, false);
    assert.equal(json.primaryModel, "gemini-3.8-flash");
  } finally {
    await srv.close();
  }
});

test("missing GEMINI_API_KEY returns 503 GEMINI_NOT_CONFIGURED clearly", async () => {
  const config = loadConfig({ GEMINI_API_KEY: "" });
  const srv = await startServer(createAiProxyServer({ config }));
  try {
    const res = await fetch(`${srv.baseUrl}/api/ai/chat`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ message: "Bonjour" }),
    });
    assert.equal(res.status, 503);
    const json = await res.json();
    assert.equal(json.error, "GEMINI_NOT_CONFIGURED");
  } finally {
    await srv.close();
  }
});

test("chat sends x-goog-api-key header, sanitizes history, and fails over to fallback model on 503", async () => {
  const calls = [];
  const mockFetch = async (url, opts) => {
    calls.push({ url, headers: opts.headers, body: JSON.parse(opts.body) });
    if (url.includes("gemini-3.8-flash")) {
      return new Response(JSON.stringify({ error: { message: "Overloaded" } }), { status: 503 });
    }
    return new Response(
      JSON.stringify({
        candidates: [{ content: { parts: [{ text: "Bonjour ! Voici la réponse." }] }, finishReason: "STOP" }],
      }),
      { status: 200 }
    );
  };
  const config = loadConfig({ GEMINI_API_KEY: "AIzaFakeServerOnlyKey1234567890" });
  const client = createGeminiProxyClient(config, mockFetch);
  const srv = await startServer(createAiProxyServer({ config, geminiClient: client }));
  try {
    const res = await fetch(`${srv.baseUrl}/api/ai/chat`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        history: [
          { role: "model", text: "Intro ignorée" },
          { role: "user", text: "Salut" },
          { role: "model", text: "Bonjour !" },
          { role: "user", text: "Trailing user supprimé" },
        ],
        message: "Comment vas-tu ?",
        language: "fr",
        reasoningMode: "BALANCED",
      }),
    });
    assert.equal(res.status, 200);
    const json = await res.json();
    assert.equal(json.text, "Bonjour ! Voici la réponse.");
    assert.equal(json.model, "gemini-3.5-flash-lite");
    assert.equal(calls.length, 2);
    assert.ok(!calls[0].url.includes("AIza"), "Key must be sent in header, not query string");
    assert.equal(calls[0].headers["x-goog-api-key"], "AIzaFakeServerOnlyKey1234567890");
    assert.equal(calls[0].body.contents.length, 3); // user, model, current user
  } finally {
    await srv.close();
  }
});

test("models endpoint reports real availability from upstream /v1beta/models", async () => {
  const mockFetch = async () =>
    new Response(
      JSON.stringify({
        models: [
          { name: "models/gemini-3.8-flash" },
          { name: "models/gemini-3.5-flash-lite" },
        ],
      }),
      { status: 200 }
    );
  const config = loadConfig({ GEMINI_API_KEY: "AIzaFakeServerOnlyKey1234567890" });
  const client = createGeminiProxyClient(config, mockFetch);
  const srv = await startServer(createAiProxyServer({ config, geminiClient: client }));
  try {
    const res = await fetch(`${srv.baseUrl}/api/ai/models`);
    assert.equal(res.status, 200);
    const json = await res.json();
    assert.equal(json.primaryAvailable, true);
    assert.equal(json.fallbackAvailable, true);
    assert.equal(json.imageAvailable, false);
    assert.equal(json.availableCount, 2);
  } finally {
    await srv.close();
  }
});

test("upstream 403 error does not leak API key and returns clear message", async () => {
  const secret = "AIzaVerySecretKeyValue999999999999";
  const mockFetch = async () =>
    new Response(JSON.stringify({ error: { message: `Denied key ${secret}` } }), { status: 403 });
  const config = loadConfig({ GEMINI_API_KEY: secret });
  const client = createGeminiProxyClient(config, mockFetch);
  const srv = await startServer(createAiProxyServer({ config, geminiClient: client }));
  try {
    const res = await fetch(`${srv.baseUrl}/api/ai/generate`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ prompt: "Test" }),
    });
    assert.equal(res.status, 403);
    const text = await res.text();
    assert.ok(!text.includes(secret));
    assert.equal(JSON.parse(text).error, "GEMINI_AUTH_ERROR");
  } finally {
    await srv.close();
  }
});

test("generateImage returns base64 image and validates empty prompt", async () => {
  const mockFetch = async () =>
    new Response(
      JSON.stringify({
        candidates: [
          { content: { parts: [{ inlineData: { mimeType: "image/png", data: "iVBORw0KGgo=" } }] } },
        ],
      }),
      { status: 200 }
    );
  const config = loadConfig({ GEMINI_API_KEY: "AIzaFakeServerOnlyKey1234567890" });
  const client = createGeminiProxyClient(config, mockFetch);
  const srv = await startServer(createAiProxyServer({ config, geminiClient: client }));
  try {
    const bad = await fetch(`${srv.baseUrl}/api/ai/image`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ prompt: "   " }),
    });
    assert.equal(bad.status, 400);

    const ok = await fetch(`${srv.baseUrl}/api/ai/image`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ prompt: "Dakar sunset" }),
    });
    assert.equal(ok.status, 200);
    const json = await ok.json();
    assert.equal(json.mimeType, "image/png");
    assert.equal(json.imageBase64, "iVBORw0KGgo=");
  } finally {
    await srv.close();
  }
});

test("rate limiter blocks bursts above configured limit", async () => {
  const config = loadConfig({ GEMINI_API_KEY: "", RATE_LIMIT_PER_MINUTE: "2" });
  const srv = await startServer(createAiProxyServer({ config }));
  try {
    const r1 = await fetch(`${srv.baseUrl}/api/ai/chat`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ message: "a" }) });
    const r2 = await fetch(`${srv.baseUrl}/api/ai/chat`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ message: "b" }) });
    const r3 = await fetch(`${srv.baseUrl}/api/ai/chat`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ message: "c" }) });
    assert.equal(r1.status, 503);
    assert.equal(r2.status, 503);
    assert.equal(r3.status, 429);
    assert.equal((await r3.json()).error, "RATE_LIMITED");
  } finally {
    await srv.close();
  }
});

test("sanitizeHistory enforces user->model alternation", () => {
  const cleaned = sanitizeHistory([
    { role: "model", text: "ignored" },
    { role: "user", text: "u1" },
    { role: "user", text: "u2" },
    { role: "model", text: "m1" },
    { role: "user", text: "trailing" },
  ]);
  assert.deepEqual(cleaned, [
    { role: "user", text: "u1\n\nu2" },
    { role: "model", text: "m1" },
  ]);
});

test("loadConfig validates ports, rate limits, URLs, freezes config, and hides geminiApiKey from serialization", () => {
  const cfg = loadConfig({
    PORT: "99999",
    RATE_LIMIT_PER_MINUTE: "-10",
    GEMINI_API_BASE_URL: "https://generativelanguage.googleapis.com///",
    ALLOWED_ORIGINS: " https://a.example , , https://b.example ",
    GEMINI_API_KEY: "  AIzaTestHiddenConfigKey1234567890  ",
  });
  assert.equal(cfg.port, 8080);
  assert.equal(cfg.rateLimitPerMinute, 30);
  assert.equal(cfg.geminiBaseUrl, "https://generativelanguage.googleapis.com");
  assert.deepEqual(cfg.allowedOrigins, ["https://a.example", "https://b.example"]);
  assert.ok(Object.isFrozen(cfg));
  assert.ok(Object.isFrozen(cfg.allowedOrigins));
  assert.equal(cfg.geminiApiKey, "AIzaTestHiddenConfigKey1234567890");
  assert.ok(!JSON.stringify(cfg).includes("AIzaTestHiddenConfigKey1234567890"));
  assert.ok(!Object.keys(cfg).includes("geminiApiKey"));

  const nullEnvCfg = loadConfig(null);
  assert.equal(nullEnvCfg.port, 8080);
  assert.equal(nullEnvCfg.geminiApiKey, "");

  const badPortCfg = loadConfig({ PORT: "8080abc", GEMINI_API_BASE_URL: "ftp://evil.example" });
  assert.equal(badPortCfg.port, 8080);
  assert.equal(badPortCfg.geminiBaseUrl, "https://generativelanguage.googleapis.com");
});

test("config.js default models match backend/.env.example exactly", () => {
  const testDir = path.dirname(fileURLToPath(import.meta.url));
  const envExample = fs.readFileSync(path.join(testDir, "..", ".env.example"), "utf8");
  const envMap = Object.fromEntries(
    envExample
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter((line) => line && !line.startsWith("#") && line.includes("="))
      .map((line) => {
        const idx = line.indexOf("=");
        return [line.slice(0, idx).trim(), line.slice(idx + 1).trim()];
      })
  );
  const cfg = loadConfig({});
  assert.equal(cfg.primaryModel, envMap.GEMINI_PRIMARY_MODEL);
  assert.equal(cfg.fallbackModel, envMap.GEMINI_FALLBACK_MODEL);
  assert.equal(cfg.imageModel, envMap.GEMINI_IMAGE_MODEL);
  assert.equal(cfg.geminiBaseUrl, envMap.GEMINI_API_BASE_URL);
  assert.equal(isValidModelId(cfg.primaryModel), true);
  assert.equal(isValidModelId(cfg.fallbackModel), true);
  assert.equal(isValidModelId(cfg.imageModel), true);
  assert.equal(isValidModelId("../evil"), false);
});

test("redactSecrets masks API keys, headers, env assignments, and query parameters", () => {
  const sampleKey = "AIzaSyTestSecretKeyValue1234567890";
  assert.equal(redactSecrets(null), "");
  assert.equal(redactSecrets(undefined), "");
  assert.equal(redactSecrets(123), "");
  assert.ok(!redactSecrets(`Denied ${sampleKey}`).includes(sampleKey));
  assert.equal(redactSecrets(`Denied ${sampleKey}`), "Denied [CLÉ_MASQUÉE]");
  assert.equal(redactSecrets('{"x-goog-api-key":"abc123secret"}'), '{"x-goog-api-key":"[CLÉ_MASQUÉE]"}');
  assert.equal(redactSecrets("GEMINI_API_KEY=my-secret-val"), "GEMINI_API_KEY=[CLÉ_MASQUÉE]");
  assert.equal(
    redactSecrets("https://example.com/v1beta/models?key=secretToken123&alt=json"),
    "https://example.com/v1beta/models?key=[CLÉ_MASQUÉE]&alt=json"
  );
});

