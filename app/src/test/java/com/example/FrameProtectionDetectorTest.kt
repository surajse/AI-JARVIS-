package com.example

import android.app.Activity
import android.content.Intent
import com.example.perception.FrameProtectionDetector
import com.example.perception.FrameProtectionResult
import com.example.perception.VisionSessionHolder
import com.example.perception.VisionSessionState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FrameProtectionDetectorTest {

    @Before
    fun setUp() {
        VisionSessionHolder.resetForTest()
    }

    @After
    fun tearDown() {
        VisionSessionHolder.resetForTest()
    }

    @Test
    fun allBlackFrameIsFlaggedAsProtected() {
        val pixels = IntArray(64 * 64) { 0xFF000000.toInt() }
        assertEquals(
            FrameProtectionResult.PROTECTED_BLACK_FRAME,
            FrameProtectionDetector.evaluateLumaGrid(pixels, 64, 64)
        )
    }

    @Test
    fun uniformNearBlackFrameWithinThresholdsIsFlaggedAsProtected() {
        // RGB (10, 10, 10) -> luma = 10.0 <= 12.0, variance = 0.0 <= 4.0
        val pixels = IntArray(64 * 64) { 0xFF0A0A0A.toInt() }
        assertEquals(
            FrameProtectionResult.PROTECTED_BLACK_FRAME,
            FrameProtectionDetector.evaluateLumaGrid(pixels, 64, 64)
        )
    }

    @Test
    fun darkModeUiWithReadableLightTextIsNotFalseFlagged() {
        val width = 64
        val height = 64
        val obsidianBg = 0xFF0B0D12.toInt()
        val crispText = 0xFFF3F4F6.toInt()
        val pixels = IntArray(width * height) { obsidianBg }
        // Paint a compact text band intersecting grid sample points.
        for (y in 20..28) {
            for (x in 12..52) {
                pixels[y * width + x] = crispText
            }
        }
        assertEquals(
            FrameProtectionResult.NORMAL,
            FrameProtectionDetector.evaluateLumaGrid(pixels, width, height)
        )
    }

    @Test
    fun brightColorfulFrameIsNormal() {
        val pixels = IntArray(64 * 64) { idx ->
            if (idx % 2 == 0) 0xFF22D3EE.toInt() else 0xFFF59E0B.toInt()
        }
        assertEquals(
            FrameProtectionResult.NORMAL,
            FrameProtectionDetector.evaluateLumaGrid(pixels, 64, 64)
        )
    }

    @Test
    fun invalidDimensionsOrShortBufferReturnInvalidFrame() {
        assertEquals(
            FrameProtectionResult.INVALID_FRAME,
            FrameProtectionDetector.evaluateLumaGrid(IntArray(0), 0, 10)
        )
        assertEquals(
            FrameProtectionResult.INVALID_FRAME,
            FrameProtectionDetector.evaluateLumaGrid(IntArray(10), 10, 10)
        )
        assertEquals(
            FrameProtectionResult.INVALID_FRAME,
            FrameProtectionDetector.evaluateLumaGrid(IntArray(100), -4, 4)
        )
    }

    @Test
    fun visionSessionHolderEnforcesSingleUseConsentAndDeniedState() {
        assertEquals(VisionSessionState.Idle, VisionSessionHolder.state.value)
        assertFalse(VisionSessionHolder.isActive())

        VisionSessionHolder.markAwaitingConsent()
        assertEquals(VisionSessionState.AwaitingConsent, VisionSessionHolder.state.value)

        val grantIntent = Intent("com.example.TEST_CONSENT")
        VisionSessionHolder.stageSingleUseConsent(Activity.RESULT_OK, grantIntent)
        val firstConsume = VisionSessionHolder.consumePendingConsent()
        assertNotNull(firstConsume)
        assertEquals(Activity.RESULT_OK, firstConsume?.resultCode)
        // Token must be cleared immediately after first consumption.
        assertNull(VisionSessionHolder.consumePendingConsent())

        VisionSessionHolder.stageSingleUseConsent(Activity.RESULT_CANCELED, grantIntent)
        assertEquals(VisionSessionState.Denied, VisionSessionHolder.state.value)
        assertNull(VisionSessionHolder.consumePendingConsent())

        VisionSessionHolder.stageSingleUseConsent(Activity.RESULT_OK, null)
        assertEquals(VisionSessionState.Denied, VisionSessionHolder.state.value)
        assertTrue(VisionSessionHolder.state.value is VisionSessionState.Denied)
    }
}
