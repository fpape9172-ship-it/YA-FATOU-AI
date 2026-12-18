import crypto from "node:crypto";
import http from "node:http";
import { fileURLToPath } from "node:url";
import { AuthError, createFirebaseAuthVerifier } from "./auth.js";
import { loadConfig } from "./config.js";
import { getPlanById, normalizeProvider, PLANS, SUPPORTED_PROVIDERS } from "./plans.js";
import { createWaveClient, PaymentConfigError, PaymentProviderError } from "./providers/wave.js";
import { createFirestoreStore, StoreNotConfiguredError } from "./store.js";

const MAX_BODY_BYTES = 64 * 1024;
const FORBIDDEN_PIN_KEYS = new Set([
  "pin",
  "codepin",
  "pin_code",
  "pincode",
  "secretcode",
  "secret_code",
  "otp",
  "password",
  "motdepasse",
]);

function hasForbiddenPinField(obj) {
  if (!obj || typeof obj !== "object") return false;
  for (const key of Object.keys(obj)) {
    if (FORBIDDEN_PIN_KEYS.has(key.toLowerCase().replace(/[^a-z_]/g, ""))) {
      return true;
    }
    if (typeof obj[key] === "object" && obj[key] !== null && hasForbiddenPinField(obj[key])) {
      return true;
    }
  }
  return false;
}

function readRawBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on("data", (chunk) => {
      total += chunk.length;
      if (total > MAX_BODY_BYTES) {
        req.destroy();
        reject(Object.assign(new Error("Requête trop volumineuse."), { statusCode: 413, code: "PAYLOAD_TOO_LARGE" }));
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
    return JSON.parse(raw.toString("utf8"));
  } catch {
    throw Object.assign(new Error("Format JSON invalide."), { statusCode: 400, code: "INVALID_JSON" });
  }
}

function setSecurityHeaders(res, origin, allowedOrigins) {
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("Cache-Control", "no-store");
  if (origin && allowedOrigins.includes(origin)) {
    res.setHeader("Access-Control-Allow-Origin", origin);
    res.setHeader("Vary", "Origin");
    res.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type");
    res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  }
}

function sendJson(res, statusCode, payload) {
  res.statusCode = statusCode;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.end(JSON.stringify(payload));
}

function sendHtml(res, statusCode, html) {
  res.statusCode = statusCode;
  res.setHeader("Content-Type", "text/html; charset=utf-8");
  res.end(html);
}

function serializeSubscription(sub, nowMs = Date.now()) {
  if (!sub || sub.status !== "ACTIVE" || Number(sub.expiresAt || 0) <= nowMs) {
    const expired = sub && sub.status === "ACTIVE" && Number(sub.expiresAt || 0) <= nowMs;
    return {
      planId: expired ? sub.planId : "free",
      status: expired ? "EXPIRED" : "FREE",
      isActive: false,
      provider: sub?.provider || null,
      expiresAtMs: sub?.expiresAt ? Number(sub.expiresAt) : 0,
      verifiedAtMs: sub?.verifiedAt ? Number(sub.verifiedAt) : 0,
      lastTransactionId: sub?.lastTransactionId || null,
    };
  }
  return {
    planId: sub.planId,
    status: "ACTIVE",
    isActive: true,
    provider: sub.provider || null,
    expiresAtMs: Number(sub.expiresAt),
    verifiedAtMs: Number(sub.verifiedAt || sub.updatedAt || nowMs),
    lastTransactionId: sub.lastTransactionId || null,
  };
}

function sanitizeTxResponse(tx) {
  return {
    txId: tx.txId,
    planId: tx.planId,
    provider: tx.provider,
    amountXof: tx.amountXof,
    currency: tx.currency,
    durationDays: tx.durationDays,
    status: tx.status,
    verifiedAtMs: tx.verifiedAt ? Number(tx.verifiedAt) : 0,
    updatedAtMs: Number(tx.updatedAt || tx.updatedAtMs || tx.createdAt || 0),
  };
}

export function createPaymentServer({
  config = loadConfig(),
  store = createFirestoreStore(config),
  authVerifier = createFirebaseAuthVerifier(config.firebaseProjectId),
  waveClient = createWaveClient(config),
} = {}) {
  const server = http.createServer(async (req, res) => {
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
      // Public health check — booleans only, never leaks secrets
      if (req.method === "GET" && path === "/health") {
        sendJson(res, 200, {
          status: "ok",
          service: "ya-fatou-ai-payments",
          beneficiary: {
            name: config.beneficiary.name,
            waveMerchantId: config.beneficiary.waveMerchantId,
            waveStaticLinkSupportsAutomatedVerification:
              config.beneficiary.waveStaticLinkSupportsAutomatedVerification,
          },
          storeConfigured: store.isConfigured(),
          providers: {
            WAVE: waveClient.isConfigured(),
          },
        });
        return;
      }

      // Public plans catalog
      if (req.method === "GET" && path === "/api/plans") {
        sendJson(res, 200, {
          beneficiary: config.beneficiary,
          plans: Object.values(PLANS),
          providers: SUPPORTED_PROVIDERS,
          pinPolicy: "NO_PIN_EVER_REQUESTED",
        });
        return;
      }

      // Simple HTTPS return page after Wave Business checkout
      if (req.method === "GET" && path === "/payment/return") {
        const txId = String(url.searchParams.get("txId") || "").replace(/[^a-zA-Z0-9_-]/g, "");
        sendHtml(
          res,
          200,
          `<!doctype html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>YA FATOU AI — Retour paiement</title></head><body style="background:#070B09;color:#EAFDF2;font-family:system-ui,sans-serif;padding:24px;text-align:center"><h1 style="color:#10B981">YA FATOU AI</h1><p>Bénéficiaire : <strong>${config.beneficiary.name}</strong></p><p>Vous pouvez retourner dans l'application YA FATOU AI.</p><p>L'abonnement Premium s'active uniquement après confirmation serveur réelle par Wave Business.</p>${txId ? `<p style="opacity:.7;font-size:12px">Référence : ${txId}</p>` : ""}</body></html>`
        );
        return;
      }

      // Verified subscription state for authenticated user
      if (req.method === "GET" && path === "/api/subscriptions/me") {
        const user = await authVerifier(req.headers.authorization);
        if (!store.isConfigured()) {
          throw new StoreNotConfiguredError();
        }
        const sub = await store.getSubscription(user.uid);
        sendJson(res, 200, serializeSubscription(sub));
        return;
      }

      // Create official checkout session (server sets price, currency & duration)
      if (req.method === "POST" && path === "/api/payments/checkout") {
        const user = await authVerifier(req.headers.authorization);
        const raw = await readRawBody(req);
        const body = parseJsonBody(raw);

        if (hasForbiddenPinField(body)) {
          sendJson(res, 400, {
            error: "PIN_FORBIDDEN",
            message: "YA FATOU AI ne demande et n'accepte jamais de code PIN Wave.",
          });
          return;
        }

        const plan = getPlanById(body.planId);
        if (!plan) {
          sendJson(res, 400, { error: "INVALID_PLAN", message: "Offre d'abonnement invalide." });
          return;
        }
        const provider = normalizeProvider(body.provider);
        if (!provider) {
          sendJson(res, 400, {
            error: "INVALID_PROVIDER",
            message: "Seul Wave Business est actuellement disponible pour les paiements Premium.",
          });
          return;
        }

        if (!store.isConfigured()) {
          throw new StoreNotConfiguredError();
        }

        const txId = `yf_${crypto.randomBytes(12).toString("hex")}`;
        const session = await waveClient.createCheckoutSession({ txId, plan });

        const nowMs = Date.now();
        await store.createPendingTransaction({
          txId,
          userId: user.uid,
          planId: plan.id,
          provider,
          amountXof: plan.amountXof,
          currency: plan.currency,
          durationDays: plan.durationDays,
          providerSessionId: session.providerSessionId,
          notifToken: session.notifToken || "",
          createdAtMs: nowMs,
          updatedAtMs: nowMs,
        });

        sendJson(res, 201, {
          txId,
          beneficiary: config.beneficiary.name,
          provider,
          planId: plan.id,
          amountXof: plan.amountXof,
          currency: plan.currency,
          durationDays: plan.durationDays,
          status: "PENDING",
          checkoutUrl: session.checkoutUrl,
        });
        return;
      }

      // Check transaction status (owner only) — double-checks provider API if still PENDING
      const txMatch = path.match(/^\/api\/payments\/transactions\/([a-zA-Z0-9_-]{3,128})$/);
      if (req.method === "GET" && txMatch) {
        const user = await authVerifier(req.headers.authorization);
        if (!store.isConfigured()) {
          throw new StoreNotConfiguredError();
        }
        const txId = txMatch[1];
        let tx = await store.getTransaction(user.uid, txId);
        if (!tx) {
          sendJson(res, 404, { error: "TRANSACTION_NOT_FOUND", message: "Transaction introuvable." });
          return;
        }

        if (tx.status === "PENDING" && tx.provider === "WAVE" && waveClient.isConfigured()) {
          const verified = await waveClient.fetchCheckoutSession(tx.providerSessionId);
          if (
            verified.isSucceeded &&
            verified.clientReference === tx.txId &&
            verified.amount === tx.amountXof &&
            verified.currency === tx.currency
          ) {
            const result = await store.markTransactionSucceededAndActivateSubscription({
              userId: user.uid,
              txId: tx.txId,
              provider: "WAVE",
              providerSessionId: verified.id,
            });
            tx = result.transaction;
          } else if (verified.checkoutStatus === "expired") {
            tx = await store.markTransactionFailed(user.uid, tx.txId, "EXPIRED", "Session Wave expirée");
          } else if (verified.paymentStatus === "cancelled" || verified.paymentStatus === "failed") {
            tx = await store.markTransactionFailed(user.uid, tx.txId, "FAILED", "Paiement Wave non finalisé");
          }
        }

        const sub = await store.getSubscription(user.uid);
        sendJson(res, 200, {
          transaction: sanitizeTxResponse(tx),
          subscription: serializeSubscription(sub),
        });
        return;
      }

      // Official Wave Webhook (HMAC-SHA256 + GET session verification + amount/currency match + idempotent)
      if (req.method === "POST" && path === "/api/webhooks/wave") {
        if (!waveClient.isConfigured()) {
          throw new PaymentConfigError("Webhook Wave non configuré.");
        }
        if (!store.isConfigured()) {
          throw new StoreNotConfiguredError();
        }
        const raw = await readRawBody(req);
        const sigHeader = req.headers["wave-signature"];
        if (!waveClient.verifyWebhookSignature(raw, sigHeader)) {
          sendJson(res, 401, { error: "INVALID_SIGNATURE", message: "Signature Wave invalide." });
          return;
        }

        const event = parseJsonBody(raw);
        const eventType = String(event?.type || "");
        const sessionData = event?.data || {};
        const txId = String(sessionData.client_reference || "");
        const providerSessionId = String(sessionData.id || "");

        if (!txId || !providerSessionId) {
          sendJson(res, 400, { error: "INVALID_EVENT", message: "Référence de transaction manquante." });
          return;
        }

        const idx = await store.getTransactionIndex(txId);
        if (!idx) {
          sendJson(res, 404, { error: "UNKNOWN_TRANSACTION", message: "Transaction inconnue." });
          return;
        }
        const tx = await store.getTransaction(idx.userId, txId);
        if (!tx || tx.provider !== "WAVE") {
          sendJson(res, 404, { error: "UNKNOWN_TRANSACTION", message: "Transaction Wave introuvable." });
          return;
        }

        if (eventType === "checkout.session.completed") {
          // Always double-check directly with Wave API before activating Premium
          const verified = await waveClient.fetchCheckoutSession(providerSessionId);
          if (
            !verified.isSucceeded ||
            verified.clientReference !== tx.txId ||
            verified.amount !== tx.amountXof ||
            verified.currency !== tx.currency
          ) {
            sendJson(res, 400, {
              error: "VERIFICATION_MISMATCH",
              message: "La transaction Wave n'a pas pu être confirmée avec le montant attendu.",
            });
            return;
          }
          const result = await store.markTransactionSucceededAndActivateSubscription({
            userId: idx.userId,
            txId,
            provider: "WAVE",
            providerSessionId: verified.id,
          });
          sendJson(res, 200, { ok: true, alreadyProcessed: result.alreadyProcessed });
          return;
        }

        if (eventType === "checkout.session.payment_failed") {
          await store.markTransactionFailed(idx.userId, txId, "FAILED", "Paiement Wave refusé");
        }
        sendJson(res, 200, { ok: true });
        return;
      }

      sendJson(res, 404, { error: "NOT_FOUND", message: "Route introuvable." });
    } catch (err) {
      if (err instanceof AuthError || err instanceof PaymentConfigError || err instanceof StoreNotConfiguredError || err instanceof PaymentProviderError) {
        sendJson(res, err.statusCode, { error: err.code, message: err.message });
        return;
      }
      if (err && typeof err.statusCode === "number") {
        sendJson(res, err.statusCode, { error: err.code || "BAD_REQUEST", message: err.message });
        return;
      }
      sendJson(res, 500, {
        error: "INTERNAL_ERROR",
        message: "Erreur interne du serveur de paiement.",
      });
    }
  });

  return server;
}

const isEntrypoint = process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1];
if (isEntrypoint) {
  const config = loadConfig();
  const server = createPaymentServer({ config });
  server.listen(config.port, "0.0.0.0", () => {
    console.log(
      JSON.stringify({
        event: "payment_server_started",
        port: config.port,
        beneficiary: config.beneficiary.name,
        waveConfigured: Boolean(config.wave.apiKey && config.wave.webhookSecret && config.publicBaseUrl),
      })
    );
  });
}
