import assert from "node:assert/strict";
import crypto from "node:crypto";
import { describe, it } from "node:test";
import { AuthError } from "../src/auth.js";
import { assertSafeHttpsUrl, loadConfig } from "../src/config.js";
import { createWaveClient, verifyWaveSignature } from "../src/providers/wave.js";
import { createPaymentServer } from "../src/server.js";
import { createInMemoryStore } from "../src/store.js";

function signWave(rawBody, secret, ts = Math.floor(Date.now() / 1000)) {
  const mac = crypto
    .createHmac("sha256", secret)
    .update(Buffer.concat([Buffer.from(String(ts)), Buffer.from(rawBody)]))
    .digest("hex");
  return `t=${ts},v1=${mac}`;
}

async function withServer(deps, fn) {
  const server = createPaymentServer(deps);
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  try {
    await fn(`http://127.0.0.1:${port}`);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
}

describe("YA FATOU AI Wave Business payment backend", () => {
  it("blocks insecure http, localhost, metadata and untrusted redirect URLs", () => {
    assert.throws(() => assertSafeHttpsUrl("http://checkout.wave.com/abc", ["wave.com"]));
    assert.throws(() => assertSafeHttpsUrl("https://localhost/abc", ["wave.com"]));
    assert.throws(() => assertSafeHttpsUrl("https://169.254.169.254/latest/meta-data", ["wave.com"]));
    assert.throws(() => assertSafeHttpsUrl("https://evil.example/pay", ["wave.com"]));
    assert.equal(
      assertSafeHttpsUrl("https://pay.wave.com/c/cos-123", ["wave.com"]),
      "https://pay.wave.com/c/cos-123"
    );
  });

  it("verifies Wave-Signature HMAC and rejects tampered or stale signatures", () => {
    const secret = "whsec_test_123456";
    const body = JSON.stringify({ type: "checkout.session.completed", data: { id: "cos_1" } });
    const now = 1_750_000_000;
    assert.equal(verifyWaveSignature(body, signWave(body, secret, now), secret, now), true);
    assert.equal(verifyWaveSignature(body + " ", signWave(body, secret, now), secret, now), false);
    assert.equal(verifyWaveSignature(body, signWave(body, "wrong_secret", now), secret, now), false);
    assert.equal(verifyWaveSignature(body, signWave(body, secret, now - 600), secret, now), false);
  });

  it("returns 503 when Wave Business credentials are missing and exposes FALL BUSINESS beneficiary", async () => {
    const config = loadConfig({});
    const store = createInMemoryStore();
    const authVerifier = async () => ({ uid: "user_1", email: "test@example.com" });

    await withServer({ config, store, authVerifier }, async (baseUrl) => {
      const health = await fetch(`${baseUrl}/health`).then((r) => r.json());
      assert.equal(health.providers.WAVE, false);
      assert.equal(health.providers.ORANGE_MONEY, undefined);
      assert.equal(health.beneficiary.name, "FALL BUSINESS");
      assert.equal(health.beneficiary.waveMerchantId, "M_sn_1EflkmOAk_LN");
      assert.equal(health.beneficiary.waveStaticLinkSupportsAutomatedVerification, false);

      const plans = await fetch(`${baseUrl}/api/plans`).then((r) => r.json());
      assert.deepEqual(plans.providers, ["WAVE"]);
      assert.equal(plans.beneficiary.name, "FALL BUSINESS");
      assert.equal(plans.beneficiary.waveStaticLinkFixedAmountXof, 3000);
      assert.equal(plans.beneficiary.waveStaticLinkSupportsAutomatedVerification, false);

      const res = await fetch(`${baseUrl}/api/payments/checkout`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: "Bearer ok" },
        body: JSON.stringify({ planId: "monthly", provider: "WAVE" }),
      });
      assert.equal(res.status, 503);
      const body = await res.json();
      assert.equal(body.error, "PAYMENT_PROVIDER_NOT_CONFIGURED");
    });
  });

  it("rejects unauthenticated requests, ORANGE_MONEY temporarily, and any PIN field", async () => {
    const config = loadConfig({});
    const store = createInMemoryStore();
    const authVerifier = async (hdr) => {
      if (hdr !== "Bearer valid") throw new AuthError();
      return { uid: "user_1", email: "test@example.com" };
    };

    await withServer({ config, store, authVerifier }, async (baseUrl) => {
      const unauth = await fetch(`${baseUrl}/api/subscriptions/me`);
      assert.equal(unauth.status, 401);

      const omRes = await fetch(`${baseUrl}/api/payments/checkout`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: "Bearer valid" },
        body: JSON.stringify({ planId: "monthly", provider: "ORANGE_MONEY" }),
      });
      assert.equal(omRes.status, 400);
      assert.equal((await omRes.json()).error, "INVALID_PROVIDER");

      const pinRes = await fetch(`${baseUrl}/api/payments/checkout`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: "Bearer valid" },
        body: JSON.stringify({ planId: "monthly", provider: "WAVE", pin: "1234" }),
      });
      assert.equal(pinRes.status, 400);
      assert.equal((await pinRes.json()).error, "PIN_FORBIDDEN");
    });
  });

  it("enforces server-side XOF pricing, rejects mismatch, prevents double activation, and isolates users", async () => {
    const secret = "wave_secret_test";
    const config = loadConfig({
      PUBLIC_BASE_URL: "https://payments.yafatou.example",
      WAVE_API_KEY: "wave_live_mock",
      WAVE_WEBHOOK_SECRET: secret,
    });
    const store = createInMemoryStore();
    const authVerifier = async (hdr) => {
      if (hdr === "Bearer alice") return { uid: "user_alice", email: "alice@example.com" };
      if (hdr === "Bearer bob") return { uid: "user_bob", email: "bob@example.com" };
      throw new AuthError();
    };

    const sessions = new Map();
    let seq = 0;

    const mockFetch = async (url, opts = {}) => {
      if (String(url).endsWith("/v1/checkout/sessions") && opts.method === "POST") {
        const sent = JSON.parse(opts.body);
        seq += 1;
        const id = `cos_wave_00${seq}`;
        sessions.set(id, {
          id,
          client_reference: sent.client_reference,
          payment_status: "processing",
          checkout_status: "open",
          amount: sent.amount,
          currency: sent.currency,
        });
        return new Response(
          JSON.stringify({ id, wave_launch_url: `https://pay.wave.com/c/${id}` }),
          { status: 200 }
        );
      }
      const match = String(url).match(/\/v1\/checkout\/sessions\/(cos_wave_\d+)$/);
      if (match) {
        return new Response(JSON.stringify(sessions.get(match[1])), { status: 200 });
      }
      throw new Error(`Unexpected URL: ${url}`);
    };

    const waveClient = createWaveClient(config, mockFetch);

    await withServer({ config, store, authVerifier, waveClient }, async (baseUrl) => {
      // Alice chooses monthly (2 500 FCFA) — server ignores client tampering (amountXof: 1)
      const checkoutAlice = await fetch(`${baseUrl}/api/payments/checkout`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: "Bearer alice" },
        body: JSON.stringify({ planId: "monthly", provider: "WAVE", amountXof: 1 }),
      }).then((r) => r.json());
      assert.equal(checkoutAlice.amountXof, 2500);
      assert.equal(checkoutAlice.beneficiary, "FALL BUSINESS");

      // Bob chooses yearly (24 000 FCFA) concurrently
      const checkoutBob = await fetch(`${baseUrl}/api/payments/checkout`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: "Bearer bob" },
        body: JSON.stringify({ planId: "yearly", provider: "WAVE" }),
      }).then((r) => r.json());
      assert.equal(checkoutBob.amountXof, 24000);

      // Multi-user isolation: Bob CANNOT inspect Alice's transaction
      const crossRead = await fetch(`${baseUrl}/api/payments/transactions/${checkoutAlice.txId}`, {
        headers: { Authorization: "Bearer bob" },
      });
      assert.equal(crossRead.status, 404);

      // Reject amount mismatch on Alice's webhook even with valid HMAC
      sessions.set("cos_wave_001", {
        ...sessions.get("cos_wave_001"),
        payment_status: "succeeded",
        checkout_status: "complete",
        amount: "100",
      });
      const aliceHook = JSON.stringify({
        type: "checkout.session.completed",
        data: { id: "cos_wave_001", client_reference: checkoutAlice.txId },
      });
      const mismatchRes = await fetch(`${baseUrl}/api/webhooks/wave`, {
        method: "POST",
        headers: { "Content-Type": "application/json", "Wave-Signature": signWave(aliceHook, secret) },
        body: aliceHook,
      });
      assert.equal(mismatchRes.status, 400);

      // Confirm Alice exact 2 500 FCFA -> activates Alice only; Bob stays FREE
      sessions.set("cos_wave_001", { ...sessions.get("cos_wave_001"), amount: "2500" });
      const okAlice = await fetch(`${baseUrl}/api/webhooks/wave`, {
        method: "POST",
        headers: { "Content-Type": "application/json", "Wave-Signature": signWave(aliceHook, secret) },
        body: aliceHook,
      });
      assert.equal(okAlice.status, 200);
      assert.equal((await okAlice.json()).alreadyProcessed, false);

      // Duplicate webhook MUST be idempotent (no double extension!)
      const dupAlice = await fetch(`${baseUrl}/api/webhooks/wave`, {
        method: "POST",
        headers: { "Content-Type": "application/json", "Wave-Signature": signWave(aliceHook, secret) },
        body: aliceHook,
      });
      assert.equal(dupAlice.status, 200);
      assert.equal((await dupAlice.json()).alreadyProcessed, true);

      const aliceSub = await fetch(`${baseUrl}/api/subscriptions/me`, {
        headers: { Authorization: "Bearer alice" },
      }).then((r) => r.json());
      const bobSub = await fetch(`${baseUrl}/api/subscriptions/me`, {
        headers: { Authorization: "Bearer bob" },
      }).then((r) => r.json());
      assert.equal(aliceSub.isActive, true);
      assert.equal(aliceSub.planId, "monthly");
      assert.equal(bobSub.isActive, false);
      assert.equal(bobSub.status, "FREE");
    });
  });
});
