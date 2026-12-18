package com.example.model

enum class SubscriptionStatus {
    FREE,
    PENDING,
    ACTIVE,
    EXPIRED,
    FAILED
}

enum class PaymentProvider(
    val wireId: String,
    val label: String,
    val subtitle: String
) {
    WAVE(
        wireId = "WAVE",
        label = "Wave Business",
        subtitle = "Paiement officiel sécurisé vers FALL BUSINESS (sans code PIN)"
    )
}

data class SubscriptionPlan(
    val id: String,
    val title: String,
    val priceLabel: String,
    val amountXof: Int,
    val periodLabel: String,
    val durationDays: Int,
    val badge: String? = null,
    val highlights: List<String> = emptyList()
)

object SubscriptionCatalog {
    val MONTHLY = SubscriptionPlan(
        id = "monthly",
        title = "Premium Mensuel",
        priceLabel = "2 500 FCFA",
        amountXof = 2500,
        periodLabel = "/ mois",
        durationDays = 30,
        badge = "Flexible",
        highlights = listOf(
            "Messages IA illimités (Chat, Études, Code)",
            "Mode Raisonnement Approfondi (Deep)",
            "Analyses de photos & documents illimitées",
            "Génération d'images IA prioritaire"
        )
    )

    val YEARLY = SubscriptionPlan(
        id = "yearly",
        title = "Premium Annuel",
        priceLabel = "24 000 FCFA",
        amountXof = 24000,
        periodLabel = "/ an",
        durationDays = 365,
        badge = "−20 % · Meilleure offre",
        highlights = listOf(
            "Tout le Premium Mensuel pendant 12 mois",
            "Économisez 6 000 FCFA par rapport au mensuel",
            "Mode Raisonnement Approfondi (Deep)",
            "Synchronisation Cloud multi-appareils"
        )
    )

    val PLANS: List<SubscriptionPlan> = listOf(MONTHLY, YEARLY)

    val FREE_DAILY_CHAT_LIMIT = 25
    val FREE_DAILY_DOCS_LIMIT = 5
    val FREE_DAILY_IMAGE_LIMIT = 2
}

object PaymentBeneficiary {
    const val NAME = "FALL BUSINESS"
    const val WAVE_MERCHANT_ID = "M_sn_1EflkmOAk_LN"
    const val WAVE_STATIC_LINK_REF = "https://pay.wave.com/m/M_sn_1EflkmOAk_LN/c/sn/?amount=3000"
    const val WAVE_STATIC_LINK_FIXED_AMOUNT_XOF = 3000
}

data class UserSubscription(
    val planId: String = "free",
    val status: SubscriptionStatus = SubscriptionStatus.FREE,
    val provider: String? = null,
    val expiresAtMs: Long = 0L,
    val verifiedAtMs: Long = 0L,
    val lastTransactionId: String? = null
) {
    /**
     * Premium is ONLY considered active when the server confirmed ACTIVE status
     * AND the expiration timestamp is strictly in the future.
     */
    fun isCurrentlyActive(nowMs: Long = System.currentTimeMillis()): Boolean {
        return status == SubscriptionStatus.ACTIVE && expiresAtMs > nowMs
    }
}

data class PaymentCheckoutSession(
    val txId: String,
    val provider: PaymentProvider,
    val planId: String,
    val amountXof: Int,
    val currency: String,
    val durationDays: Int,
    val status: SubscriptionStatus,
    val checkoutUrl: String
)

data class PaymentTransactionStatus(
    val txId: String,
    val planId: String,
    val provider: String,
    val amountXof: Int,
    val currency: String,
    val status: SubscriptionStatus,
    val verifiedAtMs: Long,
    val subscription: UserSubscription
)
