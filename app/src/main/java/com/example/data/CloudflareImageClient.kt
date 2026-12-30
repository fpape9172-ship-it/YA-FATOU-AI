package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.R
import com.example.core.AppCheckDiagnosticState
import com.example.core.redactSecrets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

const val CLOUDFLARE_FLUX_MODEL = "@cf/black-forest-labs/flux-2-klein-4b"
const val CLOUDFLARE_GENERATE_PATH = "/v1/images/generate"
const val CLOUDFLARE_DEFAULT_DIMENSION_PX = 1024
const val MAX_CLOUDFLARE_REF_IMAGE_BYTES = 1_500_000
const val MAX_CLOUDFLARE_PROMPT_CHARS = 2048
private const val TARGET_COMPRESSED_REF_BYTES = 1_400_000
private const val STUDIO_PREFS_NAME = "yafatou_image_studio_prefs"
private const val KEY_INSTALLATION_ID = "installation_uuid_v4"

/**
 * Abstraction for Studio Images generation so production routes exclusively
 * to the Cloudflare Workers AI proxy while unit tests can inject fakes cleanly.
 */
interface StudioImageClient {
    val isConfigured: Boolean
        get() = true

    suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap?
}

/**
 * Structured non-secret error returned by the Cloudflare Workers AI Studio Images client.
 * Never embeds App Check tokens, user prompts, or reference image payloads.
 */
class CloudflareImageException(
    val code: String,
    val httpStatus: Int = 0,
    override val message: String,
    val retryAfterSeconds: Int = 0,
    val scope: String = "server",
    val resetAtUtc: String? = null,
    val endpoint: String? = null,
    val model: String = CLOUDFLARE_FLUX_MODEL,
    val attemptId: String? = null,
    val attestationProvider: String? = null,
    cause: Throwable? = null
) : Exception(message, cause)

internal data class EncodedReferenceImage(
    val bytes: ByteArray,
    val mimeType: String,
    val filename: String
)

internal fun validateCloudflareWorkerBaseUrl(rawUrl: String): String? {
    val trimmed = rawUrl.trim().trimEnd('/')
    if (trimmed.isEmpty()) return null
    val lower = trimmed.lowercase()
    val placeholderTokens = listOf(
        "example.com",
        "your-worker",
        "placeholder",
        "todo",
        "<",
        ">",
        "changeme"
    )
    if (placeholderTokens.any { it in lower }) return null

    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    if (!"https".equals(uri.scheme, ignoreCase = true)) return null
    if (!uri.userInfo.isNullOrEmpty() || !uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) {
        return null
    }
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    if (
        host == "localhost" ||
        host == "0.0.0.0" ||
        host == "::1" ||
        host == "[::1]" ||
        host.endsWith(".local") ||
        host.startsWith("127.") ||
        host.startsWith("10.") ||
        host.startsWith("192.168.") ||
        Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host)
    ) {
        return null
    }
    return trimmed
}

/**
 * Pure Kotlin RFC 4648 Base64 decoder compatible with Android minSdk 24+ and JVM tests.
 */
internal fun decodeBase64BytesOrNull(input: String): ByteArray? {
    val stripped = input
        .replace(Regex("^data:image/[a-zA-Z0-9+.-]+;base64,"), "")
        .filterNot { it.isWhitespace() }
    if (stripped.isEmpty()) return null
    val normalized = stripped.replace('-', '+').replace('_', '/')
    val padded = when (normalized.length % 4) {
        0 -> normalized
        2 -> "$normalized=="
        3 -> "$normalized="
        else -> return null
    }
    val table = IntArray(128) { -1 }
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".forEachIndexed { idx, ch ->
        table[ch.code] = idx
    }
    val out = ByteArrayOutputStream((padded.length * 3) / 4)
    var i = 0
    while (i < padded.length) {
        val c0 = padded[i].code
        val c1 = padded[i + 1].code
        val c2 = padded[i + 2].code
        val c3 = padded[i + 3].code
        if (c0 >= 128 || c1 >= 128 || c2 >= 128 || c3 >= 128) return null
        val v0 = table[c0]
        val v1 = table[c1]
        val p2 = padded[i + 2] == '='
        val p3 = padded[i + 3] == '='
        val v2 = if (p2) 0 else table[c2]
        val v3 = if (p3) 0 else table[c3]
        if (v0 < 0 || v1 < 0 || (!p2 && v2 < 0) || (!p3 && v3 < 0)) return null
        val n = (v0 shl 18) or (v1 shl 12) or (v2 shl 6) or v3
        out.write((n shr 16) and 0xFF)
        if (!p2) out.write((n shr 8) and 0xFF)
        if (!p3) out.write(n and 0xFF)
        i += 4
    }
    return out.toByteArray()
}

/**
 * Computes the remaining prompt budget after accounting for the visual style suffix
 * so combined requests never silently exceed the Worker's 2048-character limit.
 */
fun maxStudioUserPromptLength(style: String): Int {
    val cleanStyle = style.trim()
    if (cleanStyle.isEmpty()) return MAX_CLOUDFLARE_PROMPT_CHARS
    val suffixLen = ". Style: $cleanStyle".length
    return (MAX_CLOUDFLARE_PROMPT_CHARS - suffixLen).coerceAtLeast(1)
}

/**
 * Formats user prompt + visual style cleanly (trimmed, no duplicate period, bounded to 2048 chars).
 */
fun buildStudioImagePrompt(userPrompt: String, style: String): String {
    val cleanPrompt = userPrompt.trim()
    if (cleanPrompt.isEmpty()) return ""
    val cleanStyle = style.trim()
    if (cleanStyle.isEmpty()) return cleanPrompt.take(MAX_CLOUDFLARE_PROMPT_CHARS)
    val suffix = if (cleanPrompt.endsWith(".") || cleanPrompt.endsWith("!") || cleanPrompt.endsWith("?")) {
        " Style: $cleanStyle"
    } else {
        ". Style: $cleanStyle"
    }
    val maxPromptChars = (MAX_CLOUDFLARE_PROMPT_CHARS - suffix.length).coerceAtLeast(1)
    return "${cleanPrompt.take(maxPromptChars).trimEnd()}$suffix"
}

internal fun encodeReferenceBitmapForWorker(bitmap: Bitmap): EncodedReferenceImage {
    if (bitmap.isRecycled) {
        throw CloudflareImageException(
            code = "INVALID_IMAGE_FIELD",
            httpStatus = 400,
            message = "L’image de référence n’est plus disponible en mémoire. Veuillez la sélectionner à nouveau.",
            scope = "request"
        )
    }
    val base = AttachmentProcessor.downscaleBitmapInMemory(bitmap, maxEdgePx = CLOUDFLARE_DEFAULT_DIMENSION_PX)
    if (base.hasAlpha()) {
        val pngBytes = compressBitmap(base, Bitmap.CompressFormat.PNG, 100)
        if (pngBytes.size in 1..TARGET_COMPRESSED_REF_BYTES) {
            return EncodedReferenceImage(pngBytes, "image/png", "reference.png")
        }
    }

    val attempts = listOf(
        Triple(base, Bitmap.CompressFormat.JPEG, 88),
        Triple(base, Bitmap.CompressFormat.JPEG, 75),
        Triple(AttachmentProcessor.downscaleBitmapInMemory(base, maxEdgePx = 768), Bitmap.CompressFormat.JPEG, 75),
        Triple(AttachmentProcessor.downscaleBitmapInMemory(base, maxEdgePx = 512), Bitmap.CompressFormat.JPEG, 70)
    )
    for ((candidate, fmt, quality) in attempts) {
        val bytes = compressBitmap(candidate, fmt, quality)
        if (bytes.size in 1..MAX_CLOUDFLARE_REF_IMAGE_BYTES) {
            return EncodedReferenceImage(bytes, "image/jpeg", "reference.jpg")
        }
    }
    throw CloudflareImageException(
        code = "PAYLOAD_TOO_LARGE",
        httpStatus = 413,
        message = "L’image de référence dépasse la taille maximale autorisée (1,5 Mo). Choisissez une image plus légère.",
        scope = "request"
    )
}

private fun compressBitmap(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray {
    val baos = ByteArrayOutputStream()
    check(bitmap.compress(format, quality, baos)) { "Compression image impossible." }
    return baos.toByteArray()
}

/**
 * Generates and persists a random non-PII installation identifier in private SharedPreferences
 * strictly for per-device daily quota accounting on the Cloudflare image Worker.
 */
class StudioInstallationIdStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(STUDIO_PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun getOrCreateId(): String {
        val existing = prefs.getString(KEY_INSTALLATION_ID, null)?.trim().orEmpty()
        if (DEVICE_ID_REGEX.matches(existing)) return existing
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_INSTALLATION_ID, generated).apply()
        return generated
    }

    private companion object {
        val DEVICE_ID_REGEX = Regex("^[A-Za-z0-9_-]{16,128}$")
    }
}

/**
 * Dedicated client for YA FATOU AI Studio Images backed exclusively by Cloudflare Workers AI
 * (`@cf/black-forest-labs/flux-2-klein-4b`).
 *
 * Security invariants:
 * - Zero API keys or Cloudflare secrets embedded in the APK.
 * - Requires a fresh limited-use Firebase App Check token on every request.
 * - Disables OkHttp automatic retries so a single-use App Check token `jti` is never replayed.
 * - Never logs prompts, reference images, or App Check token strings.
 * - Never falls back silently to Gemini or a text model.
 */
class CloudflareImageClient internal constructor(
    private val workerBaseUrlProvider: () -> String,
    private val deviceIdProvider: () -> String,
    private val tokenProvider: suspend () -> Result<FetchedAppCheckToken> = {
        StrictAppCheckTokenGuard.fetchLimitedUseToken()
    },
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val bitmapDecoder: (ByteArray) -> Bitmap? = { bytes ->
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
) : StudioImageClient {

    override val isConfigured: Boolean
        get() = validateCloudflareWorkerBaseUrl(workerBaseUrlProvider()) != null

    override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? {
        val attemptId = newAttemptId()
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val provider = appCheckSnap.providerName.takeIf { it.isNotBlank() }

        val baseUrl = validateCloudflareWorkerBaseUrl(workerBaseUrlProvider())
            ?: throw CloudflareImageException(
                code = "SERVICE_NOT_CONFIGURED",
                httpStatus = 0,
                message = "Le service Studio Images (Cloudflare Workers AI) n’est pas encore configuré sur cette version.",
                scope = "config",
                model = CLOUDFLARE_FLUX_MODEL,
                attemptId = attemptId,
                attestationProvider = provider
            )

        val endpoint = "$baseUrl$CLOUDFLARE_GENERATE_PATH"
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || cleanPrompt.length > MAX_CLOUDFLARE_PROMPT_CHARS) {
            throw CloudflareImageException(
                code = "INVALID_PROMPT",
                httpStatus = 400,
                message = "La description doit contenir entre 1 et $MAX_CLOUDFLARE_PROMPT_CHARS caractères.",
                scope = "request",
                endpoint = endpoint,
                attemptId = attemptId,
                attestationProvider = provider
            )
        }

        // Acquire a fresh limited-use App Check token before dispatching to Cloudflare Worker.
        val tokenResult = tokenProvider()
        val fetchedToken = tokenResult.getOrNull() ?: throw CloudflareImageException(
            code = "APP_CHECK_ERROR",
            httpStatus = 0,
            message = "Vérification de sécurité Firebase App Check refusée avant l’envoi vers Studio Images.",
            scope = "app_check",
            endpoint = endpoint,
            attemptId = attemptId,
            attestationProvider = provider,
            cause = tokenResult.exceptionOrNull()
        )

        val deviceId = deviceIdProvider().trim()
        if (deviceId.length !in 16..128) {
            throw CloudflareImageException(
                code = "INVALID_DEVICE_ID",
                httpStatus = 400,
                message = "Identifiant d’installation invalide.",
                scope = "request",
                endpoint = endpoint,
                attemptId = attemptId,
                attestationProvider = provider
            )
        }

        return withContext(ioDispatcher) {
            val multipartBuilder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("prompt", cleanPrompt)
                .addFormDataPart("width", CLOUDFLARE_DEFAULT_DIMENSION_PX.toString())
                .addFormDataPart("height", CLOUDFLARE_DEFAULT_DIMENSION_PX.toString())

            if (referenceBitmap != null) {
                val encodedRef = encodeReferenceBitmapForWorker(referenceBitmap)
                multipartBuilder.addFormDataPart(
                    "input_image_0",
                    encodedRef.filename,
                    encodedRef.bytes.toRequestBody(encodedRef.mimeType.toMediaType())
                )
            }

            val request = Request.Builder()
                .url(endpoint)
                .post(multipartBuilder.build())
                .header("X-Firebase-AppCheck", fetchedToken.token)
                .header("X-YaFatou-Device-Id", deviceId)
                .header("Accept", "application/json, image/*")
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    val retryAfterHeaderSec = response.header("Retry-After")?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    val bodyBytes = response.body?.bytes() ?: ByteArray(0)

                    if (!response.isSuccessful) {
                        throw parseWorkerError(
                            status = response.code,
                            bodyBytes = bodyBytes,
                            retryAfterHeaderSec = retryAfterHeaderSec,
                            endpoint = endpoint,
                            attemptId = attemptId,
                            attestationProvider = provider
                        )
                    }

                    if (contentType.startsWith("image/")) {
                        if (bodyBytes.isEmpty()) return@withContext null
                        return@withContext bitmapDecoder(bodyBytes)
                    }

                    val rawJson = bodyBytes.toString(Charsets.UTF_8)
                    val json = runCatching { JSONObject(rawJson) }.getOrNull()
                        ?: throw CloudflareImageException(
                            code = "EMPTY_IMAGE",
                            httpStatus = response.code,
                            message = "Réponse illisible du service Studio Images.",
                            scope = "upstream",
                            endpoint = endpoint,
                            attemptId = attemptId,
                            attestationProvider = provider
                        )
                    val imageB64 = json.optString("image", "").trim()
                    if (imageB64.isEmpty()) return@withContext null
                    val imageBytes = decodeBase64BytesOrNull(imageB64)
                        ?: throw CloudflareImageException(
                            code = "EMPTY_IMAGE",
                            httpStatus = response.code,
                            message = "Image retournée dans un format invalide.",
                            scope = "upstream",
                            endpoint = endpoint,
                            attemptId = attemptId,
                            attestationProvider = provider
                        )
                    return@withContext bitmapDecoder(imageBytes)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudflareImageException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw CloudflareImageException(
                    code = "UPSTREAM_TIMEOUT",
                    httpStatus = 0,
                    message = "La génération d’image a expiré. Vous pouvez réessayer dès maintenant.",
                    scope = "network",
                    endpoint = endpoint,
                    attemptId = attemptId,
                    attestationProvider = provider,
                    cause = e
                )
            } catch (e: UnknownHostException) {
                throw CloudflareImageException(
                    code = "NETWORK_ERROR",
                    httpStatus = 0,
                    message = "Serveur Studio Images introuvable. Vérifiez votre connexion Internet.",
                    scope = "network",
                    endpoint = endpoint,
                    attemptId = attemptId,
                    attestationProvider = provider,
                    cause = e
                )
            } catch (e: SSLException) {
                throw CloudflareImageException(
                    code = "SSL_ERROR",
                    httpStatus = 0,
                    message = "Connexion sécurisée (SSL) impossible vers Studio Images. Vérifiez la date et l’heure du téléphone.",
                    scope = "network",
                    endpoint = endpoint,
                    attemptId = attemptId,
                    attestationProvider = provider,
                    cause = e
                )
            } catch (e: IOException) {
                throw CloudflareImageException(
                    code = "NETWORK_ERROR",
                    httpStatus = 0,
                    message = "Connexion réseau interrompue pendant la génération d’image.",
                    scope = "network",
                    endpoint = endpoint,
                    attemptId = attemptId,
                    attestationProvider = provider,
                    cause = e
                )
            }
        }
    }

    private fun parseWorkerError(
        status: Int,
        bodyBytes: ByteArray,
        retryAfterHeaderSec: Int,
        endpoint: String,
        attemptId: String,
        attestationProvider: String?
    ): CloudflareImageException {
        val raw = bodyBytes.toString(Charsets.UTF_8)
        val errObj = runCatching { JSONObject(raw).optJSONObject("error") }.getOrNull()
        val code = errObj?.optString("code", "").orEmpty().ifBlank {
            when (status) {
                401 -> "APP_CHECK_INVALID"
                403 -> "PERMISSION_DENIED"
                413 -> "PAYLOAD_TOO_LARGE"
                415 -> "UNSUPPORTED_MEDIA"
                429 -> "QUOTA_EXCEEDED"
                in 500..599 -> "UPSTREAM_AI_ERROR"
                else -> "SERVER_ERROR"
            }
        }
        val scope = errObj?.optString("scope", "server").orEmpty().ifBlank { "server" }
        val rawMessage = errObj?.optString("message", "").orEmpty()
        val safeMessage = redactSecrets(rawMessage).ifBlank {
            "Erreur du service Studio Images (HTTP $status)."
        }
        val bodyRetrySec = errObj?.optInt("retryAfterSeconds", 0)?.coerceAtLeast(0) ?: 0
        val retryAfterSec = maxOf(retryAfterHeaderSec, bodyRetrySec)
        val resetAtUtc = errObj?.optString("resetAtUtc", "")?.takeIf { it.isNotBlank() }

        return CloudflareImageException(
            code = code,
            httpStatus = status,
            message = safeMessage,
            retryAfterSeconds = retryAfterSec,
            scope = scope,
            resetAtUtc = resetAtUtc,
            endpoint = endpoint,
            model = CLOUDFLARE_FLUX_MODEL,
            attemptId = attemptId,
            attestationProvider = attestationProvider
        )
    }

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(65, TimeUnit.SECONDS)
            .writeTimeout(65, TimeUnit.SECONDS)
            .callTimeout(75, TimeUnit.SECONDS)
            // Never replay limited-use App Check tokens silently on connection failure.
            .retryOnConnectionFailure(false)
            .build()

        fun fromContext(context: Context): CloudflareImageClient {
            val appContext = context.applicationContext
            val installationStore = StudioInstallationIdStore(appContext)
            return CloudflareImageClient(
                workerBaseUrlProvider = {
                    runCatching { appContext.getString(R.string.cloudflare_image_worker_url) }.getOrDefault("")
                },
                deviceIdProvider = { installationStore.getOrCreateId() }
            )
        }
    }
}
