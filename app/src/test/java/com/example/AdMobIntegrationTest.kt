package com.example

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.core.AdBannerDiagnosticStatus
import com.example.core.AdMobConfig
import com.example.core.AdMobDiagnosticState
import com.example.data.YaFatouAiService
import com.example.model.SchoolLevel
import com.example.model.UserProfile
import com.example.ui.ROUTE_CHAT
import com.example.ui.ROUTE_PROFILE
import com.example.ui.ROUTE_TOOLS
import com.example.ui.screens.ProfileAndSettingsScreen
import com.example.ui.theme.YaFatouAiTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobIntegrationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setUp() {
        AdMobDiagnosticState.resetForTest()
    }

    @After
    fun tearDown() {
        AdMobDiagnosticState.resetForTest()
    }

    @Test
    fun configuredIdsAndDebugFallbackAreExact() {
        assertEquals("ca-app-pub-8288709684987923~2348562088", AdMobConfig.APP_ID)
        assertEquals("ca-app-pub-8288709684987923/6011428741", AdMobConfig.RELEASE_BANNER_AD_UNIT_ID)
        assertEquals("ca-app-pub-3940256099942544/9214589741", AdMobConfig.GOOGLE_TEST_BANNER_AD_UNIT_ID)

        // Debug builds must ALWAYS use Google's official adaptive banner test unit ID
        assertEquals(
            AdMobConfig.GOOGLE_TEST_BANNER_AD_UNIT_ID,
            AdMobConfig.resolveBannerAdUnitId(
                isDebug = true,
                releaseUnitId = AdMobConfig.RELEASE_BANNER_AD_UNIT_ID
            )
        )
        // Release builds resolve to the configured production unit ID
        assertEquals(
            AdMobConfig.RELEASE_BANNER_AD_UNIT_ID,
            AdMobConfig.resolveBannerAdUnitId(
                isDebug = false,
                releaseUnitId = AdMobConfig.RELEASE_BANNER_AD_UNIT_ID
            )
        )
        // Blank release override safely falls back to the real production ID
        assertEquals(
            AdMobConfig.RELEASE_BANNER_AD_UNIT_ID,
            AdMobConfig.resolveBannerAdUnitId(isDebug = false, releaseUnitId = "")
        )
    }

    @Test
    fun underAgeProtectionTriggersForCollegeProfile() {
        assertTrue(AdMobConfig.isUnderAgeSchoolLevel(SchoolLevel.COLLEGE.name))
        assertFalse(AdMobConfig.isUnderAgeSchoolLevel(SchoolLevel.LYCEE.name))
        assertFalse(AdMobConfig.isUnderAgeSchoolLevel(SchoolLevel.UNIVERSITE.name))
        assertFalse(AdMobConfig.isUnderAgeSchoolLevel(SchoolLevel.PRO.name))

        assertEquals(
            com.google.android.gms.ads.AgeRestrictedTreatment.CHILD,
            AdMobConfig.resolveAgeRestrictedTreatment(SchoolLevel.COLLEGE.name)
        )
        assertEquals(
            com.google.android.gms.ads.AgeRestrictedTreatment.TEEN,
            AdMobConfig.resolveAgeRestrictedTreatment(SchoolLevel.LYCEE.name)
        )
        assertEquals(
            com.google.android.gms.ads.AgeRestrictedTreatment.UNSPECIFIED,
            AdMobConfig.resolveAgeRestrictedTreatment(SchoolLevel.UNIVERSITE.name)
        )
        assertEquals(
            com.google.android.gms.ads.AgeRestrictedTreatment.UNSPECIFIED,
            AdMobConfig.resolveAgeRestrictedTreatment(SchoolLevel.PRO.name)
        )
    }

    @Test
    fun bannerHiddenDuringCriticalLoadingErrorsOfflineNoConsentAndSecondaryRoutes() {
        assertTrue(
            AdMobConfig.shouldDisplayBannerAd(
                currentRoute = ROUTE_CHAT,
                mainRoute = ROUTE_CHAT,
                isOnline = true,
                canRequestAds = true,
                isProfileLoadingOrError = false,
                isMessagesLoadingOrError = false,
                isChatBusyOrError = false
            )
        )
        assertFalse(
            AdMobConfig.shouldDisplayBannerAd(
                currentRoute = ROUTE_TOOLS,
                mainRoute = ROUTE_CHAT,
                isOnline = true,
                canRequestAds = true,
                isProfileLoadingOrError = false,
                isMessagesLoadingOrError = false,
                isChatBusyOrError = false
            )
        )
        assertFalse(
            AdMobConfig.shouldDisplayBannerAd(
                currentRoute = ROUTE_PROFILE,
                mainRoute = ROUTE_CHAT,
                isOnline = true,
                canRequestAds = true,
                isProfileLoadingOrError = false,
                isMessagesLoadingOrError = false,
                isChatBusyOrError = false
            )
        )
        assertFalse(
            AdMobConfig.shouldDisplayBannerAd(
                currentRoute = ROUTE_CHAT,
                mainRoute = ROUTE_CHAT,
                isOnline = false,
                canRequestAds = true,
                isProfileLoadingOrError = false,
                isMessagesLoadingOrError = false,
                isChatBusyOrError = false
            )
        )
        assertFalse(
            AdMobConfig.shouldDisplayBannerAd(
                currentRoute = ROUTE_CHAT,
                mainRoute = ROUTE_CHAT,
                isOnline = true,
                canRequestAds = false,
                isProfileLoadingOrError = false,
                isMessagesLoadingOrError = false,
                isChatBusyOrError = false
            )
        )
        assertFalse(
            AdMobConfig.shouldDisplayBannerAd(
                currentRoute = ROUTE_CHAT,
                mainRoute = ROUTE_CHAT,
                isOnline = true,
                canRequestAds = true,
                isProfileLoadingOrError = true,
                isMessagesLoadingOrError = false,
                isChatBusyOrError = false
            )
        )
        assertFalse(
            AdMobConfig.shouldDisplayBannerAd(
                currentRoute = ROUTE_CHAT,
                mainRoute = ROUTE_CHAT,
                isOnline = true,
                canRequestAds = true,
                isProfileLoadingOrError = false,
                isMessagesLoadingOrError = true,
                isChatBusyOrError = false
            )
        )
        assertFalse(
            AdMobConfig.shouldDisplayBannerAd(
                currentRoute = ROUTE_CHAT,
                mainRoute = ROUTE_CHAT,
                isOnline = true,
                canRequestAds = true,
                isProfileLoadingOrError = false,
                isMessagesLoadingOrError = false,
                isChatBusyOrError = true
            )
        )
    }

    @Test
    fun mergedManifestContainsAdMobAppIdAndDelayedMeasurement() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appInfo = context.packageManager.getApplicationInfo(
            context.packageName,
            PackageManager.GET_META_DATA
        )
        val metaData = appInfo.metaData
        assertEquals(
            AdMobConfig.APP_ID,
            metaData.getString("com.google.android.gms.ads.APPLICATION_ID")
        )
        assertTrue(metaData.getBoolean("com.google.android.gms.ads.DELAY_APP_MEASUREMENT_INIT", false))
    }

    @Test
    fun privacyOptionsButtonRespectsUmpRequirementAndDialogDisclosesAdMob() {
        var privacyClicked = false
        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    isOnline = true,
                    aiService = YaFatouAiService(),
                    isAdPrivacyOptionsRequired = true,
                    onOpenAdPrivacyOptions = { privacyClicked = true },
                    onSavePreferences = { _, _, _, _, _, _, _ -> }
                )
            }
        }

        composeTestRule.onNodeWithTag("ad_privacy_options_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(privacyClicked)

        composeTestRule.onNodeWithTag("privacy_policy_button")
            .performScrollTo()
            .performClick()

        composeTestRule.onNodeWithText("9. Publicité & consentement (Google AdMob)", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("sans publicité", substring = true, ignoreCase = true)
            .assertDoesNotExist()
    }

    @Test
    fun adaptiveBannerHeightHelpersAlwaysReservePositiveSize() {
        // Explicit pixel height from AdSize.getHeightInPixels
        assertEquals(
            180,
            com.example.ui.components.resolveAdaptiveBannerHeightPx(
                heightInPixels = 180,
                heightInDp = 60,
                density = 3f
            )
        )
        assertEquals(
            60f,
            com.example.ui.components.resolveAdaptiveBannerHeightDp(
                heightInPixels = 180,
                heightInDp = 60,
                density = 3f
            ).value,
            0.01f
        )

        // Fallback when SDK returns 0px before layout
        assertEquals(
            150,
            com.example.ui.components.resolveAdaptiveBannerHeightPx(
                heightInPixels = 0,
                heightInDp = 50,
                density = 3f
            )
        )
        assertEquals(
            50f,
            com.example.ui.components.resolveAdaptiveBannerHeightDp(
                heightInPixels = 0,
                heightInDp = 50,
                density = 3f
            ).value,
            0.01f
        )

        // Defensive fallback when both pixel and dp heights are 0/negative
        assertEquals(
            120,
            com.example.ui.components.resolveAdaptiveBannerHeightPx(
                heightInPixels = 0,
                heightInDp = -1,
                density = 2f
            )
        )
        assertEquals(
            60f,
            com.example.ui.components.resolveAdaptiveBannerHeightDp(
                heightInPixels = 0,
                heightInDp = -1,
                density = 2f
            ).value,
            0.01f
        )
    }

    @Test
    fun diagnosticDistinguishesMaskedBannerFromUnfilledOrFailedAd() {
        // 1. Masked because consent is pending
        val consentHide = AdMobConfig.resolveBannerHideStatus(
            currentRoute = ROUTE_CHAT,
            mainRoute = ROUTE_CHAT,
            isOnline = true,
            canRequestAds = false,
            isMobileAdsInitialized = false,
            isProfileLoadingOrError = false,
            isMessagesLoadingOrError = false,
            isChatBusyOrError = false
        )
        assertEquals(AdBannerDiagnosticStatus.HIDDEN_CONSENT_PENDING, consentHide?.first)

        // 2. Masked because SDK is not initialized yet
        val sdkHide = AdMobConfig.resolveBannerHideStatus(
            currentRoute = ROUTE_CHAT,
            mainRoute = ROUTE_CHAT,
            isOnline = true,
            canRequestAds = true,
            isMobileAdsInitialized = false,
            isProfileLoadingOrError = false,
            isMessagesLoadingOrError = false,
            isChatBusyOrError = false
        )
        assertEquals(AdBannerDiagnosticStatus.HIDDEN_SDK_NOT_INITIALIZED, sdkHide?.first)

        // 3. Eligible to display returns null hide reason
        assertNull(
            AdMobConfig.resolveBannerHideStatus(
                currentRoute = ROUTE_CHAT,
                mainRoute = ROUTE_CHAT,
                isOnline = true,
                canRequestAds = true,
                isMobileAdsInitialized = true,
                isProfileLoadingOrError = false,
                isMessagesLoadingOrError = false,
                isChatBusyOrError = false
            )
        )

        // 4. Error code mapping & state transitions
        assertEquals("ERROR_CODE_NO_FILL", AdMobConfig.mapAdLoadErrorCodeLabel(3))
        assertEquals("ERROR_CODE_NETWORK_ERROR", AdMobConfig.mapAdLoadErrorCodeLabel(2))
        assertEquals("ERROR_CODE_INTERNAL_ERROR", AdMobConfig.mapAdLoadErrorCodeLabel(0))
        assertTrue(AdMobConfig.isTransientAdLoadError(2))
        assertFalse(AdMobConfig.isTransientAdLoadError(3))

        AdMobDiagnosticState.recordGatingState(
            hideStatus = consentHide?.first,
            hideReason = consentHide?.second,
            isOnline = true,
            canRequestAds = false,
            isMobileAdsInitialized = false,
            isBannerVisible = false,
            shouldMountAdView = false
        )
        assertTrue(AdMobDiagnosticState.getSnapshot().isMaskedByAppRule)

        AdMobDiagnosticState.recordGatingState(
            hideStatus = null,
            hideReason = null,
            isOnline = true,
            canRequestAds = true,
            isMobileAdsInitialized = true,
            isBannerVisible = true,
            shouldMountAdView = true
        )
        AdMobDiagnosticState.recordLoadRequested(
            adUnitId = AdMobConfig.RELEASE_BANNER_AD_UNIT_ID,
            isTestUnit = false,
            attemptNumber = 1,
            widthPx = 1080,
            heightPx = 180,
            sizeLabel = "360x60dp"
        )
        assertEquals(AdBannerDiagnosticStatus.LOADING_AD, AdMobDiagnosticState.getSnapshot().status)
        assertFalse(AdMobDiagnosticState.getSnapshot().isMaskedByAppRule)

        AdMobDiagnosticState.recordAdFailed(
            adUnitId = AdMobConfig.RELEASE_BANNER_AD_UNIT_ID,
            isTestUnit = false,
            errorCode = 3,
            errorDomain = "com.google.android.gms.ads",
            errorMessage = "No fill.",
            responseInfoSummary = "ResponseInfo(null)"
        )
        val failedSnap = AdMobDiagnosticState.getSnapshot()
        assertEquals(AdBannerDiagnosticStatus.AD_FAILED, failedSnap.status)
        assertFalse(failedSnap.isMaskedByAppRule)
        assertEquals(3, failedSnap.lastErrorCode)
        assertEquals("ERROR_CODE_NO_FILL", failedSnap.lastErrorLabel)

        AdMobDiagnosticState.recordAdLoaded(
            adUnitId = AdMobConfig.RELEASE_BANNER_AD_UNIT_ID,
            isTestUnit = false,
            widthPx = 1080,
            heightPx = 180,
            sizeLabel = "360x60dp",
            responseId = "resp_123",
            mediationAdapter = "com.google.ads.mediation.admob.AdMobAdapter",
            responseInfoSummary = "resp_123"
        )
        val loadedSnap = AdMobDiagnosticState.getSnapshot()
        assertEquals(AdBannerDiagnosticStatus.AD_RECEIVED, loadedSnap.status)
        assertEquals("resp_123", loadedSnap.responseId)
    }

    @Test
    fun profileScreenDoesNotExposeAdMobDiagnosticCardOrRetryButton() {
        AdMobDiagnosticState.recordAdFailed(
            adUnitId = AdMobConfig.RELEASE_BANNER_AD_UNIT_ID,
            isTestUnit = false,
            errorCode = 3,
            errorDomain = "com.google.android.gms.ads",
            errorMessage = "No fill.",
            responseInfoSummary = "ResponseInfo(id=none)"
        )
        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    isOnline = true,
                    aiService = YaFatouAiService(),
                    onSavePreferences = { _, _, _, _, _, _, _ -> }
                )
            }
        }

        composeTestRule.onNodeWithText("Diagnostic bannière AdMob").assertDoesNotExist()
        composeTestRule.onNodeWithTag("ad_diagnostic_status_text").assertDoesNotExist()
        composeTestRule.onNodeWithTag("ad_diagnostic_error_text").assertDoesNotExist()
        composeTestRule.onNodeWithTag("ad_diagnostic_retry_button").assertDoesNotExist()
        composeTestRule.onNodeWithText("Relancer le diagnostic / chargement pub").assertDoesNotExist()
        composeTestRule.onNodeWithTag("privacy_policy_button")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
