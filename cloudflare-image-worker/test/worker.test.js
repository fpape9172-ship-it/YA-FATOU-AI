import test from "node:test";
import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import { DatabaseSync } from "node:sqlite";

import {
  resetJwksCacheForTest,
  verifyFirebaseAppCheckToken
} from "../src/appCheck.js";
import {
  ImageGuardDurableObject,
  getNextUtcMidnightInfo
} from "../src/durableObject.js";
import {
  FLUX_2_KLEIN_MODEL,
  IMAGE_TO_IMAGE_NEURONS,
  TEXT_TO_IMAGE_NEURONS,
  buildFlux2KleinMultipart,
  detectImageMimeFromMagicBytes,
  normalizeFluxDimension
} from "../src/fluxClient.js";
import { handleWorkerRequest } from "../src/index.js";

const PROJECT_NUMBER = "37163148679";
const APP_ID = "1:37163148679:android:a07182ccbdf8f08fbbdf22";
const DEVICE_A = "device_alpha_0001_test";
const DEVICE_B = "device_bravo_0002_test";

// Minimal valid 1x1 PNG & JPEG magic-byte buffers
const SAMPLE_PNG_BYTES = new Uint8Array([
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
  0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52,
  0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
  0x08, 0x06, 0x00, 0x00, 0x00, 0x1f, 0x15, 0xc4,
  0x89, 0x00, 0x00, 0x00, 0x0a, 0x49, 0x44, 0x41,
  0x54, 0x78, 0x9c, 0x63, 0x00, 0x01, 0x00, 0x00,
  0x05, 0x00, 0x01, 0x0d, 0x0a, 0x2d, 0xb4, 0x00,
  0x00, 0x00, 0x00, 0x49, 0x45, 0x4e, 0x44, 0xae,
  0x42, 0x60, 0x82
]);
const SAMPLE_JPEG_BYTES = new Uint8Array([
  0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46,
  0x49, 0x46, 0x00, 0x01, 0x01, 0x00, 0x00, 0x01,
  0x00, 0x01, 0x00, 0x00, 0xff, 0xd9
]);
const SAMPLE_PNG_B64 = Buffer.from(SAMPLE_PNG_BYTES).toString("base64");

function toBase64Url(input) {
  const bytes = input instanceof Uint8Array
    ? input
    : Buffer.from(typeof input === "string" ? input : JSON.stringify(input), "utf8");
  return Buffer.from(bytes)
    .toString("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/g, "");
}

async function generateRsaKeyPair(kid) {
  const pair = await webcrypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256"
    },
    true,
    ["sign", "verify"]
  );
  const publicJwk = await webcrypto.subtle.exportKey("jwk", pair.publicKey);
  return {
    kid,
    privateKey: pair.privateKey,
    publicKey: pair.publicKey,
    publicJwk: { ...publicJwk, kid, alg: "RS256", use: "sig" }
  };
}

async function signJwt(keyPair, claims, headerOverrides = {}) {
  const header = { alg: "RS256", typ: "JWT", kid: keyPair.kid, ...headerOverrides };
  const encodedHeader = toBase64Url(header);
  const encodedPayload = toBase64Url(claims);
  const data = new TextEncoder().encode(`${encodedHeader}.${encodedPayload}`);
  const signature = new Uint8Array(
    await webcrypto.subtle.sign("RSASSA-PKCS1-v1_5", keyPair.privateKey, data)
  );
  return `${encodedHeader}.${encodedPayload}.${toBase64Url(signature)}`;
}

function createRealSqliteDurableObjectEnv(envVars, aiRunFn) {
  const db = new DatabaseSync(":memory:");
  const sqlAdapter = {
    exec(query, ...bindings) {
      const trimmed = query.trim();
      const stmt = db.prepare(trimmed);
      if (/^(SELECT|PRAGMA|WITH)\b/i.test(trimmed)) {
        const rows = stmt.all(...bindings);
        return {
          toArray: () => rows,
          [Symbol.iterator]: () => rows[Symbol.iterator]()
        };
      }
      stmt.run(...bindings);
      return {
        toArray: () => [],
        [Symbol.iterator]: () => [][Symbol.iterator]()
      };
    }
  };
  const ctx = {
    storage: {
      sql: sqlAdapter,
      transactionSync(fn) {
        db.exec("BEGIN IMMEDIATE");
        try {
          const result = fn();
          db.exec("COMMIT");
          return result;
        } catch (err) {
          db.exec("ROLLBACK");
          throw err;
        }
      }
    }
  };
  const doInstance = new ImageGuardDurableObject(ctx, envVars);
  const namespace = {
    idFromName: (name) => name,
    get: () => ({
      fetch: (url, init) => doInstance.fetch(new Request(url, init))
    })
  };
  return {
    ...envVars,
    IMAGE_GUARD: namespace,
    AI: { run: aiRunFn },
    _db: db,
    _do: doInstance
  };
}

function baseEnvVars(overrides = {}) {
  return {
    FIREBASE_PROJECT_NUMBER: PROJECT_NUMBER,
    FIREBASE_APP_ID: APP_ID,
    APP_CHECK_JWKS_URL: "https://firebaseappcheck.googleapis.com/v1/jwks",
    FLUX_MODEL: FLUX_2_KLEIN_MODEL,
    DEFAULT_WIDTH: "1024",
    DEFAULT_HEIGHT: "1024",
    DAILY_DEVICE_LIMIT: "5",
    DAILY_IP_LIMIT: "15",
    DAILY_GLOBAL_NEURON_LIMIT: "9000",
    IN_FLIGHT_LOCK_TTL_MS: "75000",
    ...overrides
  };
}

function makeMultipartRequest({ token, deviceId = DEVICE_A, ip = "203.0.113.10", prompt, width, height, refImage }) {
  const form = new FormData();
  if (prompt !== undefined) form.append("prompt", prompt);
  if (width !== undefined) form.append("width", String(width));
  if (height !== undefined) form.append("height", String(height));
  if (refImage) {
    form.append("input_image_0", new Blob([refImage.bytes], { type: refImage.mimeType }), refImage.name || "ref.png");
  }
  const headers = new Headers();
  if (token !== undefined) headers.set("X-Firebase-AppCheck", token);
  if (deviceId !== undefined) headers.set("X-YaFatou-Device-Id", deviceId);
  if (ip) headers.set("CF-Connecting-IP", ip);

  return new Request("https://worker.example.workers.dev/v1/images/generate", {
    method: "POST",
    headers,
    body: form
  });
}

function makeValidClaims(nowSec, jti, overrides = {}) {
  return {
    iss: `https://firebaseappcheck.googleapis.com/${PROJECT_NUMBER}`,
    aud: [`projects/${PROJECT_NUMBER}`],
    sub: APP_ID,
    iat: nowSec - 5,
    nbf: nowSec - 5,
    exp: nowSec + 300,
    jti,
    ...overrides
  };
}

function jwksFetch(keys) {
  return async () => new Response(JSON.stringify({ keys }), {
    status: 200,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "public, max-age=21600"
    }
  });
}

test("Health endpoint returns model info without secrets", async () => {
  const env = createRealSqliteDurableObjectEnv(baseEnvVars(), async () => {
    throw new Error("AI must not be called for /health");
  });
  const res = await handleWorkerRequest(
    new Request("https://worker.example.workers.dev/health"),
    env
  );
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.model, FLUX_2_KLEIN_MODEL);
});

test("App Check RS256 verification validates signature, claims, expiry, dummy token, and key rotation", async () => {
  resetJwksCacheForTest();
  const nowSec = Math.floor(Date.now() / 1000);
  const key1 = await generateRsaKeyPair("kid-1");
  const key2 = await generateRsaKeyPair("kid-2");

  const validJwt = await signJwt(key1, makeValidClaims(nowSec, "jti-ok-1"));
  const claims = await verifyFirebaseAppCheckToken(validJwt, baseEnvVars(), {
    fetchImpl: jwksFetch([key1.publicJwk]),
    nowSeconds: nowSec
  });
  assert.equal(claims.sub, APP_ID);
  assert.equal(claims.jti, "jti-ok-1");

  // Rotated key (kid-2) triggers single JWKS refresh and succeeds
  const rotatedJwt = await signJwt(key2, makeValidClaims(nowSec, "jti-ok-2"));
  let fetchCalls = 0;
  const rotatingFetch = async () => {
    fetchCalls++;
    return new Response(JSON.stringify({ keys: [key1.publicJwk, key2.publicJwk] }), {
      status: 200,
      headers: { "Content-Type": "application/json" }
    });
  };
  const rotatedClaims = await verifyFirebaseAppCheckToken(rotatedJwt, baseEnvVars(), {
    fetchImpl: rotatingFetch,
    nowSeconds: nowSec
  });
  assert.equal(rotatedClaims.jti, "jti-ok-2");
  assert.equal(fetchCalls, 1);

  // Tampered payload -> 401
  const [h, , s] = validJwt.split(".");
  const tampered = `${h}.${toBase64Url(makeValidClaims(nowSec, "jti-tampered"))}.${s}`;
  await assert.rejects(
    () => verifyFirebaseAppCheckToken(tampered, baseEnvVars(), { fetchImpl: jwksFetch([key1.publicJwk]), nowSeconds: nowSec }),
    (err) => err.status === 401 && err.code === "APP_CHECK_BAD_SIGNATURE"
  );

  // Expired -> 401
  const expired = await signJwt(key1, makeValidClaims(nowSec, "jti-exp", { exp: nowSec - 120 }));
  await assert.rejects(
    () => verifyFirebaseAppCheckToken(expired, baseEnvVars(), { fetchImpl: jwksFetch([key1.publicJwk]), nowSeconds: nowSec }),
    (err) => err.status === 401 && err.code === "APP_CHECK_EXPIRED"
  );

  // Wrong issuer / audience / sub -> 403
  const wrongIss = await signJwt(key1, makeValidClaims(nowSec, "jti-iss", { iss: "https://evil.example/37163148679" }));
  await assert.rejects(
    () => verifyFirebaseAppCheckToken(wrongIss, baseEnvVars(), { fetchImpl: jwksFetch([key1.publicJwk]), nowSeconds: nowSec }),
    (err) => err.status === 403 && err.code === "APP_CHECK_WRONG_ISSUER"
  );
  const wrongAud = await signJwt(key1, makeValidClaims(nowSec, "jti-aud", { aud: ["projects/999999"] }));
  await assert.rejects(
    () => verifyFirebaseAppCheckToken(wrongAud, baseEnvVars(), { fetchImpl: jwksFetch([key1.publicJwk]), nowSeconds: nowSec }),
    (err) => err.status === 403 && err.code === "APP_CHECK_WRONG_AUDIENCE"
  );
  const wrongSub = await signJwt(key1, makeValidClaims(nowSec, "jti-sub", { sub: "1:37163148679:android:otherapp" }));
  await assert.rejects(
    () => verifyFirebaseAppCheckToken(wrongSub, baseEnvVars(), { fetchImpl: jwksFetch([key1.publicJwk]), nowSeconds: nowSec }),
    (err) => err.status === 403 && err.code === "APP_CHECK_WRONG_APP"
  );

  // Missing jti -> 401
  const noJti = await signJwt(key1, makeValidClaims(nowSec, "x", { jti: undefined }));
  await assert.rejects(
    () => verifyFirebaseAppCheckToken(noJti, baseEnvVars(), { fetchImpl: jwksFetch([key1.publicJwk]), nowSeconds: nowSec }),
    (err) => err.status === 401 && err.code === "APP_CHECK_MISSING_JTI"
  );

  // Dummy Firebase UNKNOWN_ERROR token -> 401
  await assert.rejects(
    () => verifyFirebaseAppCheckToken("eyJlcnJvciI6IlVOS05PV05fRVJST1IifQ==", baseEnvVars(), { fetchImpl: jwksFetch([key1.publicJwk]), nowSeconds: nowSec }),
    (err) => err.status === 401 && err.code === "APP_CHECK_INVALID"
  );
});

test("Text-to-Image and Image-to-Image send real multipart/form-data to flux-2-klein-4b without steps", async () => {
  resetJwksCacheForTest();
  const nowMs = Date.UTC(2026, 11, 30, 12, 0, 0);
  const nowSec = Math.floor(nowMs / 1000);
  const key = await generateRsaKeyPair("kid-flux");
  const capturedCalls = [];

  const env = createRealSqliteDurableObjectEnv(baseEnvVars(), async (model, input) => {
    assert.equal(model, FLUX_2_KLEIN_MODEL);
    assert.ok(input?.multipart?.body, "Expected multipart.body");
    assert.ok(input.multipart.contentType.includes("multipart/form-data; boundary="));
    const parsedReq = new Request("https://local.invalid", {
      method: "POST",
      headers: { "Content-Type": input.multipart.contentType },
      body: input.multipart.body,
      duplex: "half"
    });
    const parsedForm = await parsedReq.formData();
    capturedCalls.push({
      prompt: parsedForm.get("prompt"),
      width: parsedForm.get("width"),
      height: parsedForm.get("height"),
      steps: parsedForm.get("steps"),
      hasInputImage0: parsedForm.get("input_image_0") !== null,
      imageName: parsedForm.get("input_image_0")?.name || null,
      imageType: parsedForm.get("input_image_0")?.type || null
    });
    return { image: SAMPLE_PNG_B64 };
  });

  // 1. Text -> Image
  const token1 = await signJwt(key, makeValidClaims(nowSec, "jti-t2i-1"));
  const res1 = await handleWorkerRequest(
    makeMultipartRequest({ token: token1, prompt: "Mosquée futuriste émeraude", width: 1024, height: 1024 }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(res1.status, 200);
  const json1 = await res1.json();
  assert.equal(json1.model, FLUX_2_KLEIN_MODEL);
  assert.equal(json1.mode, "text_to_image");
  assert.equal(json1.mimeType, "image/png");
  assert.equal(json1.image, SAMPLE_PNG_B64);
  assert.equal(json1.quota.remaining, 4);

  assert.equal(capturedCalls[0].prompt, "Mosquée futuriste émeraude");
  assert.equal(capturedCalls[0].width, "1024");
  assert.equal(capturedCalls[0].height, "1024");
  assert.equal(capturedCalls[0].steps, null); // flux-2-klein-4b has fixed 4 steps internally
  assert.equal(capturedCalls[0].hasInputImage0, false);

  // 2. Image -> Image with PNG reference
  const token2 = await signJwt(key, makeValidClaims(nowSec, "jti-i2i-2"));
  const res2 = await handleWorkerRequest(
    makeMultipartRequest({
      token: token2,
      prompt: "Ajouter un ciel étoilé vert émeraude",
      refImage: { bytes: SAMPLE_PNG_BYTES, mimeType: "image/png", name: "photo.png" }
    }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(res2.status, 200);
  const json2 = await res2.json();
  assert.equal(json2.mode, "image_to_image");
  assert.equal(json2.quota.remaining, 3);
  assert.equal(capturedCalls[1].hasInputImage0, true);
  assert.equal(capturedCalls[1].imageType, "image/png");
});

test("Anti-replay blocks reused jti with HTTP 401 and does not invoke Workers AI", async () => {
  resetJwksCacheForTest();
  const nowMs = Date.UTC(2026, 11, 30, 12, 0, 0);
  const nowSec = Math.floor(nowMs / 1000);
  const key = await generateRsaKeyPair("kid-replay");
  let aiCalls = 0;

  const env = createRealSqliteDurableObjectEnv(baseEnvVars(), async () => {
    aiCalls++;
    return { image: SAMPLE_PNG_B64 };
  });

  const singleJwt = await signJwt(key, makeValidClaims(nowSec, "jti-replayed-once"));
  const r1 = await handleWorkerRequest(
    makeMultipartRequest({ token: singleJwt, prompt: "Dakar la nuit" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(r1.status, 200);
  assert.equal(aiCalls, 1);

  const r2 = await handleWorkerRequest(
    makeMultipartRequest({ token: singleJwt, prompt: "Dakar la nuit" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(r2.status, 401);
  const err2 = await r2.json();
  assert.equal(err2.error.code, "TOKEN_REPLAYED");
  assert.equal(aiCalls, 1);
});

test("Simultaneous requests from the same device are blocked atomically with HTTP 429", async () => {
  resetJwksCacheForTest();
  const nowMs = Date.UTC(2026, 11, 30, 12, 0, 0);
  const nowSec = Math.floor(nowMs / 1000);
  const key = await generateRsaKeyPair("kid-conc");

  let releaseAi;
  const aiGate = new Promise((resolve) => { releaseAi = resolve; });
  let aiStarted;
  const startedPromise = new Promise((resolve) => { aiStarted = resolve; });
  let aiCalls = 0;

  const env = createRealSqliteDurableObjectEnv(baseEnvVars(), async () => {
    aiCalls++;
    aiStarted();
    await aiGate;
    return { image: SAMPLE_PNG_B64 };
  });

  const t1 = await signJwt(key, makeValidClaims(nowSec, "jti-conc-1"));
  const t2 = await signJwt(key, makeValidClaims(nowSec, "jti-conc-2"));

  const p1 = handleWorkerRequest(
    makeMultipartRequest({ token: t1, prompt: "Image concurrente 1" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  await startedPromise;

  const res2 = await handleWorkerRequest(
    makeMultipartRequest({ token: t2, prompt: "Image concurrente 2" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(res2.status, 429);
  const err2 = await res2.json();
  assert.equal(err2.error.code, "CONCURRENT_REQUEST");
  assert.equal(aiCalls, 1);

  releaseAi();
  const res1 = await p1;
  assert.equal(res1.status, 200);
  assert.equal(aiCalls, 1);
});

test("Enforces 5/day device limit, secondary IP cap, 9000 Neuron global cap, and UTC rollover", async () => {
  resetJwksCacheForTest();
  const day1Ms = Date.UTC(2026, 11, 30, 20, 0, 0); // 4h before UTC midnight
  const day1Sec = Math.floor(day1Ms / 1000);
  const key = await generateRsaKeyPair("kid-quota");
  let aiCalls = 0;

  const env = createRealSqliteDurableObjectEnv(baseEnvVars({ DAILY_IP_LIMIT: "7" }), async () => {
    aiCalls++;
    return { image: SAMPLE_PNG_B64 };
  });

  // 5 ops succeed for DEVICE_A
  for (let i = 1; i <= 5; i++) {
    const t = await signJwt(key, makeValidClaims(day1Sec, `jti-d1-${i}`));
    const res = await handleWorkerRequest(
      makeMultipartRequest({ token: t, deviceId: DEVICE_A, prompt: `Test ${i}` }),
      env,
      { fetchImpl: jwksFetch([key.publicJwk]), nowMs: day1Ms }
    );
    assert.equal(res.status, 200);
  }
  assert.equal(aiCalls, 5);

  // 6th op on same device -> 429 DEVICE_DAILY_LIMIT with Retry-After to 00:00 UTC
  const t6 = await signJwt(key, makeValidClaims(day1Sec, "jti-d1-6"));
  const r6 = await handleWorkerRequest(
    makeMultipartRequest({ token: t6, deviceId: DEVICE_A, prompt: "Test 6" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs: day1Ms }
  );
  assert.equal(r6.status, 429);
  const j6 = await r6.json();
  assert.equal(j6.error.code, "DEVICE_DAILY_LIMIT");
  assert.equal(j6.error.retryAfterSeconds, 4 * 3600);
  assert.equal(Number(r6.headers.get("Retry-After")), 4 * 3600);
  assert.equal(aiCalls, 5);

  // Device B on same IP hits IP_DAILY_LIMIT after 2 more ops (5 + 2 = 7)
  for (let i = 1; i <= 2; i++) {
    const t = await signJwt(key, makeValidClaims(day1Sec, `jti-b-${i}`));
    const r = await handleWorkerRequest(
      makeMultipartRequest({ token: t, deviceId: DEVICE_B, prompt: `B ${i}` }),
      env,
      { fetchImpl: jwksFetch([key.publicJwk]), nowMs: day1Ms }
    );
    assert.equal(r.status, 200);
  }
  const tB3 = await signJwt(key, makeValidClaims(day1Sec, "jti-b-3"));
  const rB3 = await handleWorkerRequest(
    makeMultipartRequest({ token: tB3, deviceId: DEVICE_B, prompt: "B 3" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs: day1Ms }
  );
  assert.equal(rB3.status, 429);
  assert.equal((await rB3.json()).error.code, "IP_DAILY_LIMIT");

  // Next UTC day resets device and IP limits
  const day2Ms = Date.UTC(2026, 11, 31, 0, 1, 0);
  const day2Sec = Math.floor(day2Ms / 1000);
  const tNext = await signJwt(key, makeValidClaims(day2Sec, "jti-d2-1"));
  const rNext = await handleWorkerRequest(
    makeMultipartRequest({ token: tNext, deviceId: DEVICE_A, prompt: "Next UTC day" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs: day2Ms }
  );
  assert.equal(rNext.status, 200);
  assert.equal((await rNext.json()).quota.remaining, 4);

  // Global Neuron safety cap (9,000 Neurons): test exact cutoff using tiny custom limit
  const smallGlobalEnv = createRealSqliteDurableObjectEnv(
    baseEnvVars({ DAILY_GLOBAL_NEURON_LIMIT: String(TEXT_TO_IMAGE_NEURONS + IMAGE_TO_IMAGE_NEURONS - 1) }),
    async () => ({ image: SAMPLE_PNG_B64 })
  );
  const tg1 = await signJwt(key, makeValidClaims(day2Sec, "jti-g-1"));
  const rg1 = await handleWorkerRequest(
    makeMultipartRequest({ token: tg1, deviceId: DEVICE_A, prompt: "T2I ok" }),
    smallGlobalEnv,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs: day2Ms }
  );
  assert.equal(rg1.status, 200);

  const tg2 = await signJwt(key, makeValidClaims(day2Sec, "jti-g-2"));
  const rg2 = await handleWorkerRequest(
    makeMultipartRequest({
      token: tg2,
      deviceId: DEVICE_B,
      ip: "203.0.113.99",
      prompt: "I2I blocked by global cap",
      refImage: { bytes: SAMPLE_PNG_BYTES, mimeType: "image/png" }
    }),
    smallGlobalEnv,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs: day2Ms }
  );
  assert.equal(rg2.status, 429);
  assert.equal((await rg2.json()).error.code, "GLOBAL_DAILY_LIMIT");
});

test("Upstream AI error releases lock, refunds device count, keeps jti consumed, and keeps Neuron cap conservative", async () => {
  resetJwksCacheForTest();
  const nowMs = Date.UTC(2026, 11, 30, 10, 0, 0);
  const nowSec = Math.floor(nowMs / 1000);
  const key = await generateRsaKeyPair("kid-refund");
  let shouldFail = true;

  const env = createRealSqliteDurableObjectEnv(baseEnvVars(), async () => {
    if (shouldFail) throw new Error("Workers AI internal error");
    return { image: SAMPLE_PNG_B64 };
  });

  const t1 = await signJwt(key, makeValidClaims(nowSec, "jti-fail-1"));
  const r1 = await handleWorkerRequest(
    makeMultipartRequest({ token: t1, prompt: "Will fail upstream" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(r1.status, 502);

  // Replaying failed request's jti is STILL blocked
  const rReplay = await handleWorkerRequest(
    makeMultipartRequest({ token: t1, prompt: "Will fail upstream" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(rReplay.status, 401);

  // Fresh token succeeds and user still has 4 remaining (failed op refunded from device allowance)
  shouldFail = false;
  const t2 = await signJwt(key, makeValidClaims(nowSec, "jti-ok-after-fail"));
  const r2 = await handleWorkerRequest(
    makeMultipartRequest({ token: t2, prompt: "Retry succeeds" }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(r2.status, 200);
  assert.equal((await r2.json()).quota.remaining, 4);

  // Global Neurons remain conservatively reserved for BOTH dispatched calls (2 * 105)
  const day = new Date(nowMs).toISOString().slice(0, 10);
  const row = env._db.prepare("SELECT neurons_used FROM daily_global_usage WHERE day = ?").get(day);
  assert.equal(row.neurons_used, TEXT_TO_IMAGE_NEURONS * 2);
});

test("Rejects fake image magic bytes (415) and oversized reference images (413) before calling AI", async () => {
  resetJwksCacheForTest();
  const nowMs = Date.UTC(2026, 11, 30, 10, 0, 0);
  const nowSec = Math.floor(nowMs / 1000);
  const key = await generateRsaKeyPair("kid-media");
  let aiCalls = 0;

  const env = createRealSqliteDurableObjectEnv(baseEnvVars(), async () => {
    aiCalls++;
    return { image: SAMPLE_PNG_B64 };
  });

  // Fake JPEG header with text payload
  const fakeBytes = new TextEncoder().encode("NOT_A_REAL_JPEG_CONTENT_123456");
  const t1 = await signJwt(key, makeValidClaims(nowSec, "jti-bad-mime"));
  const r1 = await handleWorkerRequest(
    makeMultipartRequest({
      token: t1,
      prompt: "Spoofed image",
      refImage: { bytes: fakeBytes, mimeType: "image/jpeg", name: "spoof.jpg" }
    }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(r1.status, 415);
  assert.equal((await r1.json()).error.code, "UNSUPPORTED_MEDIA");

  // Oversized image (> 1.5 MB)
  const bigBytes = new Uint8Array(1_600_000);
  bigBytes.set(SAMPLE_JPEG_BYTES, 0);
  const t2 = await signJwt(key, makeValidClaims(nowSec, "jti-big-img"));
  const r2 = await handleWorkerRequest(
    makeMultipartRequest({
      token: t2,
      prompt: "Huge image",
      refImage: { bytes: bigBytes, mimeType: "image/jpeg", name: "big.jpg" }
    }),
    env,
    { fetchImpl: jwksFetch([key.publicJwk]), nowMs }
  );
  assert.equal(r2.status, 413);
  assert.equal((await r2.json()).error.code, "PAYLOAD_TOO_LARGE");
  assert.equal(aiCalls, 0);

  // Helper sanity checks
  assert.equal(detectImageMimeFromMagicBytes(SAMPLE_JPEG_BYTES), "image/jpeg");
  assert.equal(detectImageMimeFromMagicBytes(SAMPLE_PNG_BYTES), "image/png");
  assert.equal(normalizeFluxDimension(5000), 1024);
  assert.equal(normalizeFluxDimension(100), 256);
  assert.equal(normalizeFluxDimension(513), 512);
  const built = buildFlux2KleinMultipart({ prompt: "ok", width: 512, height: 512, referenceImage: null });
  assert.ok(built.multipart.contentType.includes("multipart/form-data"));
  assert.ok(getNextUtcMidnightInfo(nowMs).resetAtUtc.endsWith("T00:00:00.000Z"));
});
