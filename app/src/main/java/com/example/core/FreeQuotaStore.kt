package com.example.core

import android.content.Context
import com.example.model.SubscriptionCatalog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class QuotaFeature(val prefPrefix: String, val freeDailyLimit: Int, val label: String) {
    CHAT("chat", SubscriptionCatalog.FREE_DAILY_CHAT_LIMIT, "messages Chat"),
    DOCS("docs", SubscriptionCatalog.FREE_DAILY_DOCS_LIMIT, "analyses de documents/photos"),
    IMAGE("image", SubscriptionCatalog.FREE_DAILY_IMAGE_LIMIT, "images IA")
}

data class DailyQuotaSnapshot(
    val feature: QuotaFeature,
    val used: Int,
    val limit: Int
) {
    val remaining: Int get() = (limit - used).coerceAtLeast(0)
    val isExhausted: Boolean get() = used >= limit
}

/**
 * Tracks daily free-tier usage locally so guest users keep full access to Free features
 * without mandatory login. Server-verified Premium bypasses these daily caps.
 */
class FreeQuotaStore(
    context: Context,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "ya_fatou_free_quota",
        Context.MODE_PRIVATE
    )

    private fun todayKey(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        formatter.timeZone = TimeZone.getTimeZone("UTC")
        return formatter.format(Date(clockMs()))
    }

    fun getSnapshot(feature: QuotaFeature): DailyQuotaSnapshot {
        val today = todayKey()
        val savedDate = prefs.getString("${feature.prefPrefix}_date", null)
        val used = if (savedDate == today) prefs.getInt("${feature.prefPrefix}_count", 0) else 0
        return DailyQuotaSnapshot(
            feature = feature,
            used = used,
            limit = feature.freeDailyLimit
        )
    }

    fun canUse(feature: QuotaFeature, isPremiumActive: Boolean): Boolean {
        if (isPremiumActive) return true
        return !getSnapshot(feature).isExhausted
    }

    fun recordUse(feature: QuotaFeature, isPremiumActive: Boolean): DailyQuotaSnapshot {
        if (isPremiumActive) return getSnapshot(feature)
        val today = todayKey()
        val current = getSnapshot(feature)
        val nextUsed = current.used + 1
        prefs.edit()
            .putString("${feature.prefPrefix}_date", today)
            .putInt("${feature.prefPrefix}_count", nextUsed)
            .apply()
        return DailyQuotaSnapshot(
            feature = feature,
            used = nextUsed,
            limit = feature.freeDailyLimit
        )
    }
}
