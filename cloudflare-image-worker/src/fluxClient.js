/**
 * Cloudflare Workers AI client helper for @cf/black-forest-labs/flux-2-klein-4b.
 *
 * Official schema constraints:
 * - Always uses multipart/form-data (even for text-to-image), serialized via new Response(form)
 * - Parameters: prompt (required), width, height, optional input_image_0 (JPEG/PNG/WebP Blob)
 * - Inference steps are fixed internally to 4 by Cloudflare (never send steps)
 * - Pricing: 104.20 Neurons for first MP (<= 1024x1024 minimum floor) + 21.48 Neurons per input MP
 */

export const FLUX_2_KLEIN_MODEL = "@cf/black-forest-labs/flux-2-klein-4b";
export const TEXT_TO_IMAGE_NEURONS = 105; // ceil(104.20) conservative integer reservation
export const IMAGE_TO_IMAGE_NEURONS = 126; // ceil(104.20 + 21.48) conservative integer reservation
export const MAX_PROMPT_LENGTH = 2048;
export const MAX_REFERENCE_IMAGE_BYTES = 1_500_000; // 1.5 MB cap keeps Worker under 128 MB RAM & 10 ms CPU
export const MAX_DIMENSION_PX = 1024;
export const MIN_DIMENSION_PX = 256;

export function estimateOperationNeurons(hasReferenceImage) {
  return hasReferenceImage ? IMAGE_TO_IMAGE_NEURONS : TEXT_TO_IMAGE_NEURONS;
}

export function normalizeFluxDimension(raw, fallback = MAX_DIMENSION_PX) {
  const num = Number(raw);
  if (!Number.isFinite(num) || num <= 0) return fallback;
  const clamped = Math.max(MIN_DIMENSION_PX, Math.min(MAX_DIMENSION_PX, Math.round(num)));
  // Snap to multiple of 16 for clean latent alignment
  return Math.max(MIN_DIMENSION_PX, Math.min(MAX_DIMENSION_PX, Math.round(clamped / 16) * 16));
}

/**
 * Validates actual image magic bytes instead of trusting client-declared MIME headers.
 */
export function detectImageMimeFromMagicBytes(bytes) {
  if (!(bytes instanceof Uint8Array) || bytes.length < 12) return null;
  // JPEG: FF D8 FF
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) {
    return "image/jpeg";
  }
  // PNG: 89 50 4E 47 0D 0A 1A 0A
  if (
    bytes[0] === 0x89 &&
    bytes[1] === 0x50 &&
    bytes[2] === 0x4e &&
    bytes[3] === 0x47 &&
    bytes[4] === 0x0d &&
    bytes[5] === 0x0a &&
    bytes[6] === 0x1a &&
    bytes[7] === 0x0a
  ) {
    return "image/png";
  }
  // WebP: RIFF....WEBP
  if (
    bytes[0] === 0x52 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x46 &&
    bytes[8] === 0x57 &&
    bytes[9] === 0x45 &&
    bytes[10] === 0x42 &&
    bytes[11] === 0x50
  ) {
    return "image/webp";
  }
  return null;
}

/**
 * Builds the exact Cloudflare Workers AI multipart payload required by flux-2-klein-4b.
 */
export function buildFlux2KleinMultipart({ prompt, width, height, referenceImage }) {
  const form = new FormData();
  form.append("prompt", prompt);
  form.append("width", String(width));
  form.append("height", String(height));

  if (referenceImage) {
    const ext = referenceImage.mimeType === "image/png"
      ? "png"
      : referenceImage.mimeType === "image/webp"
        ? "webp"
        : "jpg";
    const blob = new Blob([referenceImage.bytes], { type: referenceImage.mimeType });
    form.append("input_image_0", blob, `reference.${ext}`);
  }

  const serialized = new Response(form);
  const contentType = serialized.headers.get("content-type");
  if (!contentType || !contentType.includes("multipart/form-data")) {
    throw new Error("Failed to serialize multipart/form-data payload for flux-2-klein-4b");
  }
  return {
    multipart: {
      body: serialized.body,
      contentType
    }
  };
}

function uint8ArrayToBase64(bytes) {
  let binary = "";
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    const sub = bytes.subarray(i, i + chunkSize);
    binary += String.fromCharCode(...sub);
  }
  return btoa(binary);
}

/**
 * Normalizes Workers AI output ({ image: base64 } or binary stream/Uint8Array)
 * into { base64, mimeType }.
 */
export async function parseFlux2KleinResponse(aiResponse) {
  if (!aiResponse) {
    return null;
  }

  if (typeof aiResponse === "object" && typeof aiResponse.image === "string") {
    const cleaned = aiResponse.image.replace(/^data:image\/[a-zA-Z+]+;base64,/, "").trim();
    if (!cleaned) return null;
    const prefixMatch = /^data:(image\/[a-zA-Z+]+);base64,/.exec(aiResponse.image.trim());
    let mimeType = prefixMatch ? prefixMatch[1].toLowerCase() : "image/jpeg";
    if (!prefixMatch) {
      // Detect JPEG vs PNG quickly from first 16 chars of base64
      try {
        const sampleBin = atob(cleaned.slice(0, 16));
        const sampleBytes = Uint8Array.from(sampleBin, (c) => c.charCodeAt(0));
        mimeType = detectImageMimeFromMagicBytes(sampleBytes) || "image/jpeg";
      } catch {
        mimeType = "image/jpeg";
      }
    }
    return { base64: cleaned, mimeType };
  }

  if (aiResponse instanceof Uint8Array) {
    if (aiResponse.length === 0) return null;
    const mimeType = detectImageMimeFromMagicBytes(aiResponse) || "image/jpeg";
    return { base64: uint8ArrayToBase64(aiResponse), mimeType };
  }

  if (aiResponse instanceof ArrayBuffer) {
    const bytes = new Uint8Array(aiResponse);
    if (bytes.length === 0) return null;
    const mimeType = detectImageMimeFromMagicBytes(bytes) || "image/jpeg";
    return { base64: uint8ArrayToBase64(bytes), mimeType };
  }

  if (typeof aiResponse === "object" && typeof aiResponse.getReader === "function") {
    const bytes = new Uint8Array(await new Response(aiResponse).arrayBuffer());
    if (bytes.length === 0) return null;
    const mimeType = detectImageMimeFromMagicBytes(bytes) || "image/jpeg";
    return { base64: uint8ArrayToBase64(bytes), mimeType };
  }

  return null;
}
