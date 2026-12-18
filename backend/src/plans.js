export const PLANS = Object.freeze({
  monthly: Object.freeze({
    id: "monthly",
    label: "YA FATOU AI Premium — Mensuel",
    amountXof: 2500,
    currency: "XOF",
    durationDays: 30,
  }),
  yearly: Object.freeze({
    id: "yearly",
    label: "YA FATOU AI Premium — Annuel",
    amountXof: 24000,
    currency: "XOF",
    durationDays: 365,
  }),
});

export const SUPPORTED_PROVIDERS = Object.freeze(["WAVE"]);

export function getPlanById(planId) {
  if (typeof planId !== "string") return null;
  const key = planId.trim().toLowerCase();
  return Object.prototype.hasOwnProperty.call(PLANS, key) ? PLANS[key] : null;
}

export function normalizeProvider(provider) {
  if (typeof provider !== "string") return null;
  const value = provider.trim().toUpperCase();
  return SUPPORTED_PROVIDERS.includes(value) ? value : null;
}

export function computeNewExpiryMs(currentExpiryMs, durationDays, nowMs = Date.now()) {
  const baseMs = Number.isFinite(currentExpiryMs) && currentExpiryMs > nowMs
    ? currentExpiryMs
    : nowMs;
  return baseMs + durationDays * 24 * 60 * 60 * 1000;
}
