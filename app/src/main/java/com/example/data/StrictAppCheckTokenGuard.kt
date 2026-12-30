package com.example.data

import android.util.Log
import com.example.core.AppCheckDiagnosticSnapshot
import com.example.core.AppCheckDiagnosticState
import com.example.core.GeminiApiException
import com.example.core.GeminiDirectDefaults
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "StrictAppCheckGuard"
internal const val FIREBASE_APP_CHECK_DUMMY_TOKEN = "eyJlcnJvciI6IlVOS05PV05fRVJST1IifQ=="
private const val LIMITED_USE_TIMEOUT_MS = 12_000L

/**
 * Validated non-secret holder returned by the limited-use App Check token fetcher.
 * Token contents must never be logged, returned to UI, or persisted.
 */
internal data class FetchedAppCheckToken(
    val token: String,
    val expireTimeMillis: Long
)

/**
 * Pure Kotlin RFC 4648 Base64/Base64URL decoder compatible with Android minSdk 24+
 * and plain JVM unit tests (no java.util.Base64 API 26+ or android.util.Base64 dependency).
 */
private fun decodeBase64ToUtf8OrNull(input: String): String? {
    val clean = input.trim().replace('-', '+').replace('_', '/')
    if (clean.isEmpty()) return null
    val padded = when (clean.length % 4) {
        0 -> clean
        2 -> "$clean=="
        3 -> "$clean="
        else -> return null
    }
    val table = IntArray(128) { -1 }
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".forEachIndexed { idx, ch ->
        table[ch.code] = idx
    }
    val out = ArrayList<Byte>((padded.length * 3) / 4)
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
        out.add(((n shr 16) and 0xFF).toByte())
        if (!p2) out.add(((n shr 8) and 0xFF).toByte())
        if (!p3) out.add((n and 0xFF).toByte())
        i += 4
    }
    return runCatching { out.toByteArray().toString(Charsets.UTF_8) }.getOrNull()
}

internal fun isSdkErrorTokenPayload(token: String): Boolean {
    if (token == FIREBASE_APP_CHECK_DUMMY_TOKEN) return true
    // Real App Check tokens are 3-segment JWTs (header.payload.signature).
    // Firebase App Check error tokens are single-segment base64 JSON like {"error":"UNKNOWN_ERROR"}.
    if (token.count { it == '.' } == 0) {
        val decoded = decodeBase64ToUtf8OrNull(token)?.trim() ?: return false
        if (decoded.startsWith("{") && decoded.endsWith("}")) {
            val hasErrorField = runCatching { JSONObject(decoded).has("error") }.getOrDefault(false)
            if (hasErrorField || "\"error\"" in decoded) return true
        }
    }
    return false
}

/**
 * Strictly validates a Firebase App Check token value.
 * Rejects null/blank values, whitespace, Firebase's UNKNOWN_ERROR dummy token
 * ("eyJlcnJvciI6IlVOS05PV05fRVJST1IifQ=="), any single-segment base64 {"error":...}
 * payload, and already-expired tokens.
 */
internal fun validateAppCheckTokenValue(
    token: String?,
    expireTimeMillis: Long,
    nowMs: Long = System.currentTimeMillis()
): Result<Unit> {
    val trimmed = token?.trim().orEmpty()
    if (trimmed.isEmpty()) {
        return Result.failure(IllegalStateException("Jeton Firebase App Check vide."))
    }
    if (trimmed.any { it.isWhitespace() }) {
        return Result.failure(IllegalStateException("Format de jeton Firebase App Check invalide."))
    }
    if (isSdkErrorTokenPayload(trimmed)) {
        return Result.failure(
            IllegalStateException("Jeton factice UNKNOWN_ERROR Firebase App Check détecté et bloqué.")
        )
    }
    if (expireTimeMillis in 1..nowMs) {
        return Result.failure(IllegalStateException("Jeton Firebase App Check expiré."))
    }
    return Result.success(Unit)
}

/**
 * Public-API pre-flight guard for Firebase AI Logic limited-use App Check tokens.
 *
 * Calls FirebaseAppCheck.getLimitedUseAppCheckToken() directly (matching firebase-ai 18.1.0
 * with useLimitedUseAppCheckTokens = true) and validates the result strictly so that outright
 * attestation failures, timeouts, expired tokens, or Firebase's UNKNOWN_ERROR dummy token
 * block Gemini requests locally with an explicit APP_CHECK_ERROR before dispatching to
 * https://firebasevertexai.googleapis.com.
 */
internal object StrictAppCheckTokenGuard {

    suspend fun verifyLimitedUseToken(
        firebaseApp: FirebaseApp? = null,
        snapshotProvider: () -> AppCheckDiagnosticSnapshot = { AppCheckDiagnosticState.getSnapshot() },
        nowMsProvider: () -> Long = { System.currentTimeMillis() },
        timeoutMs: Long = LIMITED_USE_TIMEOUT_MS,
        tokenFetcher: (suspend () -> FetchedAppCheckToken)? = null
    ): Result<Unit> = fetchLimitedUseToken(
        firebaseApp = firebaseApp,
        snapshotProvider = snapshotProvider,
        nowMsProvider = nowMsProvider,
        timeoutMs = timeoutMs,
        tokenFetcher = tokenFetcher
    ).map { }

    suspend fun fetchLimitedUseToken(
        firebaseApp: FirebaseApp? = null,
        snapshotProvider: () -> AppCheckDiagnosticSnapshot = { AppCheckDiagnosticState.getSnapshot() },
        nowMsProvider: () -> Long = { System.currentTimeMillis() },
        timeoutMs: Long = LIMITED_USE_TIMEOUT_MS,
        tokenFetcher: (suspend () -> FetchedAppCheckToken)? = null
    ): Result<FetchedAppCheckToken> {
        val snap = snapshotProvider()
        if (!snap.initialized) {
            val reason = snap.initError?.takeIf { it.isNotBlank() } ?: "App Check non initialisé"
            return Result.failure(IllegalStateException(reason))
        }

        val resolvedProjectId = snap.firebaseProjectId.ifBlank {
            runCatching {
                (firebaseApp ?: FirebaseApp.getInstance()).options.projectId.orEmpty()
            }.getOrDefault("")
        }
        if (resolvedProjectId.isNotBlank() && resolvedProjectId != GeminiDirectDefaults.FIREBASE_PROJECT_ID) {
            runCatching {
                Log.e(
                    TAG,
                    "Firebase projectId mismatch: active=$resolvedProjectId expected=${GeminiDirectDefaults.FIREBASE_PROJECT_ID}"
                )
            }
        }

        val fetch: suspend () -> FetchedAppCheckToken = tokenFetcher ?: {
            val app = firebaseApp ?: FirebaseApp.getInstance()
            suspendCancellableCoroutine { cont ->
                FirebaseAppCheck.getInstance(app).getLimitedUseAppCheckToken()
                    .addOnSuccessListener { result ->
                        if (cont.isActive) {
                            cont.resume(
                                FetchedAppCheckToken(
                                    token = result.token,
                                    expireTimeMillis = result.expireTimeMillis
                                )
                            )
                        }
                    }
                    .addOnFailureListener { error ->
                        if (cont.isActive) cont.resumeWithException(error)
                    }
                    .addOnCanceledListener {
                        if (cont.isActive) cont.cancel()
                    }
            }
        }

        val startedAtNanos = System.nanoTime()
        val fetched = try {
            withTimeout(timeoutMs) {
                fetch()
            }
        } catch (e: TimeoutCancellationException) {
            val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000L
            runCatching {
                Log.e(
                    TAG,
                    "Limited-use App Check token guard timed out after ${elapsedMs}ms (provider=${snap.providerName}, project=$resolvedProjectId).",
                    e
                )
            }
            return Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000L
            val step = detectAppCheckFailureStep(e, e.message.orEmpty())
            val status = extractAppCheckHttpStatus(e.message.orEmpty())
            val phase = classifyAttestationFailurePhase(step, e.message.orEmpty())
            runCatching {
                Log.e(
                    TAG,
                    "Limited-use App Check guard blocked request after ${elapsedMs}ms (step=$step, phase=$phase, http=$status, " +
                        "provider=${snap.providerName}, project=${snap.firebaseProjectId.ifBlank { "unknown" }}, " +
                        "appId=${snap.firebaseAppId.ifBlank { "unknown" }}, " +
                        "keyLen=${snap.recaptchaKeyLength}, " +
                        "keyHash=${snap.recaptchaKeySha256Prefix.ifBlank { "none" }}) " +
                        formatSanitizedDiagnosticDetail(e, e.message.orEmpty()),
                    e
                )
            }
            return Result.failure(e)
        }

        val elapsedMs = (System.nanoTime() - startedAtNanos) / 1_000_000L
        val validation = validateAppCheckTokenValue(
            token = fetched.token,
            expireTimeMillis = fetched.expireTimeMillis,
            nowMs = nowMsProvider()
        )
        validation.exceptionOrNull()?.let { validationErr ->
            runCatching {
                Log.e(
                    TAG,
                    "Limited-use App Check guard rejected token value after ${elapsedMs}ms before Gemini dispatch " +
                        "(provider=${snap.providerName}, reason=${validationErr.message})."
                )
            }
            return Result.failure(validationErr)
        }

        runCatching {
            Log.i(
                TAG,
                "Limited-use App Check guard validated token in ${elapsedMs}ms (provider=${snap.providerName}, " +
                    "project=$resolvedProjectId, tokenType=limited_use)."
            )
        }
        return Result.success(fetched)
    }
}

/**
 * Finds a GeminiApiException wrapped inside a cause chain.
 */
internal fun unwrapGeminiApiException(e: Throwable): GeminiApiException? {
    val visited = mutableSetOf<Throwable>()
    var current: Throwable? = e
    var depth = 0
    while (current != null && depth < 5 && visited.add(current)) {
        if (current is GeminiApiException) return current
        current = current.cause
        depth++
    }
    return null
}
