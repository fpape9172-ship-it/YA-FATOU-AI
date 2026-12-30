/**
 * SQLite-backed Durable Object for YA FATOU AI Studio Images.
 *
 * Provides strictly consistent, single-threaded atomic checks for:
 *  - JWT jti anti-replay (consumed once, kept until exp + skew)
 *  - Per-device in-flight concurrency lock (TTL fallback for crashed workers)
 *  - Per-device daily cap (5 ops / UTC day)
 *  - Secondary per-IP-hash daily cap (15 ops / UTC day, mitigates UUID resets)
 *  - Global account Neuron safety cap (9,000 Neurons / UTC day under the 10,000 free pool)
 *
 * Uses parameterized SQL bindings exclusively — zero string concatenation with inputs.
 */

const DEFAULT_DEVICE_LIMIT = 5;
const DEFAULT_IP_LIMIT = 15;
const DEFAULT_GLOBAL_NEURON_LIMIT = 9000;
const DEFAULT_LOCK_TTL_MS = 75_000;
const JTI_SKEW_RETENTION_SEC = 60;

export function getUtcDayString(nowMs) {
  return new Date(nowMs).toISOString().slice(0, 10);
}

export function getNextUtcMidnightInfo(nowMs) {
  const date = new Date(nowMs);
  const nextMidnightMs = Date.UTC(
    date.getUTCFullYear(),
    date.getUTCMonth(),
    date.getUTCDate() + 1,
    0,
    0,
    0,
    0
  );
  const retryAfterSeconds = Math.max(1, Math.ceil((nextMidnightMs - nowMs) / 1000));
  return {
    resetAtUtc: new Date(nextMidnightMs).toISOString(),
    retryAfterSeconds
  };
}

export function getYesterdayUtcDayString(nowMs) {
  return getUtcDayString(nowMs - 24 * 60 * 60 * 1000);
}

function readPositiveInt(value, fallback) {
  const num = Number(value);
  return Number.isFinite(num) && num > 0 ? Math.floor(num) : fallback;
}

function readFirstRow(cursor) {
  if (!cursor) return null;
  if (typeof cursor.toArray === "function") {
    const rows = cursor.toArray();
    return rows.length > 0 ? rows[0] : null;
  }
  for (const row of cursor) {
    return row;
  }
  return null;
}

export class ImageGuardDurableObject {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env || {};
    this.sql = ctx.storage.sql;
    this.schemaReady = false;
  }

  ensureSchema() {
    if (this.schemaReady) return;
    this.sql.exec(
      `CREATE TABLE IF NOT EXISTS consumed_jti (
        jti TEXT PRIMARY KEY,
        exp_epoch INTEGER NOT NULL
      )`
    );
    this.sql.exec(
      `CREATE TABLE IF NOT EXISTS daily_device_usage (
        day TEXT NOT NULL,
        device_id TEXT NOT NULL,
        count INTEGER NOT NULL,
        PRIMARY KEY (day, device_id)
      )`
    );
    this.sql.exec(
      `CREATE TABLE IF NOT EXISTS daily_ip_usage (
        day TEXT NOT NULL,
        ip_hash TEXT NOT NULL,
        count INTEGER NOT NULL,
        PRIMARY KEY (day, ip_hash)
      )`
    );
    this.sql.exec(
      `CREATE TABLE IF NOT EXISTS daily_global_usage (
        day TEXT PRIMARY KEY,
        neurons_used INTEGER NOT NULL,
        ops_count INTEGER NOT NULL
      )`
    );
    this.sql.exec(
      `CREATE TABLE IF NOT EXISTS device_locks (
        device_id TEXT PRIMARY KEY,
        request_id TEXT NOT NULL,
        expires_at_ms INTEGER NOT NULL
      )`
    );
    this.sql.exec(
      `CREATE TABLE IF NOT EXISTS active_reservations (
        request_id TEXT PRIMARY KEY,
        day TEXT NOT NULL,
        device_id TEXT NOT NULL,
        ip_hash TEXT NOT NULL,
        neurons_reserved INTEGER NOT NULL
      )`
    );
    this.schemaReady = true;
  }

  runTransaction(fn) {
    if (typeof this.ctx.storage.transactionSync === "function") {
      return this.ctx.storage.transactionSync(fn);
    }
    return fn();
  }

  cleanupExpired(nowMs, yesterdayDay) {
    const nowSec = Math.floor(nowMs / 1000);
    this.sql.exec(`DELETE FROM consumed_jti WHERE exp_epoch <= ?`, nowSec);
    this.sql.exec(`DELETE FROM device_locks WHERE expires_at_ms <= ?`, nowMs);
    this.sql.exec(`DELETE FROM daily_device_usage WHERE day < ?`, yesterdayDay);
    this.sql.exec(`DELETE FROM daily_ip_usage WHERE day < ?`, yesterdayDay);
    this.sql.exec(`DELETE FROM daily_global_usage WHERE day < ?`, yesterdayDay);
  }

  reserve(payload) {
    this.ensureSchema();
    const nowMs = typeof payload.nowMs === "number" && Number.isFinite(payload.nowMs)
      ? Math.floor(payload.nowMs)
      : Date.now();
    const day = getUtcDayString(nowMs);
    const yesterdayDay = getYesterdayUtcDayString(nowMs);
    const { resetAtUtc, retryAfterSeconds } = getNextUtcMidnightInfo(nowMs);

    const deviceLimit = readPositiveInt(payload.deviceLimit ?? this.env.DAILY_DEVICE_LIMIT, DEFAULT_DEVICE_LIMIT);
    const ipLimit = readPositiveInt(payload.ipLimit ?? this.env.DAILY_IP_LIMIT, DEFAULT_IP_LIMIT);
    const globalNeuronLimit = readPositiveInt(
      payload.globalNeuronLimit ?? this.env.DAILY_GLOBAL_NEURON_LIMIT,
      DEFAULT_GLOBAL_NEURON_LIMIT
    );
    const lockTtlMs = readPositiveInt(payload.lockTtlMs ?? this.env.IN_FLIGHT_LOCK_TTL_MS, DEFAULT_LOCK_TTL_MS);

    const jti = String(payload.jti || "").trim();
    const expEpoch = Math.floor(Number(payload.expEpoch || 0)) + JTI_SKEW_RETENTION_SEC;
    const deviceId = String(payload.deviceId || "").trim();
    const ipHash = String(payload.ipHash || "").trim();
    const requestId = String(payload.requestId || "").trim();
    const estimatedNeurons = readPositiveInt(payload.estimatedNeurons, 105);

    if (!jti || !deviceId || !ipHash || !requestId) {
      return {
        ok: false,
        status: 400,
        code: "INVALID_RESERVATION",
        scope: "request",
        message: "Paramètres de réservation de quota invalides.",
        retryAfterSeconds: 0,
        resetAtUtc
      };
    }

    return this.runTransaction(() => {
      this.cleanupExpired(nowMs, yesterdayDay);

      // 1. Atomic jti replay check
      const existingJti = readFirstRow(
        this.sql.exec(`SELECT jti FROM consumed_jti WHERE jti = ? LIMIT 1`, jti)
      );
      if (existingJti) {
        return {
          ok: false,
          status: 401,
          code: "TOKEN_REPLAYED",
          scope: "app_check",
          message: "Jeton de sécurité Firebase App Check déjà utilisé (rejeu bloqué).",
          retryAfterSeconds: 0,
          resetAtUtc
        };
      }

      // 2. Atomic per-device concurrency lock check
      const existingLock = readFirstRow(
        this.sql.exec(
          `SELECT request_id, expires_at_ms FROM device_locks WHERE device_id = ? LIMIT 1`,
          deviceId
        )
      );
      if (existingLock && Number(existingLock.expires_at_ms) > nowMs) {
        const waitSec = Math.max(1, Math.min(30, Math.ceil((Number(existingLock.expires_at_ms) - nowMs) / 1000)));
        return {
          ok: false,
          status: 429,
          code: "CONCURRENT_REQUEST",
          scope: "concurrency",
          message: "Une génération d’image est déjà en cours pour cet appareil. Patientez quelques secondes.",
          retryAfterSeconds: waitSec,
          resetAtUtc
        };
      }

      // 3. Per-device daily cap (5 ops/UTC day)
      const deviceRow = readFirstRow(
        this.sql.exec(
          `SELECT count FROM daily_device_usage WHERE day = ? AND device_id = ? LIMIT 1`,
          day,
          deviceId
        )
      );
      const deviceCount = deviceRow ? Number(deviceRow.count) : 0;
      if (deviceCount >= deviceLimit) {
        return {
          ok: false,
          status: 429,
          code: "DEVICE_DAILY_LIMIT",
          scope: "device",
          message: `Limite quotidienne atteinte pour cet appareil (${deviceLimit}/${deviceLimit} images). Réessayez après 00h00 UTC.`,
          retryAfterSeconds,
          resetAtUtc,
          quota: { limit: deviceLimit, remaining: 0, resetAtUtc }
        };
      }

      // 4. Secondary per-IP daily cap
      const ipRow = readFirstRow(
        this.sql.exec(
          `SELECT count FROM daily_ip_usage WHERE day = ? AND ip_hash = ? LIMIT 1`,
          day,
          ipHash
        )
      );
      const ipCount = ipRow ? Number(ipRow.count) : 0;
      if (ipCount >= ipLimit) {
        return {
          ok: false,
          status: 429,
          code: "IP_DAILY_LIMIT",
          scope: "network",
          message: "Limite quotidienne atteinte depuis cette connexion réseau. Réessayez après 00h00 UTC.",
          retryAfterSeconds,
          resetAtUtc,
          quota: { limit: deviceLimit, remaining: Math.max(0, deviceLimit - deviceCount), resetAtUtc }
        };
      }

      // 5. Global daily Neurons safety cap (9,000 Neurons/UTC day)
      const globalRow = readFirstRow(
        this.sql.exec(
          `SELECT neurons_used, ops_count FROM daily_global_usage WHERE day = ? LIMIT 1`,
          day
        )
      );
      const neuronsUsed = globalRow ? Number(globalRow.neurons_used) : 0;
      if (neuronsUsed + estimatedNeurons > globalNeuronLimit) {
        return {
          ok: false,
          status: 429,
          code: "GLOBAL_DAILY_LIMIT",
          scope: "global",
          message: "Le service gratuit de génération d’images a atteint sa limite quotidienne globale. Réessayez après 00h00 UTC.",
          retryAfterSeconds,
          resetAtUtc,
          quota: { limit: deviceLimit, remaining: 0, resetAtUtc },
          globalNeuronsUsed: neuronsUsed,
          globalNeuronLimit
        };
      }

      // 6. Commit all mutations atomically
      const newDeviceCount = deviceCount + 1;
      const newIpCount = ipCount + 1;
      const newNeuronsUsed = neuronsUsed + estimatedNeurons;
      const newOpsCount = (globalRow ? Number(globalRow.ops_count) : 0) + 1;

      this.sql.exec(
        `INSERT INTO consumed_jti (jti, exp_epoch) VALUES (?, ?)`,
        jti,
        expEpoch
      );
      this.sql.exec(
        `INSERT OR REPLACE INTO device_locks (device_id, request_id, expires_at_ms) VALUES (?, ?, ?)`,
        deviceId,
        requestId,
        nowMs + lockTtlMs
      );
      this.sql.exec(
        `INSERT INTO daily_device_usage (day, device_id, count) VALUES (?, ?, ?)
         ON CONFLICT(day, device_id) DO UPDATE SET count = excluded.count`,
        day,
        deviceId,
        newDeviceCount
      );
      this.sql.exec(
        `INSERT INTO daily_ip_usage (day, ip_hash, count) VALUES (?, ?, ?)
         ON CONFLICT(day, ip_hash) DO UPDATE SET count = excluded.count`,
        day,
        ipHash,
        newIpCount
      );
      this.sql.exec(
        `INSERT INTO daily_global_usage (day, neurons_used, ops_count) VALUES (?, ?, ?)
         ON CONFLICT(day) DO UPDATE SET neurons_used = excluded.neurons_used, ops_count = excluded.ops_count`,
        day,
        newNeuronsUsed,
        newOpsCount
      );
      this.sql.exec(
        `INSERT INTO active_reservations (request_id, day, device_id, ip_hash, neurons_reserved) VALUES (?, ?, ?, ?, ?)`,
        requestId,
        day,
        deviceId,
        ipHash,
        estimatedNeurons
      );

      return {
        ok: true,
        day,
        quota: {
          limit: deviceLimit,
          remaining: Math.max(0, deviceLimit - newDeviceCount),
          resetAtUtc
        },
        globalNeuronsUsed: newNeuronsUsed,
        globalNeuronLimit
      };
    });
  }

  release(payload) {
    this.ensureSchema();
    const requestId = String(payload.requestId || "").trim();
    const succeeded = Boolean(payload.succeeded);
    const dispatchStarted = Boolean(payload.dispatchStarted);
    const deviceLimit = readPositiveInt(payload.deviceLimit ?? this.env.DAILY_DEVICE_LIMIT, DEFAULT_DEVICE_LIMIT);
    const nowMs = typeof payload.nowMs === "number" && Number.isFinite(payload.nowMs)
      ? Math.floor(payload.nowMs)
      : Date.now();
    const { resetAtUtc } = getNextUtcMidnightInfo(nowMs);

    if (!requestId) {
      return { ok: false, status: 400 };
    }

    return this.runTransaction(() => {
      const resRow = readFirstRow(
        this.sql.exec(
          `SELECT day, device_id, ip_hash, neurons_reserved FROM active_reservations WHERE request_id = ? LIMIT 1`,
          requestId
        )
      );
      if (!resRow) {
        return { ok: true, alreadyReleased: true };
      }

      const day = String(resRow.day);
      const deviceId = String(resRow.device_id);
      const ipHash = String(resRow.ip_hash);
      const neuronsReserved = Number(resRow.neurons_reserved);

      // Release concurrency lock only if still owned by this requestId
      this.sql.exec(
        `DELETE FROM device_locks WHERE device_id = ? AND request_id = ?`,
        deviceId,
        requestId
      );
      this.sql.exec(`DELETE FROM active_reservations WHERE request_id = ?`, requestId);

      // If no image was delivered, refund user/IP daily allowance so outages don't punish users.
      // Conservatively refund global Neurons ONLY if inference was never dispatched to Cloudflare AI.
      if (!succeeded) {
        this.sql.exec(
          `UPDATE daily_device_usage SET count = MAX(0, count - 1) WHERE day = ? AND device_id = ?`,
          day,
          deviceId
        );
        this.sql.exec(
          `UPDATE daily_ip_usage SET count = MAX(0, count - 1) WHERE day = ? AND ip_hash = ?`,
          day,
          ipHash
        );
        if (!dispatchStarted && neuronsReserved > 0) {
          this.sql.exec(
            `UPDATE daily_global_usage
             SET neurons_used = MAX(0, neurons_used - ?), ops_count = MAX(0, ops_count - 1)
             WHERE day = ?`,
            neuronsReserved,
            day
          );
        }
      }

      const updatedDevice = readFirstRow(
        this.sql.exec(
          `SELECT count FROM daily_device_usage WHERE day = ? AND device_id = ? LIMIT 1`,
          day,
          deviceId
        )
      );
      const count = updatedDevice ? Number(updatedDevice.count) : 0;
      const updatedGlobal = readFirstRow(
        this.sql.exec(`SELECT neurons_used FROM daily_global_usage WHERE day = ? LIMIT 1`, day)
      );
      return {
        ok: true,
        refundedDeviceQuota: !succeeded,
        refundedGlobalNeurons: !succeeded && !dispatchStarted,
        quota: {
          limit: deviceLimit,
          remaining: Math.max(0, deviceLimit - count),
          resetAtUtc
        },
        globalNeuronsUsed: updatedGlobal ? Number(updatedGlobal.neurons_used) : 0
      };
    });
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (request.method !== "POST") {
      return new Response(JSON.stringify({ ok: false, code: "METHOD_NOT_ALLOWED" }), {
        status: 405,
        headers: { "Content-Type": "application/json" }
      });
    }
    let body;
    try {
      body = await request.json();
    } catch {
      return new Response(JSON.stringify({ ok: false, code: "INVALID_JSON" }), {
        status: 400,
        headers: { "Content-Type": "application/json" }
      });
    }

    if (url.pathname === "/reserve") {
      const result = this.reserve(body);
      return new Response(JSON.stringify(result), {
        status: result.ok ? 200 : result.status || 400,
        headers: { "Content-Type": "application/json" }
      });
    }
    if (url.pathname === "/release") {
      const result = this.release(body);
      return new Response(JSON.stringify(result), {
        status: result.ok ? 200 : result.status || 400,
        headers: { "Content-Type": "application/json" }
      });
    }
    return new Response(JSON.stringify({ ok: false, code: "NOT_FOUND" }), {
      status: 404,
      headers: { "Content-Type": "application/json" }
    });
  }
}
