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
    val umpStatus: String = "UNKNOWN",
    val adapterSummary: String = "",
    val lastErrorMessage: String? = null
)

/**
 * Explicit runtime status distinguishing whether the AdMob banner is hidden by app/consent/SDK
 * gating rules vs actively requesting, receiving, or failing to receive an ad from Google AdMob.
 */
enum class AdBannerDiagnosticStatus(val label: String) {
    HIDDEN_ROUTE("Masquée (hors écran principal Chat)"),
    HIDDEN_OFFLINE("Masquée (hors ligne)"),
    HIDDEN_CONSENT_PENDING("Masquée (consentement UMP en attente)"),
    HIDDEN_CONSENT_ERROR("Masquée (erreur UMP / consentement)"),
    HIDDEN_SDK_NOT_INITIALIZED("Masquée (SDK MobileAds non initialisé)"),
    HIDDEN_CHAT_OR_DATA_BUSY("Masquée (chargement ou erreur IA/profil en cours)"),
    MOUNTED_WAITING_LAYOUT("Montée (en attente de mesure Compose/fenêtre)"),
    LOADING_AD("Demande envoyée (loadAd en cours)"),
    AD_RECEIVED("Annonce reçue (onAdLoaded)"),
    AD_FAILED("Annonce non reçue (onAdFailedToLoad)")
}

/**
 * Live diagnostic snapshot of the AdMob banner pipeline, allowing immediate distinction between
 * a masked banner and an unfilled/failed ad request even on Release devices without Logcat.
 */
data class AdMobDiagnosticSnapshot(
    val status: AdBannerDiagnosticStatus = AdBannerDiagnosticStatus.HIDDEN_CONSENT_PENDING,
    val appId: String = AdMobConfig.APP_ID,
    val adUnitId: String = AdMobConfig.resolveBannerAdUnitId(),
    val isTestUnit: Boolean = BuildConfig.DEBUG,
    val isOnline: Boolean = false,
    val canRequestAds: Boolean = false,
    val isMobileAdsInitialized: Boolean = false,
    val isBannerVisible: Boolean = false,
    val shouldMountAdView: Boolean = false,
    val hideReason: String? = null,
    val umpStatus: String = "UNKNOWN",
    val adapterSummary: String = "",
    val maxAdContentRating: String = RequestConfiguration.MAX_AD_CONTENT_RATING_G,
    val ageTreatment: String = AgeRestrictedTreatment.UNSPECIFIED.name,
    val loadAttemptCount: Int = 0,
    val measuredWidthPx: Int = 0,
    val measuredHeightPx: Int = 0,
    val requestedSizeLabel: String = "",
    val responseId: String? = null,
    val mediationAdapter: String? = null,
    val lastErrorCode: Int? = null,
    val lastErrorLabel: String? = null,
    val lastErrorDomain: String? = null,
    val lastErrorMessage: String? = null,
    val lastResponseInfo: String? = null,
    val lastUpdatedAtMs: Long = 0L,
    val reloadNonce: Int = 0
) {
    val isMaskedByAppRule: Boolean
        get() = status == AdBannerDiagnosticStatus.HIDDEN_ROUTE ||
            status == AdBannerDiagnosticStatus.HIDDEN_OFFLINE ||
            status == AdBannerDiagnosticStatus.HIDDEN_CONSENT_PENDING ||
            status == AdBannerDiagnosticStatus.HIDDEN_CONSENT_ERROR ||
            status == AdBannerDiagnosticStatus.HIDDEN_SDK_NOT_INITIALIZED ||
            status == AdBannerDiagnosticStatus.HIDDEN_CHAT_OR_DATA_BUSY
}

object AdMobDiagnosticState {
    private val _state = MutableStateFlow(AdMobDiagnosticSnapshot())
    val state: StateFlow<AdMobDiagnosticSnapshot> = _state.asStateFlow()

    fun getSnapshot(): AdMobDiagnosticSnapshot = _state.value

    fun recordSdkConfig(
        umpStatus: String? = null,
        canRequestAds: Boolean? = null,
        isMobileAdsInitialized: Boolean? = null,
        adapterSummary: String? = null,
        ageTreatment: String? = null,
        lastConsentError: String? = null
    ) {
        _state.update { current ->
            current.copy(
                umpStatus = umpStatus ?: current.umpStatus,
                canRequestAds = canRequestAds ?: current.canRequestAds,
                isMobileAdsInitialized = isMobileAdsInitialized ?: current.isMobileAdsInitialized,
                adapterSummary = adapterSummary ?: current.adapterSummary,
                ageTreatment = ageTreatment ?: current.ageTreatment,
                lastErrorMessage = if (lastConsentError != null && current.status != AdBannerDiagnosticStatus.AD_FAILED) {
                    lastConsentError
                } else {
                    current.lastErrorMessage
                },
                lastUpdatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun recordGatingState(
        hideStatus: AdBannerDiagnosticStatus?,
        hideReason: String?,
        isOnline: Boolean,
        canRequestAds: Boolean,
        isMobileAdsInitialized: Boolean,
        isBannerVisible: Boolean,
        shouldMountAdView: Boolean,
        umpError: String? = null
    ) {
        _state.update { current ->
            val nextStatus = when {
                hideStatus != null -> hideStatus
                current.status == AdBannerDiagnosticStatus.AD_RECEIVED && isBannerVisible -> AdBannerDiagnosticStatus.AD_RECEIVED
                current.status == AdBannerDiagnosticStatus.AD_FAILED && isBannerVisible -> AdBannerDiagnosticStatus.AD_FAILED
                current.status == AdBannerDiagnosticStatus.LOADING_AD && isBannerVisible -> AdBannerDiagnosticStatus.LOADING_AD
                else -> AdBannerDiagnosticStatus.MOUNTED_WAITING_LAYOUT
            }
            current.copy(
                status = nextStatus,
                isOnline = isOnline,
                canRequestAds = canRequestAds,
                isMobileAdsInitialized = isMobileAdsInitialized,
                isBannerVisible = isBannerVisible,
                shouldMountAdView = shouldMountAdView,
                hideReason = hideReason,
                lastErrorMessage = if (hideStatus == AdBannerDiagnosticStatus.HIDDEN_CONSENT_ERROR) {
                    umpError ?: current.lastErrorMessage
                } else {
                    current.lastErrorMessage
                },
                lastUpdatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun recordLoadRequested(
        adUnitId: String,
        isTestUnit: Boolean,
        attemptNumber: Int,
        widthPx: Int,
        heightPx: Int,
        sizeLabel: String
    ) {
        _state.update { current ->
            current.copy(
                status = AdBannerDiagnosticStatus.LOADING_AD,
                adUnitId = adUnitId,
                isTestUnit = isTestUnit,
                hideReason = null,
                loadAttemptCount = attemptNumber,
                measuredWidthPx = widthPx,
                measuredHeightPx = heightPx,
                requestedSizeLabel = sizeLabel,
                lastErrorCode = null,
                lastErrorLabel = null,
                lastErrorDomain = null,
                lastErrorMessage = null,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun recordAdLoaded(
        adUnitId: String,
        isTestUnit: Boolean,
        widthPx: Int,
        heightPx: Int,
        sizeLabel: String,
        responseId: String?,
        mediationAdapter: String?,
        responseInfoSummary: String?
    ) {
        _state.update { current ->
            current.copy(
                status = AdBannerDiagnosticStatus.AD_RECEIVED,
                adUnitId = adUnitId,
                isTestUnit = isTestUnit,
                hideReason = null,
                measuredWidthPx = widthPx,
                measuredHeightPx = heightPx,
                requestedSizeLabel = sizeLabel,
                responseId = responseId,
                mediationAdapter = mediationAdapter,
                lastErrorCode = null,
                lastErrorLabel = null,
                lastErrorDomain = null,
                lastErrorMessage = null,
                lastResponseInfo = responseInfoSummary,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun recordAdFailed(
        adUnitId: String,
        isTestUnit: Boolean,
        errorCode: Int,
        errorDomain: String,
        errorMessage: String,
        responseInfoSummary: String?
    ) {
        _state.update { current ->
            current.copy(
                status = AdBannerDiagnosticStatus.AD_FAILED,
                adUnitId = adUnitId,
                isTestUnit = isTestUnit,
                hideReason = null,
                lastErrorCode = errorCode,
                lastErrorLabel = AdMobConfig.mapAdLoadErrorCodeLabel(errorCode),
                lastErrorDomain = errorDomain,
                lastErrorMessage = errorMessage,
                lastResponseInfo = responseInfoSummary,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun requestBannerReload() {
        _state.update { current ->
            current.copy(
                reloadNonce = current.reloadNonce + 1,
                lastUpdatedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun resetForTest() {
        _state.value = AdMobDiagnosticSnapshot()
    }
}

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
     * Maps Google Mobile Ads [com.google.android.gms.ads.AdRequest] error codes to explicit labels.
     */
    fun mapAdLoadErrorCodeLabel(errorCode: Int): String = when (errorCode) {
        0 -> "ERROR_CODE_INTERNAL_ERROR"
        1 -> "ERROR_CODE_INVALID_REQUEST"
        2 -> "ERROR_CODE_NETWORK_ERROR"
        3 -> "ERROR_CODE_NO_FILL"
        8 -> "ERROR_CODE_APP_ID_MISSING"
        9 -> "ERROR_CODE_MEDIATION_NO_FILL"
        10 -> "ERROR_CODE_REQUEST_ID_MISMATCH"
        11 -> "ERROR_CODE_INVALID_AD_STRING"
        else -> "ERROR_CODE_UNKNOWN($errorCode)"
    }

    /**
     * Returns true when a LoadAdError code is potentially transient (network/internal) and safe
     * for a single delayed retry.
     */
    fun isTransientAdLoadError(errorCode: Int): Boolean =
        errorCode == 0 || errorCode == 2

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
     * Pure diagnostic helper returning the exact [AdBannerDiagnosticStatus] and human-readable
     * reason when the banner is hidden by application/consent/SDK rules, or null when eligible
     * to mount and request an ad.
     */
    fun resolveBannerHideStatus(
        currentRoute: String,
        mainRoute: String,
        isOnline: Boolean,
        canRequestAds: Boolean,
        isMobileAdsInitialized: Boolean,
        isProfileLoadingOrError: Boolean,
        isMessagesLoadingOrError: Boolean,
        isChatBusyOrError: Boolean,
        consentErrorMessage: String? = null
    ): Pair<AdBannerDiagnosticStatus, String>? = when {
        currentRoute != mainRoute ->
            AdBannerDiagnosticStatus.HIDDEN_ROUTE to "Écran actuel '$currentRoute' (bannière limitée à '$mainRoute')."
        !isOnline ->
            AdBannerDiagnosticStatus.HIDDEN_OFFLINE to "Appareil hors ligne (NetworkMonitor=false)."
        !canRequestAds && !consentErrorMessage.isNullOrBlank() ->
            AdBannerDiagnosticStatus.HIDDEN_CONSENT_ERROR to "Consentement UMP bloqué : $consentErrorMessage"
        !canRequestAds ->
            AdBannerDiagnosticStatus.HIDDEN_CONSENT_PENDING to "Consentement UMP non encore accordé (canRequestAds=false)."
        !isMobileAdsInitialized ->
            AdBannerDiagnosticStatus.HIDDEN_SDK_NOT_INITIALIZED to "MobileAds.initialize() pas encore terminé."
        isProfileLoadingOrError ->
            AdBannerDiagnosticStatus.HIDDEN_CHAT_OR_DATA_BUSY to "Profil utilisateur en chargement ou en erreur."
        isMessagesLoadingOrError ->
            AdBannerDiagnosticStatus.HIDDEN_CHAT_OR_DATA_BUSY to "Messages de conversation en chargement ou en erreur."
        isChatBusyOrError ->
            AdBannerDiagnosticStatus.HIDDEN_CHAT_OR_DATA_BUSY to "Réponse Gemini en cours ou état d'erreur actif."
        else -> null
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

    @Volatile
    private var lastConsentAttemptMs: Long = 0L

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
        AdMobDiagnosticState.recordSdkConfig(ageTreatment = treatment.name)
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
        lastConsentAttemptMs = System.currentTimeMillis()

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
                    umpStatus = "UNAVAILABLE",
                    lastErrorMessage = err.localizedMessage
                )
            }
            AdMobDiagnosticState.recordSdkConfig(
                umpStatus = "UNAVAILABLE",
                canRequestAds = false,
                lastConsentError = err.localizedMessage
            )
        }.getOrNull() ?: return

        consentInformation = info
        val initialStatus = safeConsentStatus(info)
        val initialCanRequest = safeCanRequestAds(info)
        Log.i(
            TAG,
            "Starting UMP consent update (testUnit=${BuildConfig.DEBUG}, cachedCanRequest=$initialCanRequest, status=$initialStatus, formAvailable=${safeFormAvailable(info)})."
        )
        AdMobDiagnosticState.recordSdkConfig(
            umpStatus = initialStatus,
            canRequestAds = initialCanRequest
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
                        syncConsentStateAndInitIfAllowed(info, formError?.let { "UMP(${it.errorCode}): ${it.message}" })
                    }
                },
                { requestError ->
                    consentRequestInFlight.set(false)
                    Log.w(TAG, "UMP consent update error (${requestError.errorCode}): ${requestError.message}")
                    syncConsentStateAndInitIfAllowed(info, "UMP(${requestError.errorCode}): ${requestError.message}")
                }
            )
        }.onFailure { err ->
            consentRequestInFlight.set(false)
            Log.w(TAG, "UMP requestConsentInfoUpdate failed: ${err.localizedMessage}")
            syncConsentStateAndInitIfAllowed(info, err.localizedMessage)
        }

        // If a valid prior consent decision is already cached on device, start initializing right away.
        if (initialCanRequest) {
            syncConsentStateAndInitIfAllowed(info, null)
        }
    }

    /**
     * Retries UMP consent update or Mobile Ads initialization after connectivity recovery or
     * manual diagnostic retry. Cooldown prevents redundant UMP calls when already online.
     */
    fun retryConsentIfNeeded(
        activity: Activity,
        schoolLevelName: String? = null,
        forceConsentRefresh: Boolean = false
    ) {
        val current = _state.value
        if (current.canRequestAds && current.isMobileAdsInitialized && !forceConsentRefresh) return
        if (current.canRequestAds && !current.isMobileAdsInitialized) {
            Log.i(TAG, "Retrying Mobile Ads initialization (consent already granted).")
            initializeMobileAdsOnce()
            return
        }
        val elapsed = System.currentTimeMillis() - lastConsentAttemptMs
        if (!forceConsentRefresh && elapsed < CONSENT_RETRY_COOLDOWN_MS) {
            return
        }
        Log.i(TAG, "Retrying UMP consent update (force=$forceConsentRefresh, lastError=${current.lastErrorMessage}).")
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
        val statusLabel = safeConsentStatus(info)
        val privacyRequired = runCatching {
            info.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        }.getOrDefault(false)

        Log.i(
            TAG,
            "UMP state synced (canRequestAds=$canRequest, status=$statusLabel, privacyOptionsRequired=$privacyRequired, error=${errorMessage ?: "none"})."
        )

        _state.update {
            it.copy(
                canRequestAds = canRequest,
                isPrivacyOptionsRequired = privacyRequired,
                umpStatus = statusLabel,
                lastErrorMessage = errorMessage
            )
        }
        AdMobDiagnosticState.recordSdkConfig(
            umpStatus = statusLabel,
            canRequestAds = canRequest,
            lastConsentError = errorMessage
        )

        if (canRequest) {
            initializeMobileAdsOnce()
        }
    }

    private fun initializeMobileAdsOnce() {
        if (!mobileAdsInitStarted.compareAndSet(false, true)) return
        Log.i(TAG, "Initializing Google Mobile Ads asynchronously (appId=${AdMobConfig.APP_ID}, testUnit=${BuildConfig.DEBUG})...")
        initScope.launch {
            runCatching {
                MobileAds.initialize(appContext) { initStatus ->
                    val adapterSummary = initStatus.adapterStatusMap.entries.joinToString { (name, status) ->
                        val desc = status.description.takeIf { it.isNotBlank() }?.let { ":$it" }.orEmpty()
                        "$name=${status.initializationState}(${status.latency}ms$desc)"
                    }
                    _state.update {
                        it.copy(
                            isMobileAdsInitialized = true,
                            adapterSummary = adapterSummary
                        )
                    }
                    AdMobDiagnosticState.recordSdkConfig(
                        isMobileAdsInitialized = true,
                        adapterSummary = adapterSummary
                    )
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
                AdMobDiagnosticState.recordSdkConfig(
                    isMobileAdsInitialized = false,
                    lastConsentError = err.localizedMessage
                )
            }
        }
    }

    private fun safeCanRequestAds(info: ConsentInformation): Boolean =
        runCatching { info.canRequestAds() }.getOrDefault(false)

    private fun safeConsentStatus(info: ConsentInformation): String =
        runCatching {
            when (info.consentStatus) {
                ConsentInformation.ConsentStatus.NOT_REQUIRED -> "NOT_REQUIRED"
                ConsentInformation.ConsentStatus.REQUIRED -> "REQUIRED"
                ConsentInformation.ConsentStatus.OBTAINED -> "OBTAINED"
                else -> "UNKNOWN(${info.consentStatus})"
            }
        }.getOrDefault("UNKNOWN")

    private fun safeFormAvailable(info: ConsentInformation): Boolean =
        runCatching { info.isConsentFormAvailable }.getOrDefault(false)

    companion object {
        const val TAG = "YaFatouAdMob"
        private const val CONSENT_RETRY_COOLDOWN_MS = 10_000L
    }
}
