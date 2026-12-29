package com.example.core

import android.app.Activity
import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.model.SchoolLevel
import com.google.android.gms.ads.AgeRestrictedTreatment
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Immutable snapshot of AdMob / UMP consent and initialization state exposed to Compose UI.
 */
data class AdConsentUiState(
    val canRequestAds: Boolean = false,
    val isPrivacyOptionsRequired: Boolean = false,
    val isMobileAdsInitialized: Boolean = false,
    val isUnderAgeProfile: Boolean = false,
    val isUsingTestAdUnit: Boolean = BuildConfig.DEBUG,
    val lastErrorMessage: String? = null
)

/**
 * Central AdMob configuration, minor-safety policy helpers, and pure banner visibility rules.
 */
object AdMobConfig {
    const val APP_ID = "ca-app-pub-8288709684987923~2348562088"
    const val RELEASE_BANNER_AD_UNIT_ID = "ca-app-pub-8288709684987923/6011428741"
    const val GOOGLE_TEST_BANNER_AD_UNIT_ID = "ca-app-pub-3940256099942544/9214589741"

    /**
     * Always resolves to Google's official adaptive banner test unit ID in debug builds,
     * and to the configured production unit ID in release builds.
     */
    fun resolveBannerAdUnitId(
        isDebug: Boolean = BuildConfig.DEBUG,
        releaseUnitId: String = BuildConfig.ADMOB_BANNER_AD_UNIT_ID
    ): String = if (isDebug) {
        GOOGLE_TEST_BANNER_AD_UNIT_ID
    } else {
        releaseUnitId.ifBlank { RELEASE_BANNER_AD_UNIT_ID }
    }

    /**
     * Determines whether a selected school level corresponds to students who should be treated
     * with minor-safe under-age-of-consent ad protections (e.g., Collège).
     */
    fun isUnderAgeSchoolLevel(schoolLevelName: String): Boolean =
        schoolLevelName == SchoolLevel.COLLEGE.name

    /**
     * Maps the active school level to Google Mobile Ads 25.x unified [AgeRestrictedTreatment]:
     * - Collège -> [AgeRestrictedTreatment.CHILD]
     * - Lycée -> [AgeRestrictedTreatment.TEEN]
     * - Université / Pro -> [AgeRestrictedTreatment.UNSPECIFIED] (still capped at G content rating)
     */
    fun resolveAgeRestrictedTreatment(schoolLevelName: String?): AgeRestrictedTreatment = when (schoolLevelName) {
        SchoolLevel.COLLEGE.name -> AgeRestrictedTreatment.CHILD
        SchoolLevel.LYCEE.name -> AgeRestrictedTreatment.TEEN
        else -> AgeRestrictedTreatment.UNSPECIFIED
    }

    /**
     * Pure rule enforcing where and when the anchored adaptive banner may appear:
     * - Only on the main screen ([mainRoute], default Chat)
     * - Only while online
     * - Only after UMP consent permits ad requests
     * - Never during critical loading or error states
     */
    fun shouldDisplayBannerAd(
        currentRoute: String,
        mainRoute: String,
        isOnline: Boolean,
        canRequestAds: Boolean,
        isProfileLoadingOrError: Boolean,
        isMessagesLoadingOrError: Boolean,
        isChatBusyOrError: Boolean
    ): Boolean {
        if (currentRoute != mainRoute) return false
        if (!isOnline) return false
        if (!canRequestAds) return false
        if (isProfileLoadingOrError) return false
        if (isMessagesLoadingOrError) return false
        if (isChatBusyOrError) return false
        return true
    }
}

/**
 * Manages Google User Messaging Platform (UMP) consent, minor-safe ad request configuration,
 * and asynchronous Mobile Ads SDK initialization without holding any Activity reference.
 */
class AdMobManager(context: Context) {
    private val appContext = context.applicationContext
    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mobileAdsInitStarted = AtomicBoolean(false)
    private val consentRequestInFlight = AtomicBoolean(false)

    private val _state = MutableStateFlow(
        AdConsentUiState(
            isUsingTestAdUnit = BuildConfig.DEBUG
        )
    )
    val state: StateFlow<AdConsentUiState> = _state.asStateFlow()

    @Volatile
    private var consentInformation: ConsentInformation? = null

    /**
     * Updates AdMob [RequestConfiguration] to remain strictly family- and minor-safe (max content
     * rating G) and applies Google's unified [AgeRestrictedTreatment] based on the active profile.
     */
    fun applyMinorSafeRequestConfiguration(schoolLevelName: String?) {
        val isUnderAgeProfile = schoolLevelName != null && AdMobConfig.isUnderAgeSchoolLevel(schoolLevelName)
        val treatment = AdMobConfig.resolveAgeRestrictedTreatment(schoolLevelName)
        _state.update { it.copy(isUnderAgeProfile = isUnderAgeProfile) }
        runCatching {
            val requestConfig = MobileAds.getRequestConfiguration()
                .toBuilder()
                .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_G)
                .setAgeRestrictedTreatment(treatment)
                .build()
            MobileAds.setRequestConfiguration(requestConfig)
            Log.i(TAG, "Applied RequestConfiguration (maxRating=G, ageTreatment=$treatment, isUnderAge=$isUnderAgeProfile).")
        }.onFailure { err ->
            Log.w(TAG, "Unable to apply AdMob RequestConfiguration: ${err.localizedMessage}")
        }
    }

    /**
     * Requests UMP consent status on app launch, shows the consent form if required, and
     * initializes Google Mobile Ads off the main thread only when consent allows ad requests.
     */
    fun requestConsentAndInitialize(
        activity: Activity,
        schoolLevelName: String? = null
    ) {
        if (!consentRequestInFlight.compareAndSet(false, true)) {
            Log.i(TAG, "Consent request already in flight; skipping duplicate call.")
            return
        }

        val isUnderAgeProfile = schoolLevelName != null && AdMobConfig.isUnderAgeSchoolLevel(schoolLevelName)
        applyMinorSafeRequestConfiguration(schoolLevelName)

        val info = runCatching {
            UserMessagingPlatform.getConsentInformation(appContext)
        }.onFailure { err ->
            consentRequestInFlight.set(false)
            Log.w(TAG, "UMP unavailable: ${err.localizedMessage}")
            _state.update {
                it.copy(
                    canRequestAds = false,
                    lastErrorMessage = err.localizedMessage
                )
            }
        }.getOrNull() ?: return

        consentInformation = info
        Log.i(
            TAG,
            "Starting UMP consent update (testUnit=${BuildConfig.DEBUG}, cachedCanRequest=${safeCanRequestAds(info)}, status=${safeConsentStatus(info)}, formAvailable=${safeFormAvailable(info)})."
        )

        val params = ConsentRequestParameters.Builder()
            .setTagForUnderAgeOfConsent(isUnderAgeProfile)
            .build()

        runCatching {
            info.requestConsentInfoUpdate(
                activity,
                params,
                {
                    if (activity.isFinishing || activity.isDestroyed) {
                        consentRequestInFlight.set(false)
                        Log.i(TAG, "Activity finishing/destroyed before showing UMP form.")
                        return@requestConsentInfoUpdate
                    }
                    Log.i(
                        TAG,
                        "UMP consent update succeeded (canRequest=${safeCanRequestAds(info)}, status=${safeConsentStatus(info)}, formAvailable=${safeFormAvailable(info)})."
                    )
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { formError ->
                        consentRequestInFlight.set(false)
                        if (formError != null) {
                            Log.w(TAG, "UMP consent form error (${formError.errorCode}): ${formError.message}")
                        }
                        syncConsentStateAndInitIfAllowed(info, formError?.message)
                    }
                },
                { requestError ->
                    consentRequestInFlight.set(false)
                    Log.w(TAG, "UMP consent update error (${requestError.errorCode}): ${requestError.message}")
                    syncConsentStateAndInitIfAllowed(info, requestError.message)
                }
            )
        }.onFailure { err ->
            consentRequestInFlight.set(false)
            Log.w(TAG, "UMP requestConsentInfoUpdate failed: ${err.localizedMessage}")
            syncConsentStateAndInitIfAllowed(info, err.localizedMessage)
        }

        // If a valid prior consent decision is already cached on device, start initializing right away.
        if (safeCanRequestAds(info)) {
            syncConsentStateAndInitIfAllowed(info, null)
        }
    }

    /**
     * Retries UMP consent update or Mobile Ads initialization after connectivity recovery if ads
     * are not yet permitted or initialized. Safe to call repeatedly; no-op once ready or in flight.
     */
    fun retryConsentIfNeeded(
        activity: Activity,
        schoolLevelName: String? = null
    ) {
        val current = _state.value
        if (current.canRequestAds && current.isMobileAdsInitialized) return
        if (current.canRequestAds && !current.isMobileAdsInitialized) {
            Log.i(TAG, "Retrying Mobile Ads initialization (consent already granted).")
            initializeMobileAdsOnce()
            return
        }
        Log.i(TAG, "Retrying UMP consent update after connectivity/state recovery (lastError=${current.lastErrorMessage}).")
        requestConsentAndInitialize(activity = activity, schoolLevelName = schoolLevelName)
    }

    /**
     * Opens Google's privacy options form so users can review or withdraw ad consent at any time.
     */
    fun showPrivacyOptionsForm(
        activity: Activity,
        onCompleted: (String?) -> Unit = {}
    ) {
        val info = consentInformation ?: runCatching {
            UserMessagingPlatform.getConsentInformation(appContext)
        }.getOrNull()?.also { consentInformation = it }

        if (info == null) {
            onCompleted("Options de confidentialité indisponibles sur cet appareil.")
            return
        }

        runCatching {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
                syncConsentStateAndInitIfAllowed(info, formError?.message)
                onCompleted(formError?.message)
            }
        }.onFailure { err ->
            Log.w(TAG, "showPrivacyOptionsForm failed: ${err.localizedMessage}")
            onCompleted(err.localizedMessage)
        }
    }

    private fun syncConsentStateAndInitIfAllowed(
        info: ConsentInformation,
        errorMessage: String?
    ) {
        val canRequest = safeCanRequestAds(info)
        val privacyRequired = runCatching {
            info.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        }.getOrDefault(false)

        Log.i(
            TAG,
            "UMP state synced (canRequestAds=$canRequest, status=${safeConsentStatus(info)}, privacyOptionsRequired=$privacyRequired, error=${errorMessage ?: "none"})."
        )

        _state.update {
            it.copy(
                canRequestAds = canRequest,
                isPrivacyOptionsRequired = privacyRequired,
                lastErrorMessage = errorMessage
            )
        }

        if (canRequest) {
            initializeMobileAdsOnce()
        }
    }

    private fun initializeMobileAdsOnce() {
        if (!mobileAdsInitStarted.compareAndSet(false, true)) return
        Log.i(TAG, "Initializing Google Mobile Ads asynchronously (testUnit=${BuildConfig.DEBUG})...")
        initScope.launch {
            runCatching {
                MobileAds.initialize(appContext) { initStatus ->
                    val adapterSummary = initStatus.adapterStatusMap.entries.joinToString { (name, status) ->
                        "$name=${status.initializationState}(${status.latency}ms)"
                    }
                    _state.update { it.copy(isMobileAdsInitialized = true) }
                    Log.i(TAG, "Google Mobile Ads initialized (testUnit=${BuildConfig.DEBUG}, adapters=[$adapterSummary]).")
                }
            }.onFailure { err ->
                mobileAdsInitStarted.set(false)
                Log.w(TAG, "MobileAds.initialize failed: ${err.localizedMessage}")
                _state.update {
                    it.copy(
                        isMobileAdsInitialized = false,
                        lastErrorMessage = err.localizedMessage
                    )
                }
            }
        }
    }

    private fun safeCanRequestAds(info: ConsentInformation): Boolean =
        runCatching { info.canRequestAds() }.getOrDefault(false)

    private fun safeConsentStatus(info: ConsentInformation): String =
        runCatching { info.consentStatus.toString() }.getOrDefault("UNKNOWN")

    private fun safeFormAvailable(info: ConsentInformation): Boolean =
        runCatching { info.isConsentFormAvailable }.getOrDefault(false)

    companion object {
        const val TAG = "YaFatouAdMob"
    }
}
