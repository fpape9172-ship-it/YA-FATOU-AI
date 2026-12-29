package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.BuildConfig
import com.example.core.AdMobConfig
import com.example.core.AdMobDiagnosticState
import com.example.core.AdMobManager
import com.example.ui.theme.LocalYaFatouGlow
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val DEFAULT_FALLBACK_BANNER_HEIGHT_DP = 60
private const val TRANSIENT_AD_RETRY_DELAY_MS = 12_000L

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
 * Anchored adaptive AdMob banner placed directly below the YA FATOU AI header.
 *
 * Key reliability guarantees:
 * - Uses [AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize] matching Google's adaptive
 *   banner specification and production banner ad unit inventory.
 * - Waits until the underlying [AdView] is attached to the window, laid out with non-zero width
 *   and height, and visible (`isBannerVisible == true`) before calling `loadAd()`.
 * - Logs and records full diagnostics ([AdMobDiagnosticState]) including `ResponseInfo`, measured
 *   dimensions, and exact `LoadAdError` code/domain/message so a masked banner is clearly
 *   distinguished from an unfilled or failed ad request.
 * - Collapses cleanly to `0.dp` when loading fails so no empty dark box remains visible.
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
    val diagnosticSnapshot by AdMobDiagnosticState.state.collectAsStateWithLifecycle()

    var isAdLoaded by remember(adUnitId) { mutableStateOf(false) }
    var hasLoadFailed by remember(adUnitId) { mutableStateOf(false) }
    var lastFailedCode by remember(adUnitId) { mutableStateOf<Int?>(null) }
    var loadAttempt by remember(adUnitId) { mutableIntStateOf(0) }
    var requestedAttemptForCurrentView by remember(adUnitId) { mutableIntStateOf(-1) }
    var transientRetryCount by remember(adUnitId) { mutableIntStateOf(0) }
    var wasOnline by remember(adUnitId) { mutableStateOf(isOnline) }
    var lastSeenReloadNonce by remember(adUnitId) { mutableIntStateOf(diagnosticSnapshot.reloadNonce) }

    var isViewAttached by remember(adUnitId) { mutableStateOf(false) }
    var measuredWidthPx by remember(adUnitId) { mutableIntStateOf(0) }
    var measuredHeightPx by remember(adUnitId) { mutableIntStateOf(0) }

    LaunchedEffect(diagnosticSnapshot.reloadNonce) {
        if (diagnosticSnapshot.reloadNonce != lastSeenReloadNonce) {
            lastSeenReloadNonce = diagnosticSnapshot.reloadNonce
            Log.i(AdMobManager.TAG, "Manual AdMob reload requested (nonce=${diagnosticSnapshot.reloadNonce}).")
            hasLoadFailed = false
            lastFailedCode = null
            isAdLoaded = false
            transientRetryCount = 0
            loadAttempt++
        }
    }

    LaunchedEffect(isOnline, hasLoadFailed) {
        if (!wasOnline && isOnline && hasLoadFailed) {
            Log.i(AdMobManager.TAG, "Network recovered after banner failure; retrying banner load.")
            hasLoadFailed = false
            lastFailedCode = null
            isAdLoaded = false
            transientRetryCount = 0
            loadAttempt++
        }
        wasOnline = isOnline
    }

    LaunchedEffect(hasLoadFailed, lastFailedCode, isOnline) {
        val code = lastFailedCode
        if (hasLoadFailed && isOnline && code != null &&
            AdMobConfig.isTransientAdLoadError(code) &&
            transientRetryCount < 1
        ) {
            delay(TRANSIENT_AD_RETRY_DELAY_MS)
            transientRetryCount++
            hasLoadFailed = false
            lastFailedCode = null
            isAdLoaded = false
            loadAttempt++
            Log.i(
                AdMobManager.TAG,
                "Retrying banner after transient error (${AdMobConfig.mapAdLoadErrorCodeLabel(code)}, retry=$transientRetryCount)."
            )
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .testTag("admob_banner_container"),
        contentAlignment = Alignment.Center
    ) {
        val availableWidthDp = maxWidth.value.roundToInt().coerceIn(320, 960)
        val adaptiveSize = remember(adViewContext, availableWidthDp) {
            val candidate = AdSize.getLargeAnchoredAdaptiveBannerAdSize(adViewContext, availableWidthDp)
            if (candidate == AdSize.INVALID || candidate.width <= 0 || candidate.height <= 0) {
                AdSize.BANNER
            } else {
                candidate
            }
        }
        val adaptiveSizeLabel = remember(adaptiveSize) {
            "${adaptiveSize.width}x${adaptiveSize.height}dp"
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
            requestedAttemptForCurrentView = -1
            isViewAttached = false
            measuredWidthPx = 0
            measuredHeightPx = 0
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
                        lastFailedCode = null
                        val info = runCatching { responseInfo }.getOrNull()
                        val responseId = info?.responseId
                        val adapterClass = info?.mediationAdapterClassName
                        val responseSummary = info?.toString()?.replace(Regex("\\s+"), " ")?.take(280)
                        val w = width.takeIf { it > 0 } ?: measuredWidth
                        val h = height.takeIf { it > 0 } ?: measuredHeight.takeIf { it > 0 } ?: adaptiveHeightPx
                        AdMobDiagnosticState.recordAdLoaded(
                            adUnitId = adUnitId,
                            isTestUnit = BuildConfig.DEBUG,
                            widthPx = w,
                            heightPx = h,
                            sizeLabel = adaptiveSizeLabel,
                            responseId = responseId,
                            mediationAdapter = adapterClass,
                            responseInfoSummary = responseSummary
                        )
                        Log.i(
                            AdMobManager.TAG,
                            "Banner onAdLoaded (unit=$adUnitId, testUnit=${BuildConfig.DEBUG}, size=$adaptiveSizeLabel, " +
                                "viewPx=${w}x${h}, childCount=$childCount, responseId=${responseId ?: "none"}, adapter=${adapterClass ?: "none"})."
                        )
                        post {
                            visibility = View.VISIBLE
                            resume()
                            requestLayout()
                            invalidate()
                        }
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        isAdLoaded = false
                        hasLoadFailed = true
                        lastFailedCode = error.code
                        val codeLabel = AdMobConfig.mapAdLoadErrorCodeLabel(error.code)
                        val responseSummary = error.responseInfo?.toString()?.replace(Regex("\\s+"), " ")?.take(280)
                        AdMobDiagnosticState.recordAdFailed(
                            adUnitId = adUnitId,
                            isTestUnit = BuildConfig.DEBUG,
                            errorCode = error.code,
                            errorDomain = error.domain,
                            errorMessage = error.message,
                            responseInfoSummary = responseSummary
                        )
                        Log.w(
                            AdMobManager.TAG,
                            "Banner onAdFailedToLoad (unit=$adUnitId, testUnit=${BuildConfig.DEBUG}, " +
                                "code=${error.code} [$codeLabel], domain=${error.domain}, message=${error.message}, " +
                                "cause=${error.cause?.message ?: "none"}, responseInfo=${responseSummary ?: "none"})."
                        )
                    }

                    override fun onAdImpression() {
                        Log.i(AdMobManager.TAG, "Banner onAdImpression recorded (unit=$adUnitId).")
                    }
                }
                Log.i(
                    AdMobManager.TAG,
                    "Banner AdView created (unit=$adUnitId, testUnit=${BuildConfig.DEBUG}, size=$adaptiveSizeLabel, " +
                        "widthDp=$availableWidthDp, heightDp=$adaptiveHeightDp, heightPx=$adaptiveHeightPx, activityContext=${activityContext != null})."
                )
            }
        }

        DisposableEffect(adView) {
            val attachListener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    isViewAttached = true
                    if (v.width > 0) measuredWidthPx = v.width
                    if (v.height > 0) measuredHeightPx = v.height
                }

                override fun onViewDetachedFromWindow(v: View) {
                    isViewAttached = false
                }
            }
            val layoutListener = View.OnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
                val w = right - left
                val h = bottom - top
                if (w > 0 && w != measuredWidthPx) measuredWidthPx = w
                if (h > 0 && h != measuredHeightPx) measuredHeightPx = h
                isViewAttached = v.isAttachedToWindow
            }
            isViewAttached = adView.isAttachedToWindow
            if (adView.width > 0) measuredWidthPx = adView.width
            if (adView.height > 0) measuredHeightPx = adView.height
            adView.addOnAttachStateChangeListener(attachListener)
            adView.addOnLayoutChangeListener(layoutListener)
            onDispose {
                adView.removeOnAttachStateChangeListener(attachListener)
                adView.removeOnLayoutChangeListener(layoutListener)
            }
        }

        val latestBannerVisible by rememberUpdatedState(isBannerVisible)
        val latestLoadFailed by rememberUpdatedState(hasLoadFailed)

        LaunchedEffect(
            adView,
            loadAttempt,
            isViewAttached,
            measuredWidthPx,
            measuredHeightPx,
            isBannerVisible,
            isOnline,
            hasLoadFailed
        ) {
            val canLoadNow = isViewAttached &&
                measuredWidthPx > 0 &&
                measuredHeightPx > 0 &&
                isBannerVisible &&
                isOnline &&
                !hasLoadFailed &&
                requestedAttemptForCurrentView != loadAttempt

            if (canLoadNow) {
                requestedAttemptForCurrentView = loadAttempt
                adView.visibility = View.VISIBLE
                adView.resume()
                AdMobDiagnosticState.recordLoadRequested(
                    adUnitId = adUnitId,
                    isTestUnit = BuildConfig.DEBUG,
                    attemptNumber = loadAttempt + 1,
                    widthPx = measuredWidthPx,
                    heightPx = measuredHeightPx,
                    sizeLabel = adaptiveSizeLabel
                )
                Log.i(
                    AdMobManager.TAG,
                    "Requesting banner load (attempt=${loadAttempt + 1}, unit=$adUnitId, testUnit=${BuildConfig.DEBUG}, " +
                        "size=$adaptiveSizeLabel, bounds=${measuredWidthPx}x${measuredHeightPx}px)."
                )
                runCatching {
                    adView.loadAd(AdRequest.Builder().build())
                }.onFailure { err ->
                    hasLoadFailed = true
                    AdMobDiagnosticState.recordAdFailed(
                        adUnitId = adUnitId,
                        isTestUnit = BuildConfig.DEBUG,
                        errorCode = -1,
                        errorDomain = "java.lang.Exception",
                        errorMessage = err.localizedMessage ?: "loadAd threw exception",
                        responseInfoSummary = null
                    )
                    Log.w(AdMobManager.TAG, "Banner loadAd threw exception: ${err.localizedMessage}")
                }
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
                "Banner visibility updated (visible=$showView, isAdLoaded=$isAdLoaded, hasLoadFailed=$hasLoadFailed, " +
                    "attached=$isViewAttached, bounds=${measuredWidthPx}x${measuredHeightPx}px, targetHeightPx=$targetHeightPx)."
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (reserveHeight) {
                        Modifier.background(MaterialTheme.colorScheme.surface)
                    } else {
                        Modifier
                    }
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (reserveHeight) adaptiveHeightDp else 0.dp),
                contentAlignment = Alignment.Center
            ) {
                if (reserveHeight && !isAdLoaded) {
                    Text(
                        text = "Espace sponsorisé · chargement...",
                        style = MaterialTheme.typography.labelSmall,
                        color = glow.neonAccent.copy(alpha = 0.72f),
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }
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
                            view.requestLayout()
                        }
                        view.visibility = if (showView) View.VISIBLE else View.GONE
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (reserveHeight) adaptiveHeightDp else 0.dp)
                        .testTag("admob_banner_view")
                )
            }
            if (reserveHeight) {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = glow.cardBorder
                )
            }
        }
    }
}
