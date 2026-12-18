package com.example.data

import com.example.BuildConfig
import com.example.model.PaymentCheckoutSession
import com.example.model.PaymentProvider
import com.example.model.PaymentTransactionStatus
import com.example.model.SubscriptionStatus
import com.example.model.UserSubscription
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

sealed class PaymentBackendException(message: String) : Exception(message) {
    class NotConfigured(
        message: String = "Le serveur de paiement Wave Business n'est pas encore configuré pour cette version."
    ) : PaymentBackendException(message)

    class AuthRequired(
        message: String = "Connectez-vous avec Google pour acheter ou restaurer un abonnement Premium."
    ) : PaymentBackendException(message)

    class ServerError(message: String) : PaymentBackendException(message)
}

interface PaymentGateway {
    fun isBackendConfigured(): Boolean
    fun observeSubscription(userId: String): Flow<UserSubscription>
    suspend fun refreshSubscription(): Result<UserSubscription>
    suspend fun createCheckoutSession(
        planId: String,
        provider: PaymentProvider
    ): Result<PaymentCheckoutSession>
    suspend fun verifyTransaction(txId: String): Result<PaymentTransactionStatus>
}

class PaymentRepository(
    private val firestoreDb: FirebaseFirestore? = null,
    private val backendBaseUrl: String = BuildConfig.PAYMENT_BACKEND_URL,
    private val idTokenProvider: suspend () -> String? = ::defaultFirebaseIdTokenProvider,
    private val httpClient: OkHttpClient = defaultHttpClient
) : PaymentGateway {

    override fun isBackendConfigured(): Boolean = validateHttpsBackendUrl(backendBaseUrl) != null

    /**
     * Reads server-written subscription entitlement in real time (read-only for clients).
     * Never writes or elevates subscription rights on the device.
     */
    override fun observeSubscription(userId: String): Flow<UserSubscription> = callbackFlow {
        val db = firestoreDb
        if (db == null || userId.isBlank() || userId == "local_guest") {
            trySend(UserSubscription())
            close()
            return@callbackFlow
        }

        val docRef = db.collection("users")
            .document(userId)
            .collection("subscription")
            .document("current")

        val registration = docRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                trySend(UserSubscription())
                return@addSnapshotListener
            }
            if (snapshot == null || !snapshot.exists()) {
                trySend(UserSubscription())
                return@addSnapshotListener
            }
            val rawStatus = snapshot.getString("status").orEmpty().uppercase()
            val status = runCatching { SubscriptionStatus.valueOf(rawStatus) }
                .getOrDefault(SubscriptionStatus.FREE)
            val expiresAtMs = snapshot.getTimestamp("expiresAt")?.toDate()?.time ?: 0L
            val verifiedAtMs = snapshot.getTimestamp("verifiedAt")?.toDate()?.time ?: 0L
            val sub = UserSubscription(
                planId = snapshot.getString("planId") ?: "free",
                status = if (status == SubscriptionStatus.ACTIVE && expiresAtMs <= System.currentTimeMillis()) {
                    SubscriptionStatus.EXPIRED
                } else {
                    status
                },
                provider = snapshot.getString("provider"),
                expiresAtMs = expiresAtMs,
                verifiedAtMs = verifiedAtMs,
                lastTransactionId = snapshot.getString("lastTransactionId")
            )
            trySend(sub)
        }
        awaitClose { registration.remove() }
    }

    override suspend fun refreshSubscription(): Result<UserSubscription> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = validateHttpsBackendUrl(backendBaseUrl)
                ?: throw PaymentBackendException.NotConfigured()
            val token = idTokenProvider()?.takeIf { it.isNotBlank() }
                ?: throw PaymentBackendException.AuthRequired()

            val request = Request.Builder()
                .url("$baseUrl/api/subscriptions/me")
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw mapHttpError(response.code, bodyText)
                }
                parseSubscription(JSONObject(bodyText))
            }
        }
    }

    override suspend fun createCheckoutSession(
        planId: String,
        provider: PaymentProvider
    ): Result<PaymentCheckoutSession> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = validateHttpsBackendUrl(backendBaseUrl)
                ?: throw PaymentBackendException.NotConfigured()
            val token = idTokenProvider()?.takeIf { it.isNotBlank() }
                ?: throw PaymentBackendException.AuthRequired()

            // Zero PIN: payload strictly contains only planId and provider.
            val jsonPayload = JSONObject()
                .put("planId", planId)
                .put("provider", provider.wireId)
                .toString()

            val request = Request.Builder()
                .url("$baseUrl/api/payments/checkout")
                .header("Authorization", "Bearer $token")
                .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw mapHttpError(response.code, bodyText)
                }
                val json = JSONObject(bodyText)
                val checkoutUrl = json.optString("checkoutUrl", "").trim()
                val safeCheckoutUrl = validateOfficialRedirectUrl(checkoutUrl)
                    ?: throw PaymentBackendException.ServerError(
                        "Le lien de paiement retourné par le serveur n'est pas sécurisé."
                    )
                val txId = json.optString("txId", "").trim()
                if (txId.isBlank()) {
                    throw PaymentBackendException.ServerError(
                        "Référence de transaction manquante dans la réponse serveur."
                    )
                }
                PaymentCheckoutSession(
                    txId = txId,
                    provider = provider,
                    planId = json.optString("planId", planId),
                    amountXof = json.optInt("amountXof", 0),
                    currency = json.optString("currency", "XOF"),
                    durationDays = json.optInt("durationDays", 0),
                    status = parseStatus(json.optString("status", "PENDING")),
                    checkoutUrl = safeCheckoutUrl
                )
            }
        }
    }

    override suspend fun verifyTransaction(txId: String): Result<PaymentTransactionStatus> =
        withContext(Dispatchers.IO) {
            runCatching {
                val baseUrl = validateHttpsBackendUrl(backendBaseUrl)
                    ?: throw PaymentBackendException.NotConfigured()
                val token = idTokenProvider()?.takeIf { it.isNotBlank() }
                    ?: throw PaymentBackendException.AuthRequired()

                val safeId = txId.trim()
                if (!safeId.matches(Regex("^[a-zA-Z0-9_-]{3,128}$"))) {
                    throw PaymentBackendException.ServerError("Identifiant de transaction invalide.")
                }

                val request = Request.Builder()
                    .url("$baseUrl/api/payments/transactions/$safeId")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val bodyText = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw mapHttpError(response.code, bodyText)
                    }
                    val root = JSONObject(bodyText)
                    val tx = root.getJSONObject("transaction")
                    val sub = parseSubscription(root.getJSONObject("subscription"))
                    PaymentTransactionStatus(
                        txId = tx.optString("txId", safeId),
                        planId = tx.optString("planId", "monthly"),
                        provider = tx.optString("provider", ""),
                        amountXof = tx.optInt("amountXof", 0),
                        currency = tx.optString("currency", "XOF"),
                        status = parseStatus(tx.optString("status", "PENDING")),
                        verifiedAtMs = tx.optLong("verifiedAtMs", 0L),
                        subscription = sub
                    )
                }
            }
        }

    private fun parseSubscription(json: JSONObject): UserSubscription {
        val status = parseStatus(json.optString("status", "FREE"))
        val expiresAtMs = json.optLong("expiresAtMs", 0L)
        return UserSubscription(
            planId = json.optString("planId", "free"),
            status = status,
            provider = json.optString("provider", "").takeIf { it.isNotBlank() && it != "null" },
            expiresAtMs = expiresAtMs,
            verifiedAtMs = json.optLong("verifiedAtMs", 0L),
            lastTransactionId = json.optString("lastTransactionId", "")
                .takeIf { it.isNotBlank() && it != "null" }
        )
    }

    private fun parseStatus(raw: String): SubscriptionStatus {
        return when (raw.trim().uppercase()) {
            "ACTIVE", "SUCCEEDED" -> SubscriptionStatus.ACTIVE
            "PENDING" -> SubscriptionStatus.PENDING
            "EXPIRED" -> SubscriptionStatus.EXPIRED
            "FAILED", "CANCELLED" -> SubscriptionStatus.FAILED
            else -> SubscriptionStatus.FREE
        }
    }

    private fun mapHttpError(code: Int, bodyText: String): PaymentBackendException {
        val serverMessage = runCatching {
            JSONObject(bodyText).optString("message", "").trim()
        }.getOrDefault("")

        return when (code) {
            401 -> PaymentBackendException.AuthRequired(
                serverMessage.ifBlank { "Session Google expirée. Reconnectez-vous pour continuer." }
            )
            503 -> PaymentBackendException.NotConfigured(
                serverMessage.ifBlank {
                    "Le paiement Wave Business n'est pas encore configuré côté serveur."
                }
            )
            else -> PaymentBackendException.ServerError(
                serverMessage.ifBlank { "Erreur du serveur de paiement (code $code)." }
            )
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val defaultHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        internal fun validateHttpsBackendUrl(rawUrl: String): String? {
            val cleaned = rawUrl.trim().trimEnd('/')
            if (cleaned.isBlank()) return null
            val uri = runCatching { URI(cleaned) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            val host = uri.host?.lowercase() ?: return null
            if (host == "localhost" || host == "127.0.0.1" || host.endsWith(".local")) return null
            return cleaned
        }

        internal fun validateOfficialRedirectUrl(rawUrl: String): String? {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            val host = uri.host?.lowercase() ?: return null
            val allowedHosts = listOf("wave.com")
            return if (allowedHosts.any { host == it || host.endsWith(".$it") }) {
                uri.toString()
            } else {
                null
            }
        }

        private suspend fun defaultFirebaseIdTokenProvider(): String? {
            return runCatching {
                Firebase.auth.currentUser?.getIdToken(false)?.await()?.token
            }.getOrNull()
        }
    }
}
