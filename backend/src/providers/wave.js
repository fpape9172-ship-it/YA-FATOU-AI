import crypto from "node:crypto";
import { assertSafeHttpsUrl, isWaveConfigured } from "../config.js";

const WAVE_ALLOWED_REDIRECT_HOSTS = ["wave.com", "checkout.wave.com", "pay.wave.com"];
const WAVE_SIGNATURE_MAX_AGE_SECONDS = 300;

export class PaymentConfigError extends Error {
  constructor(message, code = "PAYMENT_PROVIDER_NOT_CONFIGURED") {
    super(message);
    this.name = "PaymentConfigError";
    this.code = code;
    this.statusCode = 503;
  }
}

export class PaymentProviderError extends Error {
  constructor(message, code = "PAYMENT_PROVIDER_ERROR", statusCode = 502) {
    super(message);
    this.name = "PaymentProviderError";
    this.code = code;
    this.statusCode = statusCode;
  }
}

/**
 * Verifies the Wave-Signature header: "t=<unix_seconds>,v1=<hex_hmac_sha256>[,v1=<hex>...]".
 * Signs "<timestamp><rawBody>" with WAVE_WEBHOOK_SECRET using HMAC-SHA256.
 */
export function verifyWaveSignature(rawBody, signatureHeader, webhookSecret, nowSeconds = Math.floor(Date.now() / 1000)) {
  if (!webhookSecret || typeof signatureHeader !== "string" || !signatureHeader.trim()) {
    return false;
  }
  const parts = signatureHeader.split(",").map((part) => part.trim());
  let timestamp = null;
  const signatures = [];

  for (const part of parts) {
    const eqIndex = part.indexOf("=");
    if (eqIndex <= 0) continue;
    const key = part.slice(0, eqIndex).trim();
    const val = part.slice(eqIndex + 1).trim();
    if (key === "t" && /^\d+$/.test(val)) {
      timestamp = Number.parseInt(val, 10);
    } else if (key === "v1" && /^[a-fA-F0-9]{64}$/.test(val)) {
      signatures.push(val.toLowerCase());
    }
  }

  if (timestamp === null || signatures.length === 0) {
    return false;
  }
  if (Math.abs(nowSeconds - timestamp) > WAVE_SIGNATURE_MAX_AGE_SECONDS) {
    return false;
  }

  const payload = Buffer.concat([
    Buffer.from(String(timestamp), "utf8"),
    Buffer.isBuffer(rawBody) ? rawBody : Buffer.from(String(rawBody ?? ""), "utf8"),
  ]);
  const expectedHex = crypto
    .createHmac("sha256", webhookSecret)
    .update(payload)
    .digest("hex")
    .toLowerCase();
  const expectedBuf = Buffer.from(expectedHex, "hex");

  return signatures.some((sig) => {
    const sigBuf = Buffer.from(sig, "hex");
    if (sigBuf.length !== expectedBuf.length) return false;
    return crypto.timingSafeEqual(sigBuf, expectedBuf);
  });
}

export function createWaveClient(config, fetchImpl = globalThis.fetch) {
  function assertConfigured() {
    if (!isWaveConfigured(config)) {
      throw new PaymentConfigError(
        "Le paiement Wave n'est pas encore configuré sur le serveur."
      );
    }
  }

  async function createCheckoutSession({ txId, plan }) {
    assertConfigured();
    const baseUrl = assertSafeHttpsUrl(config.wave.baseUrl, ["wave.com"]);
    const successUrl = `${config.publicBaseUrl}/payment/return?status=success&txId=${encodeURIComponent(txId)}`;
    const errorUrl = `${config.publicBaseUrl}/payment/return?status=error&txId=${encodeURIComponent(txId)}`;

    const response = await fetchImpl(`${baseUrl}/v1/checkout/sessions`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${config.wave.apiKey}`,
        "Content-Type": "application/json",
        Accept: "application/json",
      },
      body: JSON.stringify({
        amount: String(plan.amountXof),
        currency: plan.currency,
        client_reference: txId,
        success_url: successUrl,
        error_url: errorUrl,
      }),
      signal: AbortSignal.timeout(15000),
    });

    if (!response.ok) {
      throw new PaymentProviderError(
        "Wave a refusé la création de la session de paiement.",
        "WAVE_SESSION_ERROR",
        502
      );
    }

    const body = await response.json();
    const providerSessionId = typeof body?.id === "string" ? body.id.trim() : "";
    const checkoutUrl = assertSafeHttpsUrl(body?.wave_launch_url, WAVE_ALLOWED_REDIRECT_HOSTS);
    if (!providerSessionId) {
      throw new PaymentProviderError(
        "Réponse Wave invalide (identifiant de session manquant).",
        "WAVE_INVALID_RESPONSE",
        502
      );
    }

    return {
      providerSessionId,
      checkoutUrl,
    };
  }

  async function fetchCheckoutSession(providerSessionId) {
    assertConfigured();
    if (!providerSessionId || !/^[a-zA-Z0-9_-]{3,128}$/.test(providerSessionId)) {
      throw new PaymentProviderError("Identifiant de session Wave invalide.", "WAVE_INVALID_ID", 400);
    }
    const baseUrl = assertSafeHttpsUrl(config.wave.baseUrl, ["wave.com"]);
    const response = await fetchImpl(`${baseUrl}/v1/checkout/sessions/${encodeURIComponent(providerSessionId)}`, {
      method: "GET",
      headers: {
        Authorization: `Bearer ${config.wave.apiKey}`,
        Accept: "application/json",
      },
      signal: AbortSignal.timeout(15000),
    });

    if (!response.ok) {
      throw new PaymentProviderError(
        "Impossible de vérifier la transaction auprès de Wave.",
        "WAVE_VERIFY_ERROR",
        502
      );
    }

    const body = await response.json();
    return {
      id: String(body?.id || ""),
      clientReference: String(body?.client_reference || ""),
      paymentStatus: String(body?.payment_status || "").toLowerCase(),
      checkoutStatus: String(body?.checkout_status || "").toLowerCase(),
      amount: Number.parseInt(String(body?.amount ?? ""), 10),
      currency: String(body?.currency || "").toUpperCase(),
      isSucceeded:
        String(body?.payment_status || "").toLowerCase() === "succeeded" &&
        String(body?.checkout_status || "").toLowerCase() === "complete",
    };
  }

  return {
    isConfigured: () => isWaveConfigured(config),
    verifyWebhookSignature: (rawBody, signatureHeader, nowSeconds) =>
      verifyWaveSignature(rawBody, signatureHeader, config.wave.webhookSecret, nowSeconds),
    createCheckoutSession,
    fetchCheckoutSession,
  };
}
