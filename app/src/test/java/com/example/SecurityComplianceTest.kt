package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.YaFatouAiService
import com.example.model.UserProfile
import com.example.ui.screens.ProfileAndSettingsScreen
import com.example.ui.theme.YaFatouAiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityComplianceTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun networkSecurityConfigAndManifestEnforceHttpsOnly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nscId = context.resources.getIdentifier("network_security_config", "xml", context.packageName)
        assertTrue("network_security_config.xml resource must exist", nscId != 0)

        val parser = context.resources.getXml(nscId)
        var foundBaseConfig = false
        var cleartextValue: String? = null
        val certSources = mutableListOf<String>()
        while (parser.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG) {
                when (parser.name) {
                    "base-config" -> {
                        foundBaseConfig = true
                        cleartextValue = parser.getAttributeValue(null, "cleartextTrafficPermitted")
                    }
                    "certificates" -> {
                        parser.getAttributeValue(null, "src")?.let { certSources += it }
                    }
                }
            }
            parser.next()
        }
        assertTrue("base-config must exist in network_security_config.xml", foundBaseConfig)
        assertEquals("false", cleartextValue)
        assertEquals(listOf("system"), certSources)

        val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)
        val flagUsesCleartext = android.content.pm.ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC
        assertFalse(
            "FLAG_USES_CLEARTEXT_TRAFFIC must be disabled",
            (appInfo.flags and flagUsesCleartext) != 0
        )

        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS
        )
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        listOf(
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.MANAGE_EXTERNAL_STORAGE"
        ).forEach { forbidden ->
            assertFalse("Broad storage permission must not be requested: $forbidden", forbidden in requested)
        }
    }

    @Test
    fun backupRulesExcludeSharedPrefsCacheAndExternalDomains() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf("backup_rules", "data_extraction_rules").forEach { resName ->
            val id = context.resources.getIdentifier(resName, "xml", context.packageName)
            assertTrue("$resName.xml must exist", id != 0)
            val parser = context.resources.getXml(id)
            val includedDomains = mutableListOf<String>()
            while (parser.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "include") {
                    parser.getAttributeValue(null, "domain")?.let { includedDomains += it }
                }
                parser.next()
            }
            assertTrue("$resName must explicitly allowlist database/file only", includedDomains.isNotEmpty())
            assertFalse("$resName must never back up sharedpref", "sharedpref" in includedDomains)
            assertFalse("$resName must never back up cache", "cache" in includedDomains)
            assertFalse("$resName must never back up external", "external" in includedDomains)
            assertTrue(includedDomains.all { it == "database" || it == "file" })
        }
    }

    @Test
    fun privacyPolicyIsVisibleAndOpensCompleteModalInSettings() {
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

        composeTestRule.onNodeWithTag("privacy_policy_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeTestRule.onNodeWithTag("privacy_policy_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Politique de confidentialité").assertIsDisplayed()
        composeTestRule.onNodeWithText("2. Intelligence artificielle (Firebase AI Logic & Cloudflare Workers AI)", substring = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("flux-2-klein-4b", substring = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("6. Sécurité & données techniques", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("8. Suppression & droits", substring = true)
            .performScrollTo()
            .assertIsDisplayed()

        composeTestRule.onNodeWithTag("privacy_policy_close_button").performClick()
        composeTestRule.onNodeWithTag("privacy_policy_dialog").assertDoesNotExist()
    }
}
