import { isValidModelId, redactSecrets } from "./config.js";

const DEFAULT_SYSTEM_INSTRUCTION = [
  "Tu es YA FATOU AI, un assistant fiable, précis et pédagogique.",
  "1. Réponds par défaut en français simple, clair, naturel et précis (sauf si l'utilisateur demande une autre langue).",
  "2. Ne fabrique jamais de faits, de citations, de chiffres, d'URLs ou de résultats. Si une information est incertaine ou impossible à vérifier, dis-le clairement.",
  "3. Présentation épurée : évite les **, les ### et le LaTeX brut ($...$). Utilise des phrases courtes, des étapes numérotées ou des tirets simples. Réserve ``` uniquement au code informatique.",
  "4. En mathématiques : utilise ², ³, ×, √, ≈, ≠, ≤, ≥, π et présente chaque étape clairement sur sa propre ligne.",
  "5. Va droit à l'essentiel sans phrase d'introduction inutile.",
].join("\n");

const ALLOWED_INLINE_MIMES = new Set([
  "image/jpeg",
  "image/png",
  "image/webp",
  "image/gif",
  "application/pdf",
  "video/mp4",
  "video/webm",
  "text/plain",
]);

const PRIMARY_TIMEOUT_MS = 25_000;
const FALLBACK_TIMEOUT_MS = 25_000;
const IMAGE_TIMEOUT_MS = 60_000;
const MODELS_TIMEOUT_MS = 10_000;

export class ProxyError extends Error {
  constructor(statusCode, code, message) {
    super(message);
    this.name = "ProxyError";
    this.statusCode = statusCode;
    this.code = code;
  }
}

export function sanitizeHistory(rawHistory, maxMessages = 12) {
  if (!Array.isArray(rawHistory)) return [];
  const cleaned = [];
  for (const item of rawHistory) {
    if (!item || typeof item !== "object") continue;
    const text = typeof item.text === "string" ? item.text.trim() : "";
    if (!text) continue;
    const role = item.role === "model" ? "model" : "user";
    if (cleaned.length > 0 && cleaned[cleaned.length - 1].role === role) {
      cleaned[cleaned.length - 1].text += `\n\n${text}`;
    } else {
      cleaned.push({ role, text });
    }
  }
  while (cleaned.length > 0 && cleaned[0].role !== "user") {
    cleaned.shift();
  }
  while (cleaned.length > 0 && cleaned[cleaned.length - 1].role !== "model") {
    cleaned.pop();
  }
  const bounded = cleaned.slice(-maxMessages);
  while (bounded.length > 0 && bounded[0].role !== "user") {
    bounded.shift();
  }
  while (bounded.length > 0 && bounded[bounded.length - 1].role !== "model") {
    bounded.pop();
  }
  return bounded;
}

function buildAttachmentParts(attachment) {
  if (!attachment || typeof attachment !== "object") return [];
  const parts = [];
  const kind = String(attachment.kind || "").toUpperCase();
  const displayName = String(attachment.displayName || "fichier").slice(0, 160);
  const mimeType = String(attachment.mimeType || "").trim().toLowerCase();

  if (kind === "CODE_OR_TEXT") {
    const extracted = typeof attachment.extractedText === "string" ? attachment.extractedText.slice(0, 200_000) : "";
    if (extracted) {
      parts.push({
        text: `=== FICHIER JOINT : ${displayName} (${mimeType || "text/plain"}) ===\n${extracted}\n=== FIN DU FICHIER ===\n`,
      });
    }
    return parts;
  }

  if (typeof attachment.inlineBase64 === "string" && attachment.inlineBase64.length > 0) {
    if (!ALLOWED_INLINE_MIMES.has(mimeType)) {
      throw new ProxyError(
        400,
        "UNSUPPORTED_MIME",
        `Type de fichier non pris en charge par le serveur IA : ${mimeType || "inconnu"}.`
      );
    }
    const cleanB64 = attachment.inlineBase64.replace(/\s+/g, "");
    if (!/^[A-Za-z0-9+/=]+$/.test(cleanB64)) {
      throw new ProxyError(400, "INVALID_ATTACHMENT", "Données Base64 de la pièce jointe invalides.");
    }
    parts.push({
      inlineData: {
        mimeType,
        data: cleanB64,
      },
    });
  }
  return parts;
}

function extractThinkingConfig(modelName, reasoningMode) {
  const mode = String(reasoningMode || "BALANCED").toUpperCase();
  if (modelName.includes("flash-lite")) {
    return { thinkingLevel: "MINIMAL" };
  }
  if (modelName.includes("gemini-3.8-flash") || modelName.includes("gemini-4-hydrogen")) {
    return { thinkingLevel: mode === "DEEP" ? "MEDIUM" : "LOW" };
  }
  return null;
}

function extractTextFromCandidate(data) {
  const candidates = Array.isArray(data?.candidates) ? data.candidates : [];
  if (candidates.length === 0) return { text: "", finishReason: data?.promptFeedback?.blockReason || "" };
  const first = candidates[0];
  const parts = Array.isArray(first?.content?.parts) ? first.content.parts : [];
  const text = parts
    .filter((p) => typeof p?.text === "string" && !p.thought)
    .map((p) => p.text)
    .join("")
    .trim();
  return { text, finishReason: String(first?.finishReason || "") };
}

function mapUpstreamStatus(status, rawMessage) {
  const safeMsg = redactSecrets(String(rawMessage || "")).slice(0, 320);
  if (status === 401 || status === 403) {
    return new ProxyError(
      status,
      "GEMINI_AUTH_ERROR",
      "Le serveur intermédiaire n'est pas autorisé par l'API Gemini (clé API invalide ou restreinte côté serveur)."
    );
  }
  if (status === 404) {
    return new ProxyError(
      404,
      "MODEL_NOT_FOUND",
      `Modèle Gemini introuvable ou non disponible pour cette clé serveur.${safeMsg ? ` (${safeMsg})` : ""}`
    );
  }
  if (status === 429) {
    return new ProxyError(
      429,
      "QUOTA_EXCEEDED",
      "Limite temporaire de requêtes Gemini atteinte côté serveur. Patientez quelques instants et réessayez."
    );
  }
  if (status === 400) {
    return new ProxyError(
      400,
      "INVALID_UPSTREAM_REQUEST",
      safeMsg || "Requête refusée par l'API Gemini (paramètres invalides)."
    );
  }
  return new ProxyError(
    502,
    "UPSTREAM_ERROR",
    `Le service Gemini est temporairement indisponible (HTTP ${status}).`
  );
}

function isFailoverEligible(err) {
  if (!(err instanceof ProxyError)) return false;
  return err.statusCode === 404 || err.statusCode === 429 || err.statusCode >= 500;
}

export function createGeminiProxyClient(config, fetchImpl = globalThis.fetch) {
  function requireConfigured() {
    if (!config.geminiApiKey) {
      throw new ProxyError(
        503,
        "GEMINI_NOT_CONFIGURED",
        "La clé GEMINI_API_KEY n'est pas configurée sur le serveur intermédiaire."
      );
    }
  }

  async function callUpstreamJson(url, options, timeoutMs) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const response = await fetchImpl(url, {
        ...options,
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": config.geminiApiKey,
          ...(options?.headers || {}),
        },
        signal: controller.signal,
      });

      const rawText = await response.text();
      let json = null;
      try {
        json = rawText ? JSON.parse(rawText) : {};
      } catch {
        json = {};
      }

      if (!response.ok) {
        const msg = json?.error?.message || rawText.slice(0, 240);
        throw mapUpstreamStatus(response.status, msg);
      }
      return json;
    } catch (err) {
      if (err instanceof ProxyError) throw err;
      if (err?.name === "AbortError") {
        throw new ProxyError(504, "UPSTREAM_TIMEOUT", "Le serveur Gemini a mis trop de temps à répondre.");
      }
      throw new ProxyError(502, "UPSTREAM_NETWORK_ERROR", "Impossible de joindre le service Gemini depuis le serveur.");
    } finally {
      clearTimeout(timer);
    }
  }

  async function invokeGenerateContent({ modelName, contents, systemInstruction, reasoningMode, isImage = false, timeoutMs }) {
    if (!isValidModelId(modelName)) {
      throw new ProxyError(400, "INVALID_MODEL", "Nom de modèle Gemini invalide.");
    }
    const payload = { contents };
    if (systemInstruction) {
      payload.systemInstruction = {
        parts: [{ text: systemInstruction }],
      };
    }
    const generationConfig = {};
    if (isImage) {
      generationConfig.responseModalities = ["IMAGE"];
    } else {
      const thinking = extractThinkingConfig(modelName, reasoningMode);
      if (thinking) {
        generationConfig.thinkingConfig = thinking;
      }
    }
    if (Object.keys(generationConfig).length > 0) {
      payload.generationConfig = generationConfig;
    }

    const url = `${config.geminiBaseUrl}/v1beta/models/${encodeURIComponent(modelName)}:generateContent`;
    return callUpstreamJson(url, { method: "POST", body: JSON.stringify(payload) }, timeoutMs);
  }

  function pickModels(reasoningMode) {
    const mode = String(reasoningMode || "BALANCED").toUpperCase();
    if (mode === "FAST") {
      return [config.fallbackModel, config.primaryModel];
    }
    return [config.primaryModel, config.fallbackModel];
  }

  async function runTextWithFallback({ contents, systemInstruction, reasoningMode }) {
    requireConfigured();
    const candidates = [...new Set(pickModels(reasoningMode).filter(Boolean))];
    let lastErr = null;

    for (let i = 0; i < candidates.length; i++) {
      const model = candidates[i];
      const timeoutMs = i === 0 ? PRIMARY_TIMEOUT_MS : FALLBACK_TIMEOUT_MS;
      try {
        const data = await invokeGenerateContent({
          modelName: model,
          contents,
          systemInstruction,
          reasoningMode,
          timeoutMs,
        });
        const { text, finishReason } = extractTextFromCandidate(data);
        if (text) {
          return { text, model, finishReason: finishReason || "STOP" };
        }
        lastErr = new ProxyError(
          502,
          "EMPTY_RESPONSE",
          finishReason
            ? `Réponse vide ou interrompue par Gemini (raison : ${finishReason}).`
            : "Réponse vide reçue du modèle Gemini."
        );
      } catch (err) {
        lastErr = err;
        if (i === candidates.length - 1 || !isFailoverEligible(err)) {
          throw err;
        }
      }
    }

    throw lastErr || new ProxyError(502, "EMPTY_RESPONSE", "Aucune réponse générée par Gemini.");
  }

  return {
    isConfigured: () => Boolean(config.geminiApiKey),

    async listModels() {
      requireConfigured();
      const url = `${config.geminiBaseUrl}/v1beta/models?pageSize=100`;
      const data = await callUpstreamJson(url, { method: "GET" }, MODELS_TIMEOUT_MS);
      const rawModels = Array.isArray(data?.models) ? data.models : [];
      const names = rawModels
        .map((m) => String(m?.name || "").replace(/^models\//, ""))
        .filter(Boolean);
      return {
        primaryModel: config.primaryModel,
        primaryAvailable: names.includes(config.primaryModel),
        fallbackModel: config.fallbackModel,
        fallbackAvailable: names.includes(config.fallbackModel),
        imageModel: config.imageModel,
        imageAvailable: names.includes(config.imageModel),
        availableCount: names.length,
        availableModels: names.slice(0, 50),
      };
    },

    async chat(body) {
      const message = typeof body?.message === "string" ? body.message.trim() : "";
      if (!message) {
        throw new ProxyError(400, "EMPTY_MESSAGE", "Le message ne peut pas être vide.");
      }
      const space = typeof body?.space === "string" ? body.space.slice(0, 40) : "CHAT";
      const language = typeof body?.language === "string" ? body.language.slice(0, 16) : "fr";
      const webContext = typeof body?.webContext === "string" ? body.webContext.trim().slice(0, 20_000) : "";
      const reasoningMode = typeof body?.reasoningMode === "string" ? body.reasoningMode : "BALANCED";

      const history = sanitizeHistory(body?.history, 12);
      const contents = history.map((item) => ({
        role: item.role,
        parts: [{ text: item.text }],
      }));

      const userParts = buildAttachmentParts(body?.attachment);
      const promptLines = [`[Espace: ${space} | Langue: ${language}]`];
      if (webContext) {
        promptLines.push(webContext);
        promptLines.push(
          "Synthétise la réponse à partir de ces sources récentes et indique les numéros [1], [2]. Si une donnée manque, dis-le clairement."
        );
      }
      promptLines.push(message);
      userParts.push({ text: promptLines.join("\n") });
      contents.push({ role: "user", parts: userParts });

      return runTextWithFallback({
        contents,
        systemInstruction: DEFAULT_SYSTEM_INSTRUCTION,
        reasoningMode,
      });
    },

    async generate(body) {
      const prompt = typeof body?.prompt === "string" ? body.prompt.trim() : "";
      if (!prompt) {
        throw new ProxyError(400, "EMPTY_PROMPT", "L'instruction ne peut pas être vide.");
      }
      const reasoningMode = typeof body?.reasoningMode === "string" ? body.reasoningMode : "BALANCED";
      const parts = buildAttachmentParts(body?.attachment);
      parts.push({ text: prompt });

      return runTextWithFallback({
        contents: [{ role: "user", parts }],
        systemInstruction: DEFAULT_SYSTEM_INSTRUCTION,
        reasoningMode,
      });
    },

    async generateImage(body) {
      requireConfigured();
      const prompt = typeof body?.prompt === "string" ? body.prompt.trim() : "";
      if (!prompt) {
        throw new ProxyError(400, "EMPTY_PROMPT", "Décrivez l'image à générer.");
      }
      const parts = [];
      if (body?.referenceImageBase64 && typeof body.referenceImageBase64 === "string") {
        const mime = String(body.referenceMimeType || "image/jpeg").toLowerCase();
        if (!ALLOWED_INLINE_MIMES.has(mime)) {
          throw new ProxyError(400, "UNSUPPORTED_MIME", "Format d'image de référence non pris en charge.");
        }
        parts.push({
          inlineData: {
            mimeType: mime,
            data: body.referenceImageBase64.replace(/\s+/g, ""),
          },
        });
      }
      parts.push({ text: prompt });

      const data = await invokeGenerateContent({
        modelName: config.imageModel,
        contents: [{ role: "user", parts }],
        isImage: true,
        timeoutMs: IMAGE_TIMEOUT_MS,
      });

      const first = Array.isArray(data?.candidates) ? data.candidates[0] : null;
      const responseParts = Array.isArray(first?.content?.parts) ? first.content.parts : [];
      const imgPart = responseParts.find((p) => p?.inlineData?.data);
      if (!imgPart) {
        throw new ProxyError(
          502,
          "EMPTY_IMAGE",
          "Aucune image n'a été retournée par le modèle configuré (vérifiez la disponibilité et la facturation du modèle d'image sur votre clé serveur)."
        );
      }

      return {
        imageBase64: imgPart.inlineData.data,
        mimeType: imgPart.inlineData.mimeType || "image/png",
        model: config.imageModel,
      };
    },
  };
}
