import crypto from "node:crypto";
import fs from "node:fs";
import { computeNewExpiryMs } from "./plans.js";

export class StoreNotConfiguredError extends Error {
  constructor(message = "La base de données serveur des abonnements n'est pas configurée.") {
    super(message);
    this.name = "StoreNotConfiguredError";
    this.code = "STORE_NOT_CONFIGURED";
    this.statusCode = 503;
  }
}

function loadServiceAccount(config) {
  if (config.firebaseServiceAccountJson) {
    return JSON.parse(config.firebaseServiceAccountJson);
  }
  if (config.googleApplicationCredentials && fs.existsSync(config.googleApplicationCredentials)) {
    return JSON.parse(fs.readFileSync(config.googleApplicationCredentials, "utf8"));
  }
  return null;
}

function toFirestoreValue(value) {
  if (value === null || value === undefined) return { nullValue: null };
  if (typeof value === "boolean") return { booleanValue: value };
  if (typeof value === "number") {
    return Number.isInteger(value) ? { integerValue: String(value) } : { doubleValue: value };
  }
  if (typeof value === "string") return { stringValue: value };
  if (value instanceof Date) return { timestampValue: value.toISOString() };
  if (typeof value === "object" && value.__timestampMs !== undefined) {
    return { timestampValue: new Date(value.__timestampMs).toISOString() };
  }
  throw new Error(`Unsupported Firestore value type: ${typeof value}`);
}

function fromFirestoreValue(val) {
  if (!val || typeof val !== "object") return null;
  if ("stringValue" in val) return val.stringValue;
  if ("integerValue" in val) return Number.parseInt(val.integerValue, 10);
  if ("doubleValue" in val) return Number(val.doubleValue);
  if ("booleanValue" in val) return val.booleanValue;
  if ("timestampValue" in val) return new Date(val.timestampValue).getTime();
  if ("nullValue" in val) return null;
  return null;
}

function docToObject(doc) {
  if (!doc || !doc.fields) return null;
  const out = {};
  for (const [k, v] of Object.entries(doc.fields)) {
    out[k] = fromFirestoreValue(v);
  }
  return out;
}

function objectToFields(obj) {
  const fields = {};
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined) {
      fields[k] = toFirestoreValue(v);
    }
  }
  return fields;
}

function createSignedJwt(serviceAccount) {
  const now = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: "RS256", typ: "JWT" })).toString("base64url");
  const claims = Buffer.from(
    JSON.stringify({
      iss: serviceAccount.client_email,
      scope: "https://www.googleapis.com/auth/datastore",
      aud: "https://oauth2.googleapis.com/token",
      iat: now,
      exp: now + 3600,
    })
  ).toString("base64url");
  const signer = crypto.createSign("RSA-SHA256");
  signer.update(`${header}.${claims}`);
  signer.end();
  const signature = signer.sign(serviceAccount.private_key).toString("base64url");
  return `${header}.${claims}.${signature}`;
}

export function createFirestoreStore(config, fetchImpl = globalThis.fetch) {
  const serviceAccount = loadServiceAccount(config);
  let cachedAccessToken = null;
  let accessTokenExpiryMs = 0;

  const baseDocUrl = `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(
    config.firebaseProjectId
  )}/databases/${encodeURIComponent(config.firestoreDatabaseId)}/documents`;

  function assertConfigured() {
    if (!serviceAccount?.client_email || !serviceAccount?.private_key) {
      throw new StoreNotConfiguredError();
    }
  }

  async function getAccessToken() {
    assertConfigured();
    if (cachedAccessToken && Date.now() < accessTokenExpiryMs - 60_000) {
      return cachedAccessToken;
    }
    const assertion = createSignedJwt(serviceAccount);
    const response = await fetchImpl("https://oauth2.googleapis.com/token", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=${encodeURIComponent(assertion)}`,
      signal: AbortSignal.timeout(10000),
    });
    if (!response.ok) {
      throw new Error("Impossible d'obtenir un jeton d'accès Firestore côté serveur.");
    }
    const body = await response.json();
    cachedAccessToken = body.access_token;
    accessTokenExpiryMs = Date.now() + (body.expires_in || 3600) * 1000;
    return cachedAccessToken;
  }

  async function firestoreRequest(method, docPath, body = null, query = "") {
    const token = await getAccessToken();
    const response = await fetchImpl(`${baseDocUrl}/${docPath}${query}`, {
      method,
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      body: body ? JSON.stringify(body) : undefined,
      signal: AbortSignal.timeout(10000),
    });
    if (response.status === 404) return null;
    if (!response.ok) {
      throw new Error(`Erreur Firestore serveur (${response.status}).`);
    }
    if (response.status === 204) return true;
    return response.json();
  }

  async function getSubscription(userId) {
    const doc = await firestoreRequest("GET", `users/${userId}/subscription/current`);
    return docToObject(doc);
  }

  async function getTransaction(userId, txId) {
    const doc = await firestoreRequest("GET", `users/${userId}/payment_transactions/${txId}`);
    return docToObject(doc);
  }

  async function getTransactionIndex(txId) {
    const doc = await firestoreRequest("GET", `server_payment_index/${txId}`);
    return docToObject(doc);
  }

  async function createPendingTransaction(tx) {
    assertConfigured();
    const fields = objectToFields({
      txId: tx.txId,
      userId: tx.userId,
      planId: tx.planId,
      provider: tx.provider,
      amountXof: tx.amountXof,
      currency: tx.currency,
      durationDays: tx.durationDays,
      status: "PENDING",
      providerSessionId: tx.providerSessionId,
      createdAt: { __timestampMs: tx.createdAtMs },
      updatedAt: { __timestampMs: tx.updatedAtMs },
    });
    await firestoreRequest("PATCH", `users/${tx.userId}/payment_transactions/${tx.txId}`, { fields });
    await firestoreRequest("PATCH", `server_payment_index/${tx.txId}`, {
      fields: objectToFields({
        txId: tx.txId,
        userId: tx.userId,
        provider: tx.provider,
        providerSessionId: tx.providerSessionId,
        notifToken: tx.notifToken || "",
        createdAt: { __timestampMs: tx.createdAtMs },
      }),
    });
    return tx;
  }

  async function markTransactionFailed(userId, txId, status, reason) {
    const existing = await getTransaction(userId, txId);
    if (!existing || existing.status === "SUCCEEDED") return existing;
    const nowMs = Date.now();
    const updated = {
      ...existing,
      status,
      failureReason: String(reason || "").slice(0, 300),
      updatedAtMs: nowMs,
    };
    await firestoreRequest("PATCH", `users/${userId}/payment_transactions/${txId}`, {
      fields: objectToFields({
        txId: existing.txId,
        userId: existing.userId,
        planId: existing.planId,
        provider: existing.provider,
        amountXof: existing.amountXof,
        currency: existing.currency,
        durationDays: existing.durationDays,
        status,
        providerSessionId: existing.providerSessionId,
        failureReason: updated.failureReason,
        createdAt: { __timestampMs: existing.createdAt },
        updatedAt: { __timestampMs: nowMs },
      }),
    });
    return updated;
  }

  async function markTransactionSucceededAndActivateSubscription({
    userId,
    txId,
    provider,
    providerSessionId,
    nowMs = Date.now(),
  }) {
    const tx = await getTransaction(userId, txId);
    if (!tx) throw new Error("Transaction introuvable.");
    if (tx.status === "SUCCEEDED") {
      const subscription = await getSubscription(userId);
      return { alreadyProcessed: true, transaction: tx, subscription };
    }

    const currentSub = await getSubscription(userId);
    const currentExpiryMs =
      currentSub && currentSub.status === "ACTIVE" ? Number(currentSub.expiresAt || 0) : 0;
    const newExpiryMs = computeNewExpiryMs(currentExpiryMs, tx.durationDays, nowMs);

    const nextSub = {
      userId,
      planId: tx.planId,
      status: "ACTIVE",
      provider,
      startedAt: currentSub?.status === "ACTIVE" && currentSub?.startedAt ? currentSub.startedAt : nowMs,
      expiresAt: newExpiryMs,
      lastTransactionId: txId,
      verifiedAt: nowMs,
      updatedAt: nowMs,
    };

    const token = await getAccessToken();
    const docRoot = `projects/${config.firebaseProjectId}/databases/${config.firestoreDatabaseId}/documents`;
    const commitRes = await fetchImpl(`${baseDocUrl}:commit`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        writes: [
          {
            update: {
              name: `${docRoot}/users/${userId}/payment_transactions/${txId}`,
              fields: objectToFields({
                txId: tx.txId,
                userId: tx.userId,
                planId: tx.planId,
                provider: tx.provider,
                amountXof: tx.amountXof,
                currency: tx.currency,
                durationDays: tx.durationDays,
                status: "SUCCEEDED",
                providerSessionId: providerSessionId || tx.providerSessionId,
                verifiedAt: { __timestampMs: nowMs },
                createdAt: { __timestampMs: tx.createdAt },
                updatedAt: { __timestampMs: nowMs },
              }),
            },
          },
          {
            update: {
              name: `${docRoot}/users/${userId}/subscription/current`,
              fields: objectToFields({
                userId: nextSub.userId,
                planId: nextSub.planId,
                status: nextSub.status,
                provider: nextSub.provider,
                startedAt: { __timestampMs: nextSub.startedAt },
                expiresAt: { __timestampMs: nextSub.expiresAt },
                lastTransactionId: nextSub.lastTransactionId,
                verifiedAt: { __timestampMs: nextSub.verifiedAt },
                updatedAt: { __timestampMs: nextSub.updatedAt },
              }),
            },
          },
        ],
      }),
      signal: AbortSignal.timeout(10000),
    });
    if (!commitRes.ok) {
      throw new Error(`Échec de la validation atomique Firestore (${commitRes.status}).`);
    }

    return {
      alreadyProcessed: false,
      transaction: { ...tx, status: "SUCCEEDED", verifiedAt: nowMs, updatedAt: nowMs },
      subscription: nextSub,
    };
  }

  return {
    isConfigured: () => Boolean(serviceAccount?.client_email && serviceAccount?.private_key),
    getSubscription,
    getTransaction,
    getTransactionIndex,
    createPendingTransaction,
    markTransactionFailed,
    markTransactionSucceededAndActivateSubscription,
  };
}

/**
 * Explicitly ONLY for automated unit tests. Never instantiated by server.js in production.
 */
export function createInMemoryStore() {
  const subscriptions = new Map();
  const transactions = new Map();
  const index = new Map();

  return {
    isConfigured: () => true,
    async getSubscription(userId) {
      return subscriptions.get(userId) || null;
    },
    async getTransaction(userId, txId) {
      return transactions.get(`${userId}:${txId}`) || null;
    },
    async getTransactionIndex(txId) {
      return index.get(txId) || null;
    },
    async createPendingTransaction(tx) {
      const stored = {
        ...tx,
        status: "PENDING",
        createdAt: tx.createdAtMs,
        updatedAt: tx.updatedAtMs,
      };
      transactions.set(`${tx.userId}:${tx.txId}`, stored);
      index.set(tx.txId, {
        txId: tx.txId,
        userId: tx.userId,
        provider: tx.provider,
        providerSessionId: tx.providerSessionId,
        notifToken: tx.notifToken || "",
      });
      return stored;
    },
    async markTransactionFailed(userId, txId, status, reason) {
      const key = `${userId}:${txId}`;
      const existing = transactions.get(key);
      if (!existing || existing.status === "SUCCEEDED") return existing || null;
      const updated = { ...existing, status, failureReason: reason, updatedAt: Date.now() };
      transactions.set(key, updated);
      return updated;
    },
    async markTransactionSucceededAndActivateSubscription({
      userId,
      txId,
      provider,
      providerSessionId,
      nowMs = Date.now(),
    }) {
      const key = `${userId}:${txId}`;
      const tx = transactions.get(key);
      if (!tx) throw new Error("Transaction introuvable.");
      if (tx.status === "SUCCEEDED") {
        return { alreadyProcessed: true, transaction: tx, subscription: subscriptions.get(userId) || null };
      }
      const current = subscriptions.get(userId);
      const currentExpiryMs = current && current.status === "ACTIVE" ? current.expiresAt : 0;
      const expiresAt = computeNewExpiryMs(currentExpiryMs, tx.durationDays, nowMs);
      const updatedTx = {
        ...tx,
        status: "SUCCEEDED",
        providerSessionId: providerSessionId || tx.providerSessionId,
        verifiedAt: nowMs,
        updatedAt: nowMs,
      };
      const nextSub = {
        userId,
        planId: tx.planId,
        status: "ACTIVE",
        provider,
        startedAt: current?.status === "ACTIVE" ? current.startedAt : nowMs,
        expiresAt,
        lastTransactionId: txId,
        verifiedAt: nowMs,
        updatedAt: nowMs,
      };
      transactions.set(key, updatedTx);
      subscriptions.set(userId, nextSub);
      return { alreadyProcessed: false, transaction: updatedTx, subscription: nextSub };
    },
  };
}
