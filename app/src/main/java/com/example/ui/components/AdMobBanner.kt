package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.BuildConfig
import com.example.core.AdMobConfig
import com.example.core.AdMobManager
import com.example.ui.theme.LocalYaFatouGlow
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import kotlin.math.roundToInt

private const val DEFAULT_FALLBACK_BANNER_HEIGHT_DP = 60

internal fun resolveAdaptiveBannerHeightPx(
    heightInPixels: Int,
    heightInDp: Int,
    density: Float
): Int {
    if (heightInPixels > 0) return heightInPixels
    val dp = if (heightInDp > 0) heightInDp else DEFAULT_FALLBACK_BANNER_HEIGHT_DP
    return (dp * density.coerceAtLeast(1f)).roundToInt().coerceAtLeast(1)
}

internal fun resolveAdaptiveBannerHeightDp(
    heightInPixels: Int,
    heightInDp: Int,
    density: Float
): Dp {
    if (heightInPixels > 0 && density > 0f) {
        return (heightInPixels / density).dp
    }
    return (if (heightInDp > 0) heightInDp else DEFAULT_FALLBACK_BANNER_HEIGHT_DP).dp
}

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}

/**
 * Anchored adaptive AdMob banner designed to sit strictly beneath the YA FATOU AI header inside a
 * vertical Column layout so it never overlaps buttons, the message list, or the composer bar.
 *
 * - Reserves the exact adaptive banner height while visible and not failed so Compose never
 *   collapses the underlying AdView/WebView to 0 px prior to paint.
 * - Keeps the AdView alive across temporary hiding (e.g., while a Gemini answer loads or errors)
 *   to avoid redundant ad requests, while pausing and collapsing it to zero height.
 * - Collapses completely when loading fails so no empty placeholder gap occupies screen space,
 *   and retries once if network connectivity recovers.
 */
@Composable
fun AdMobAdaptiveBanner(
    shouldMountAdView: Boolean,
    isBannerVisible: Boolean,
    modifier: Modifier = Modifier,
    isOnline: Boolean = true,
    adUnitId: String = AdMobConfig.resolveBannerAdUnitId()
) {
    if (!shouldMountAdView) return

    val context = LocalContext.current
    val activityContext = remember(context) { context.findActivityOrNull() }
    val adViewContext = activityContext ?: context
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val glow = LocalYaFatouGlow.current

    var isAdLoaded by remember(adUnitId) { mutableStateOf(false) }
    var hasLoadFailed by remember(adUnitId) { mutableStateOf(false) }
    var loadAttempt by remember(adUnitId) { mutableIntStateOf(0) }
    var wasOnline by remember(adUnitId) { mutableStateOf(isOnline) }

    LaunchedEffect(isOnline, hasLoadFailed) {
        if (!wasOnline && isOnline && hasLoadFailed) {
            Log.i(AdMobManager.TAG, "Network recovered after banner failure; retrying banner load.")
            hasLoadFailed = false
            isAdLoaded = false
            loadAttempt++
        }
        wasOnline = isOnline
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .testTag("admob_banner_container"),
        contentAlignment = Alignment.Center
    ) {
        val availableWidthDp = maxWidth.value.toInt().coerceAtLeast(320)
        val adaptiveSize = remember(adViewContext, availableWidthDp) {
            AdSize.getLargeAnchoredAdaptiveBannerAdSize(adViewContext, availableWidthDp)
        }
        val adaptiveHeightPx = remember(adaptiveSize, adViewContext, density.density) {
            resolveAdaptiveBannerHeightPx(
                heightInPixels = runCatching { adaptiveSize.getHeightInPixels(adViewContext) }.getOrDefault(0),
                heightInDp = adaptiveSize.height,
                density = density.density
            )
        }
        val adaptiveHeightDp = remember(adaptiveSize, adViewContext, density.density) {
            resolveAdaptiveBannerHeightDp(
                heightInPixels = runCatching { adaptiveSize.getHeightInPixels(adViewContext) }.getOrDefault(0),
                heightInDp = adaptiveSize.height,
                density = density.density
            )
        }

        val adView = remember(adViewContext, adUnitId, availableWidthDp) {
            AdView(adViewContext).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    adaptiveHeightPx
                )
                this.adUnitId = adUnitId
                setAdSize(adaptiveSize)
                adListener = object : AdListener() {
                    override fun onAdLoaded() {
                        isAdLoaded = true
                        hasLoadFailed = false
                        Log.i(
                            AdMobManager.TAG,
                            "Banner onAdLoaded (unit=$adUnitId, testUnit=${BuildConfig.DEBUG}, heightPx=$adaptiveHeightPx)."
                        )
                        requestLayout()
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        isAdLoaded = false
                        hasLoadFailed = true
                        Log.w(
                            AdMobManager.TAG,
                            "Banner onAdFailedToLoad (unit=$adUnitId, testUnit=${BuildConfig.DEBUG}, code=${error.code}, domain=${error.domain}, message=${error.message})."
                        )
                    }
                }
                Log.i(
                    AdMobManager.TAG,
                    "Banner AdView created (unit=$adUnitId, testUnit=${BuildConfig.DEBUG}, widthDp=$availableWidthDp, heightDp=$adaptiveHeightDp, heightPx=$adaptiveHeightPx, activityContext=${activityContext != null})."
                )
            }
        }

        val latestBannerVisible by rememberUpdatedState(isBannerVisible)
        val latestLoadFailed by rememberUpdatedState(hasLoadFailed)

        LaunchedEffect(adView, loadAttempt) {
            if (isBannerVisible && !hasLoadFailed) {
                adView.resume()
            }
            Log.i(
                AdMobManager.TAG,
                "Requesting banner load (attempt=${loadAttempt + 1}, unit=$adUnitId, testUnit=${BuildConfig.DEBUG})."
            )
            runCatching {
                adView.loadAd(AdRequest.Builder().build())
            }.onFailure { err ->
                hasLoadFailed = true
                Log.w(AdMobManager.TAG, "Banner loadAd threw exception: ${err.localizedMessage}")
            }
        }

        LaunchedEffect(adView, isBannerVisible, hasLoadFailed, adaptiveHeightPx) {
            val showView = isBannerVisible && !hasLoadFailed
            val targetHeightPx = if (showView) adaptiveHeightPx else 0
            if (adView.layoutParams?.height != targetHeightPx) {
                adView.layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    targetHeightPx
                )
                adView.requestLayout()
            }
            adView.visibility = if (showView) View.VISIBLE else View.GONE
            if (showView) {
                adView.resume()
            } else {
                adView.pause()
            }
            Log.i(
                AdMobManager.TAG,
                "Banner visibility updated (visible=$showView, isAdLoaded=$isAdLoaded, hasLoadFailed=$hasLoadFailed, heightPx=$targetHeightPx)."
            )
        }

        DisposableEffect(lifecycleOwner, adView) {
            var destroyed = false
            val observer = LifecycleEventObserver { _, event ->
                if (destroyed) return@LifecycleEventObserver
                when (event) {
                    Lifecycle.Event.ON_RESUME -> if (latestBannerVisible && !latestLoadFailed) adView.resume()
                    Lifecycle.Event.ON_PAUSE -> adView.pause()
                    Lifecycle.Event.ON_DESTROY -> {
                        destroyed = true
                        adView.destroy()
                    }
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                if (!destroyed) {
                    destroyed = true
                    adView.destroy()
                }
            }
        }

        val reserveHeight = isBannerVisible && !hasLoadFailed
        val showFrame = reserveHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (showFrame) {
                        Modifier.background(MaterialTheme.colorScheme.surface)
                    } else {
                        Modifier
                    }
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AndroidView(
                factory = { adView },
                update = { view ->
                    val showView = isBannerVisible && !hasLoadFailed
                    val targetHeightPx = if (showView) adaptiveHeightPx else 0
                    if (view.layoutParams?.height != targetHeightPx) {
                        view.layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            targetHeightPx
                        )
                    }
                    view.visibility = if (showView) View.VISIBLE else View.GONE
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (reserveHeight) adaptiveHeightDp else 0.dp)
                    .testTag("admob_banner_view")
            )
            if (showFrame) {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = glow.cardBorder
                )
            }
        }
    }
}
