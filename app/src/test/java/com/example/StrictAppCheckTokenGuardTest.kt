package com.example

import com.example.core.AppCheckDiagnosticSnapshot
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.data.FIREBASE_APP_CHECK_DUMMY_TOKEN
import com.example.data.FetchedAppCheckToken
import com.example.data.StrictAppCheckTokenGuard
import com.example.data.isSdkErrorTokenPayload
import com.example.data.mapAppCheckProbeFailure
import com.example.data.mapFirebaseAiException
import com.example.data.validateAppCheckTokenValue
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrictAppCheckTokenGuardTest {

    private val releaseSnap = AppCheckDiagnosticSnapshot(
        providerName = "reCAPTCHA Enterprise",
        isDebugBuild = false,
        debugTokenFromIntent = false,
        recaptchaKeyPresent = true,
        initialized = true,
        firebaseProjectId = "gen-lang-client-0373461867",
        firebaseAppId = "1:37163148679:android:a07182ccbdf8f08fbbdf22",
        recaptchaKeyLength = 40,
        recaptchaKeySha256Prefix = "dfafc1459574"
    )

    @Test
    fun validateAppCheckTokenValueRejectsDummyErrorAndInvalidTokens() {
        val now = 1_700_000_000_000L
        val future = now + 3_600_000L

        assertTrue(validateAppCheckTokenValue(null, future, now).isFailure)
        assertTrue(validateAppCheckTokenValue("   ", future, now).isFailure)
        assertTrue(validateAppCheckTokenValue("abc def", future, now).isFailure)

        assertTrue(isSdkErrorTokenPayload(FIREBASE_APP_CHECK_DUMMY_TOKEN))
        val dummyRes = validateAppCheckTokenValue(FIREBASE_APP_CHECK_DUMMY_TOKEN, future, now)
        assertTrue("Dummy UNKNOWN_ERROR token must be rejected", dummyRes.isFailure)
        assertTrue(dummyRes.exceptionOrNull()?.message.orEmpty().contains("UNKNOWN_ERROR"))

        // Arbitrary base64 JSON error token: {"error":"CUSTOM_ERR"}
        val customErrorToken = "eyJlcnJvciI6IkNVU1RPTV9FUlIifQ=="
        assertTrue(isSdkErrorTokenPayload(customErrorToken))
        assertTrue(validateAppCheckTokenValue(customErrorToken, future, now).isFailure)

        // Already expired token
        val expiredRes = validateAppCheckTokenValue("aaa.bbb.ccc", now - 1_000L, now)
        assertTrue(expiredRes.isFailure)
        assertTrue(expiredRes.exceptionOrNull()?.message.orEmpty().contains("expiré"))

        // Valid 3-segment JWT-like token passes
        assertFalse(isSdkErrorTokenPayload("header.payload.signature"))
        assertTrue(validateAppCheckTokenValue("header.payload.signature", future, now).isSuccess)
    }

    @Test
    fun guardBlocksDummyTokenAndNeverLeaksTokenValue() = runTest {
        var calls = 0
        val res = StrictAppCheckTokenGuard.verifyLimitedUseToken(
            snapshotProvider = { releaseSnap },
            nowMsProvider = { 1_700_000_000_000L },
            tokenFetcher = {
                calls++
                FetchedAppCheckToken(
                    token = FIREBASE_APP_CHECK_DUMMY_TOKEN,
                    expireTimeMillis = 1_700_000_600_000L
                )
            }
        )
        assertEquals(1, calls)
        assertTrue("Dummy token must fail guard", res.isFailure)
        val mapped = mapAppCheckProbeFailure(
            res.exceptionOrNull()!!,
            releaseSnap,
            modelName = GeminiDirectDefaults.PRIMARY_MODEL
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, mapped.code)
        assertEquals(GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL, mapped.endpoint)
        assertTrue(mapped.message.contains("UNKNOWN_ERROR"))
        assertFalse(mapped.message.contains(FIREBASE_APP_CHECK_DUMMY_TOKEN))
    }

    @Test
    fun guardBlocks403AttestationFailureWithReleaseMetadata() = runTest {
        val res = StrictAppCheckTokenGuard.verifyLimitedUseToken(
            snapshotProvider = { releaseSnap },
            tokenFetcher = {
                throw IllegalStateException("Error returned from API. code: 403 body: App attestation failed.")
            }
        )
        assertTrue(res.isFailure)
        val mapped = mapAppCheckProbeFailure(
            res.exceptionOrNull()!!,
            releaseSnap,
            modelName = GeminiDirectDefaults.PRIMARY_MODEL
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, mapped.code)
        assertEquals(403, mapped.httpStatus)
        assertEquals(GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL, mapped.endpoint)
        assertTrue(mapped.message.contains("reCAPTCHA Enterprise"))
        assertTrue(mapped.message.contains("dfafc1459574"))
    }

    @Test
    fun guardBlocksInnerTimeoutAsTimeoutCancellationException() = runTest {
        val res = StrictAppCheckTokenGuard.verifyLimitedUseToken(
            snapshotProvider = { releaseSnap },
            timeoutMs = 50L,
            tokenFetcher = {
                delay(500L)
                FetchedAppCheckToken("h.p.s", System.currentTimeMillis() + 60_000L)
            }
        )
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is TimeoutCancellationException)
        val mapped = mapAppCheckProbeFailure(
            res.exceptionOrNull()!!,
            releaseSnap,
            modelName = GeminiDirectDefaults.PRIMARY_MODEL
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, mapped.code)
        assertEquals("Client timeout must not fabricate HTTP 504", 0, mapped.httpStatus)
    }

    @Test
    fun guardBlocksUninitializedAppCheckWithoutCallingFetcher() = runTest {
        var called = false
        val uninitSnap = releaseSnap.copy(initialized = false, initError = "recaptcha_site_key vide")
        val res = StrictAppCheckTokenGuard.verifyLimitedUseToken(
            snapshotProvider = { uninitSnap },
            tokenFetcher = {
                called = true
                FetchedAppCheckToken("h.p.s", System.currentTimeMillis() + 60_000L)
            }
        )
        assertFalse(called)
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("recaptcha_site_key vide"))
    }

    @Test
    fun guardAcceptsValidLimitedUseTokenAndNeverExposesValue() = runTest {
        val now = 1_700_000_000_000L
        var calls = 0
        val res = StrictAppCheckTokenGuard.verifyLimitedUseToken(
            snapshotProvider = { releaseSnap },
            nowMsProvider = { now },
            tokenFetcher = {
                calls++
                FetchedAppCheckToken("valid.jwt.token", now + 300_000L)
            }
        )
        assertEquals(1, calls)
        assertTrue(res.isSuccess)
    }

    @Test
    fun mapFirebaseAiExceptionFlagsSdkInvalidTokenWhenReceivedFromVertexEndpoint() {
        val err = mapFirebaseAiException(
            IllegalStateException("HTTP 401 UNAUTHENTICATED: Firebase App Check token is invalid."),
            releaseSnap,
            modelName = GeminiDirectDefaults.PRIMARY_MODEL
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, err.code)
        assertEquals(401, err.httpStatus)
        assertEquals(GeminiDirectDefaults.AI_ENDPOINT_URL, err.endpoint)
        assertTrue(err.message.contains("Vérification du jeton App Check (firebasevertexai.googleapis.com)"))
    }
}
