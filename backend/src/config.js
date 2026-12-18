export function loadConfig(env = process.env) {
  const trim = (v) => (typeof v === "string" ? v.trim() : "");
  const allowedOrigins = trim(env.ALLOWED_ORIGINS)
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);

  return Object.freeze({
    port: Number.parseInt(trim(env.PORT) || "8080", 10) || 8080,
    nodeEnv: trim(env.NODE_ENV) || "production",
    publicBaseUrl: trim(env.PUBLIC_BASE_URL).replace(/\/+$/, ""),
    allowedOrigins,
    firebaseProjectId: trim(env.FIREBASE_PROJECT_ID) || "gen-lang-client-0373461867",
    firestoreDatabaseId:
      trim(env.FIRESTORE_DATABASE_ID) ||
      "ai-studio-android-yafatoua-2ba93bfb-d59c-4720-95c2-f7e628385941",
    firebaseServiceAccountJson: trim(env.FIREBASE_SERVICE_ACCOUNT_JSON),
    googleApplicationCredentials: trim(env.GOOGLE_APPLICATION_CREDENTIALS),
    beneficiary: Object.freeze({
      name: trim(env.BENEFICIARY_NAME) || "FALL BUSINESS",
      waveMerchantId: trim(env.WAVE_MERCHANT_ID) || "M_sn_1EflkmOAk_LN",
      waveStaticLinkRef:
        trim(env.WAVE_STATIC_LINK_REF) ||
        "https://pay.wave.com/m/M_sn_1EflkmOAk_LN/c/sn/?amount=3000",
      waveStaticLinkFixedAmountXof: 3000,
      waveStaticLinkSupportsAutomatedVerification: false,
      waveStaticLinkNote:
        "Lien marchand statique à 3 000 FCFA sans webhook ni API de vérification serveur. Utilisez Wave Business Checkout API pour les montants exacts de 2 500 FCFA et 24 000 FCFA.",
    }),
    wave: Object.freeze({
      apiKey: trim(env.WAVE_API_KEY),
      webhookSecret: trim(env.WAVE_WEBHOOK_SECRET),
      baseUrl: (trim(env.WAVE_API_BASE_URL) || "https://api.wave.com").replace(/\/+$/, ""),
    }),
  });
}

export function isWaveConfigured(config) {
  return Boolean(config.wave.apiKey && config.wave.webhookSecret && config.publicBaseUrl);
}

export function assertSafeHttpsUrl(rawUrl, allowedHosts) {
  if (typeof rawUrl !== "string" || !rawUrl.trim()) {
    throw new Error("URL de redirection vide.");
  }
  const parsed = new URL(rawUrl);
  if (parsed.protocol !== "https:") {
    throw new Error("URL de paiement non sécurisée (HTTPS obligatoire).");
  }
  const host = parsed.hostname.toLowerCase();
  if (
    host === "localhost" ||
    host === "127.0.0.1" ||
    host === "169.254.169.254" ||
    host.endsWith(".local")
  ) {
    throw new Error("Hôte de redirection interdit.");
  }
  if (Array.isArray(allowedHosts) && allowedHosts.length > 0) {
    const matched = allowedHosts.some((allowed) => host === allowed || host.endsWith(`.${allowed}`));
    if (!matched) {
      throw new Error(`Hôte de paiement non autorisé : ${host}`);
    }
  }
  return parsed.toString();
}
