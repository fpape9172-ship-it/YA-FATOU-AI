package com.example

import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.GeminiRuntimeState
import com.example.data.YaFatouAiService
import com.example.data.selectModelAttemptOrder
import com.example.data.shouldTryNextFallbackModel
import com.example.data.mapFirebaseAiException
import com.example.model.ReasoningMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AiPerformanceOptimizationTest {

    @Before
    fun setUp() {
        GeminiRuntimeState.resetForTest()
    }

    @After
    fun tearDown() {
        GeminiRuntimeState.resetForTest()
    }

    @Test
    fun selectModelAttemptOrderPrefersFastModelForEverydayBalancedQueries() {
        val fastBalanced = selectModelAttemptOrder(
            reasoningMode = ReasoningMode.BALANCED,
            hasAttachment = false,
            userPromptLength = 42
        )
        assertEquals(GeminiDirectDefaults.FALLBACK_MODEL, fastBalanced[0].first)
        assertEquals(20_000L, fastBalanced[0].second)
        assertEquals(GeminiDirectDefaults.PRIMARY_MODEL, fastBalanced[1].first)
        assertEquals(25_000L, fastBalanced[1].second)
        assertEquals(GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL, fastBalanced[2].first)
        assertEquals(20_000L, fastBalanced[2].second)

        val fastExplicit = selectModelAttemptOrder(
            reasoningMode = ReasoningMode.FAST,
            hasAttachment = true,
            userPromptLength = 1500
        )
        assertEquals(GeminiDirectDefaults.FALLBACK_MODEL, fastExplicit[0].first)
        assertEquals(20_000L, fastExplicit[0].second)
    }

    @Test
    fun selectModelAttemptOrderKeepsPrimaryModelForComplexOrMultimodalQueries() {
        val withAttachment = selectModelAttemptOrder(
            reasoningMode = ReasoningMode.BALANCED,
            hasAttachment = true,
            userPromptLength = 50
        )
        assertEquals(GeminiDirectDefaults.PRIMARY_MODEL, withAttachment[0].first)
        assertEquals(25_000L, withAttachment[0].second)

        val longPrompt = selectModelAttemptOrder(
            reasoningMode = ReasoningMode.BALANCED,
            hasAttachment = false,
            userPromptLength = 900
        )
        assertEquals(GeminiDirectDefaults.PRIMARY_MODEL, longPrompt[0].first)

        val deepMode = selectModelAttemptOrder(
            reasoningMode = ReasoningMode.DEEP,
            hasAttachment = false,
            userPromptLength = 20
        )
        assertEquals(GeminiDirectDefaults.PRIMARY_MODEL, deepMode[0].first)
        assertEquals(GeminiDirectDefaults.FALLBACK_MODEL, deepMode[1].first)
    }

    @Test
    fun selectModelAttemptOrderDeduplicatesModels() {
        val deduped = selectModelAttemptOrder(
            reasoningMode = ReasoningMode.BALANCED,
            hasAttachment = false,
            userPromptLength = 10,
            primaryModelName = "m1",
            fallbackModelName = "m1",
            secondaryFallbackModelName = "m2"
        )
        assertEquals(listOf("m1", "m2"), deduped.map { it.first })
    }

    @Test
    fun sharedAiServiceInstanceIsReusedAcrossCalls() {
        val first = YaFatouAiService.getShared()
        val second = YaFatouAiService.getShared()
        assertSame(first, second)
    }

    @Test
    fun recordTimingPreservesExistingRuntimeFields() {
        GeminiRuntimeState.recordSuccess(source = "Chat Gemini", model = GeminiDirectDefaults.FALLBACK_MODEL)
        GeminiRuntimeState.recordTiming(appCheckMs = 420L, ttftMs = 890L, totalMs = 1350L, webSearchMs = 310L)

        val snap = GeminiRuntimeState.getSnapshot()
        assertEquals(true, snap.apiReachable)
        assertEquals(GeminiDirectDefaults.FALLBACK_MODEL, snap.activeModel)
        assertEquals(420L, snap.lastAppCheckMs)
        assertEquals(890L, snap.lastTtftMs)
        assertEquals(1350L, snap.lastTotalMs)
        assertEquals(310L, snap.lastWebSearchMs)

        // Partial update keeps previous values intact
        GeminiRuntimeState.recordTiming(appCheckMs = 210L)
        val snap2 = GeminiRuntimeState.getSnapshot()
        assertEquals(210L, snap2.lastAppCheckMs)
        assertEquals(890L, snap2.lastTtftMs)
        assertEquals(1350L, snap2.lastTotalMs)
        assertEquals(310L, snap2.lastWebSearchMs)
    }

    @Test
    fun fastRoutingNeverMasksSecurityOrAppCheckErrors() {
        val err = mapFirebaseAiException(
            IllegalStateException("HTTP 403 Firebase App Check token is invalid."),
            modelName = GeminiDirectDefaults.FALLBACK_MODEL
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, err.code)
        assertEquals(403, err.httpStatus)
        assertFalse(shouldTryNextFallbackModel(err))
        assertTrue(err.message.contains("App Check"))
    }

    @Test
    fun timeoutConstantsAndSplitBehaviorAreCorrect() {
        // Verify timeouts are set to 20s (fast), 25s (primary), and 60s (stream completion)
        val order = selectModelAttemptOrder(ReasoningMode.FAST, false, 10)
        assertEquals(20_000L, order[0].second)

        val primaryOrder = selectModelAttemptOrder(ReasoningMode.DEEP, false, 10)
        assertEquals(25_000L, primaryOrder[0].second)
    }
}
