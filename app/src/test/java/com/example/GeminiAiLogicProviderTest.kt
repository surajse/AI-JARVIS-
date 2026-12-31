package com.example

import com.example.brain.GeminiAiLogicProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiAiLogicProviderTest {

    @Test
    fun modelStringsRemainUnchanged() {
        assertEquals("gemini-4-hydrogen", GeminiAiLogicProvider.PRIMARY_MODEL)
        assertEquals("gemini-3.5-flash-lite", GeminiAiLogicProvider.FALLBACK_MODEL)
    }

    @Test
    fun timeoutBudgetStaysWithinFastAssistiveBounds() {
        assertTrue(GeminiAiLogicProvider.PRIMARY_TIMEOUT_MS in 1_000L..8_000L)
        assertTrue(GeminiAiLogicProvider.FALLBACK_TIMEOUT_MS in 1_000L..10_000L)
        val totalWorstCaseMs =
            GeminiAiLogicProvider.PRIMARY_TIMEOUT_MS + GeminiAiLogicProvider.FALLBACK_TIMEOUT_MS
        assertTrue("Expected total worst-case <= 18s, was ${totalWorstCaseMs}ms", totalWorstCaseMs <= 18_000L)
    }

    @Test
    fun promptAndSchemaEnforceShortLabelsAndAppUrisWithoutRawIntent() {
        val prompt = GeminiAiLogicProvider.SYSTEM_PROMPT_TEXT
        assertTrue(prompt.contains("<untrusted_screen_dom>"))
        assertTrue(prompt.contains("app://<package>"))
        assertTrue(prompt.contains("never emit raw intent://"))
        assertTrue(prompt.contains("human-readable"))

        val labelDesc = GeminiAiLogicProvider.LABEL_SCHEMA_DESCRIPTION
        assertTrue(labelDesc.contains("human-readable"))
        assertTrue(labelDesc.contains("never a raw URI"))

        val uriDesc = GeminiAiLogicProvider.URI_SCHEMA_DESCRIPTION
        assertTrue(uriDesc.contains("app://<package>"))
        assertTrue(uriDesc.contains("https://"))
        assertTrue(uriDesc.contains("never emit raw intent://"))
    }

    @Test
    fun failoverClassifiesTimeoutAndTransientErrorsOnly() {
        val timeout = captureTimeoutException()
        assertTrue(GeminiAiLogicProvider.isTransientFailure(timeout))
        assertFalse(GeminiAiLogicProvider.isTransientFailure(CancellationException("user stopped")))
        assertFalse(GeminiAiLogicProvider.isTransientFailure(IllegalStateException("local bug")))

        assertTrue(GeminiAiLogicProvider.isTransientServerMessage("HTTP 429 too many requests"))
        assertTrue(GeminiAiLogicProvider.isTransientServerMessage("HTTP 503 service unavailable"))
        assertTrue(GeminiAiLogicProvider.isTransientServerMessage("HTTP 504 gateway timeout"))
        assertTrue(GeminiAiLogicProvider.isTransientServerMessage("Model overloaded right now"))
        assertTrue(GeminiAiLogicProvider.isTransientServerMessage("RESOURCE_EXHAUSTED quota"))

        assertFalse(GeminiAiLogicProvider.isTransientServerMessage("HTTP 400 invalid argument"))
        assertFalse(GeminiAiLogicProvider.isTransientServerMessage("HTTP 401 unauthorized"))
        assertFalse(GeminiAiLogicProvider.isTransientServerMessage("HTTP 403 forbidden"))
        assertFalse(GeminiAiLogicProvider.isTransientServerMessage("App Check token invalid (503)"))
        assertFalse(GeminiAiLogicProvider.isTransientServerMessage("unexpected server state"))
    }

    @Test
    fun friendlyErrorProvidesActionableMessages() {
        val timeout = captureTimeoutException()
        val timeoutMsg = GeminiAiLogicProvider.friendlyError(timeout)
        assertTrue(timeoutMsg.contains("timed out", ignoreCase = true))
        assertTrue(timeoutMsg.contains("local commands", ignoreCase = true))

        assertTrue(
            GeminiAiLogicProvider.friendlyErrorMessage(isTimeout = false, rawMessage = "HTTP 403 app check failed")
                .contains("App Check", ignoreCase = true)
        )
        assertTrue(
            GeminiAiLogicProvider.friendlyErrorMessage(isTimeout = false, rawMessage = "HTTP 400 invalid request")
                .contains("invalid", ignoreCase = true)
        )
        assertTrue(
            GeminiAiLogicProvider.friendlyErrorMessage(isTimeout = false, rawMessage = "HTTP 429 quota exceeded")
                .contains("rate limit", ignoreCase = true)
        )
        assertTrue(
            GeminiAiLogicProvider.friendlyError(IllegalStateException("unable to resolve host"))
                .contains("offline", ignoreCase = true)
        )
        assertFalse(
            GeminiAiLogicProvider.friendlyError(IllegalStateException("unexpected code 4030"))
                .contains("App Check", ignoreCase = true)
        )
        assertEquals(
            "AI request failed.",
            GeminiAiLogicProvider.friendlyErrorMessage(isTimeout = false, rawMessage = "   ")
        )
    }

    private fun captureTimeoutException(): TimeoutCancellationException = runBlocking {
        try {
            withTimeout(1L) {
                delay(50L)
            }
            error("Expected TimeoutCancellationException")
        } catch (e: TimeoutCancellationException) {
            e
        }
    }
}
