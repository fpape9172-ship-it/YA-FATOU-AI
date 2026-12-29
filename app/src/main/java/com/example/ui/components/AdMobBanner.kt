package com.example.ui.components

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.AdMobConfig
import com.example.ui.theme.LocalYaFatouGlow
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError

/**
 * Anchored adaptive AdMob banner designed to sit strictly beneath the YA FATOU AI header inside a
 * vertical Column layout so it never overlaps buttons, the message list, or the composer bar.
 *
 * - Keeps the AdView alive across temporary hiding (e.g., while a Gemini answer loads or errors)
 *   to avoid redundant ad requests, while pausing and collapsing it to zero height.
 * - Collapses completely when loading fails so no empty placeholder gap occupies screen space.
 */
@Composable
fun AdMobAdaptiveBanner(
    shouldMountAdView: Boolean,
    isBannerVisible: Boolean,
    modifier: Modifier = Modifier,
    adUnitId: String = AdMobConfig.resolveBannerAdUnitId()
) {
    if (!shouldMountAdView) return

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val glow = LocalYaFatouGlow.current

    var isAdLoaded by remember(adUnitId) { mutableStateOf(false) }
    var hasLoadFailed by remember(adUnitId) { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .testTag("admob_banner_container"),
        contentAlignment = Alignment.Center
    ) {
        val availableWidthDp = maxWidth.value.toInt().coerceAtLeast(320)
        val adaptiveSize = remember(context, availableWidthDp) {
            AdSize.getLargeAnchoredAdaptiveBannerAdSize(context, availableWidthDp)
        }

        val adView = remember(context, adUnitId, adaptiveSize) {
            AdView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                this.adUnitId = adUnitId
                setAdSize(adaptiveSize)
                adListener = object : AdListener() {
                    override fun onAdLoaded() {
                        isAdLoaded = true
                        hasLoadFailed = false
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        isAdLoaded = false
                        hasLoadFailed = true
                    }
                }
                loadAd(AdRequest.Builder().build())
            }
        }

        val latestBannerVisible by androidx.compose.runtime.rememberUpdatedState(isBannerVisible)
        val latestLoadFailed by androidx.compose.runtime.rememberUpdatedState(hasLoadFailed)

        LaunchedEffect(adView, isBannerVisible, hasLoadFailed) {
            val showView = isBannerVisible && !hasLoadFailed
            adView.visibility = if (showView) View.VISIBLE else View.GONE
            if (showView) {
                adView.resume()
            } else {
                adView.pause()
            }
        }

        DisposableEffect(lifecycleOwner, adView) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> if (latestBannerVisible && !latestLoadFailed) adView.resume()
                    Lifecycle.Event.ON_PAUSE -> adView.pause()
                    Lifecycle.Event.ON_DESTROY -> adView.destroy()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                adView.destroy()
            }
        }

        val showFrame = isBannerVisible && isAdLoaded && !hasLoadFailed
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
                    view.visibility = if (showView) View.VISIBLE else View.GONE
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (!isBannerVisible || hasLoadFailed) {
                            Modifier.height(0.dp)
                        } else {
                            Modifier
                        }
                    )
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
