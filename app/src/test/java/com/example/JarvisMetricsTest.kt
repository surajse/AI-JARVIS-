package com.example

import com.example.core.telemetry.JarvisMetrics
import com.example.voice.AecAudioSpotter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class JarvisMetricsTest {

    private val emitted = mutableListOf<String>()

    @Before
    fun setUp() {
        emitted.clear()
        JarvisMetrics.setSinkForTest { line -> emitted.add(line) }
    }

    @After
    fun tearDown() {
        JarvisMetrics.setSinkForTest(null)
    }

    @Test
    fun elapsedMsClampsNegativeAndHandlesZero() {
        assertEquals(0L, JarvisMetrics.elapsedMs(startMs = 500L, endMs = 420L))
        assertEquals(0L, JarvisMetrics.elapsedMs(startMs = 500L, endMs = 500L))
        assertEquals(145L, JarvisMetrics.elapsedMs(startMs = 1_000L, endMs = 1_145L))
    }

    @Test
    fun sanitizeTokenBlocksWhitespaceInjectionAndBlanks() {
        assertEquals("unknown", JarvisMetrics.sanitizeToken(""))
        assertEquals("unknown", JarvisMetrics.sanitizeToken("   \n\t  "))
        assertEquals("gemini-3.5-flash", JarvisMetrics.sanitizeToken("Gemini-3.5-Flash"))
        val injected = JarvisMetrics.sanitizeToken("secret\nuser_msg=hello world")
        assertFalse(injected.contains('\n'))
        assertFalse(injected.contains(' '))
        assertFalse(injected.contains('='))
        assertTrue(injected.length <= 32)
    }

    @Test
    fun formattersProduceSingleLineKeyValueOutputAndClampNegatives() {
        assertEquals(
            "event=kill_switch kill_switch_ms=0 source=hud_button halted=true",
            JarvisMetrics.formatKillSwitch(-12L, JarvisMetrics.KillSwitchSource.HUD_BUTTON, halted = true)
        )
        assertEquals(
            "event=local_intent local_intent_ms=42 tier=tier_1_instant outcome=done offline=true",
            JarvisMetrics.formatLocalIntent(42L, "TIER_1_INSTANT", JarvisMetrics.LocalIntentOutcome.DONE, offline = true)
        )
        assertEquals(
            "event=cloud_step cloud_step_ms=610 step=2 model=gemini-helium outcome=ok",
            JarvisMetrics.formatCloudStep(610L, 2, "Gemini-Helium", JarvisMetrics.CloudStepOutcome.OK)
        )
        assertEquals(
            "event=safety_event kind=protected_window_blocked tier=blocked_os_security",
            JarvisMetrics.formatSafetyEvent(
                JarvisMetrics.SafetyMetricKind.PROTECTED_WINDOW_BLOCKED,
                "BLOCKED_OS_SECURITY"
            )
        )
    }

    @Test
    fun aecSpotterEmitsKillSwitchWithoutTranscriptAndMutedInCallOnce() {
        var inCall = false
        var nowNanos = 1_000_000_000L
        val spotter = AecAudioSpotter(
            context = null,
            hasMicPermissionProvider = { true },
            isInCallProvider = { inCall },
            aecAvailableProvider = { true },
            clockNanos = {
                val value = nowNanos
                nowNanos += 15_000_000L
                value
            },
            onKillDetected = {}
        )
        spotter.start()

        val triggered = spotter.onTranscriptFragment("stop please")
        assertTrue(triggered)
        assertEquals(1, emitted.size)
        assertTrue(emitted[0].startsWith("event=kill_switch kill_switch_ms="))
        assertTrue(emitted[0].contains("source=voice_transcript halted=true"))
        assertFalse(emitted[0].contains("stop"))
        assertFalse(emitted[0].contains("please"))

        emitted.clear()
        inCall = true
        spotter.refreshStatus()
        spotter.refreshStatus()
        assertEquals(
            listOf("event=safety_event kind=muted_in_call tier=none"),
            emitted
        )
        spotter.release()
    }
}
