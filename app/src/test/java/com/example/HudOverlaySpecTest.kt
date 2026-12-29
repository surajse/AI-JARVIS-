package com.example

import com.example.core.model.ActionBoundaryParser
import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import com.example.core.state.HudAccentRole
import com.example.core.state.JarvisRuntimeHolder
import com.example.core.state.JarvisState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HudOverlaySpecTest {

    @Test
    fun idleAndObservingArePassThroughWithNoFocusRing() {
        val idleSpec = JarvisRuntimeHolder.resolveHudSpec(JarvisState.Idle)
        assertEquals(HudAccentRole.IDLE, idleSpec.accentRole)
        assertFalse(idleSpec.showStopButton)
        assertFalse(idleSpec.isInteractive)
        assertNull(idleSpec.focusRingBounds)

        val observingSpec = JarvisRuntimeHolder.resolveHudSpec(
            JarvisState.Observing(goal = "Open Wi-Fi", step = 2, totalStepsEstimate = 6, screenEpoch = 9L)
        )
        assertEquals(HudAccentRole.AMBER_ACTING, observingSpec.accentRole)
        assertFalse(observingSpec.showStopButton)
        assertFalse(observingSpec.isInteractive)
        assertNull(observingSpec.focusRingBounds)
    }

    @Test
    fun executingExposesFocusRingAndInteractiveStopThenHaltedOrIdleClearsBounds() {
        val bounds = NormalizedBounds(48, 320, 420, 440)
        val tap = JarvisAction.TapNode(nodeId = 1, label = "Wi-Fi", epoch = 10L, bounds = bounds)

        val execSpec = JarvisRuntimeHolder.resolveHudSpec(
            JarvisState.Executing(
                goal = "Turn on Wi-Fi",
                step = 1,
                totalStepsEstimate = 4,
                action = tap,
                targetBounds = bounds
            )
        )
        assertEquals(HudAccentRole.AMBER_ACTING, execSpec.accentRole)
        assertTrue(execSpec.showStopButton)
        assertTrue(execSpec.isInteractive)
        assertEquals(bounds, execSpec.focusRingBounds)

        // Invalid zero-size bounds are suppressed
        val invalidExecSpec = JarvisRuntimeHolder.resolveHudSpec(
            JarvisState.Executing(
                goal = "Broken node",
                step = 1,
                totalStepsEstimate = 4,
                action = tap,
                targetBounds = NormalizedBounds(10, 10, 10, 10)
            )
        )
        assertNull(invalidExecSpec.focusRingBounds)

        // Halted (both aborted and clean completion) clears focus ring and restores pass-through
        val haltedSpec = JarvisRuntimeHolder.resolveHudSpec(
            JarvisState.Halted(reason = HaltReason.UserKillSwitch, lastGoal = "Turn on Wi-Fi")
        )
        assertEquals(HudAccentRole.CORAL_STOP, haltedSpec.accentRole)
        assertFalse(haltedSpec.showStopButton)
        assertFalse(haltedSpec.isInteractive)
        assertNull(haltedSpec.focusRingBounds)

        val doneSpec = JarvisRuntimeHolder.resolveHudSpec(
            JarvisState.Halted(reason = HaltReason.Completed("Wi-Fi enabled"), lastGoal = "Turn on Wi-Fi")
        )
        assertEquals(HudAccentRole.EMERALD_DONE, doneSpec.accentRole)
        assertEquals("Wi-Fi enabled", doneSpec.statusText)
        assertFalse(doneSpec.showStopButton)
        assertFalse(doneSpec.isInteractive)
        assertNull(doneSpec.focusRingBounds)
    }

    @Test
    fun listeningAndConfirmationAreInteractiveWithCoralOrCyanAccentAndStopResetsPending() {
        val listeningSpec = JarvisRuntimeHolder.resolveHudSpec(JarvisState.Listening("Call Mom"))
        assertEquals(HudAccentRole.CYAN_LISTENING, listeningSpec.accentRole)
        assertTrue(listeningSpec.showStopButton)
        assertTrue(listeningSpec.isInteractive)
        assertNull(listeningSpec.focusRingBounds)

        val sm = JarvisRuntimeHolder.stateMachine
        val risky = JarvisAction.TapNode(nodeId = 2, label = "Send ₹100", epoch = 3L)
        sm.awaitConfirmation(
            goal = "Pay tea shop",
            action = risky,
            tier = RiskTier.TIER_2_COUNTDOWN_3S,
            spokenPrompt = "Sending ₹100. Say Stop to cancel.",
            durationMs = 3_000L
        )
        val confirmSpec = JarvisRuntimeHolder.resolveHudSpec(sm.state.value)
        assertEquals(HudAccentRole.CORAL_STOP, confirmSpec.accentRole)
        assertTrue(confirmSpec.showStopButton)
        assertTrue(confirmSpec.isInteractive)
        assertTrue(confirmSpec.statusText.startsWith("3s"))
        assertNull(confirmSpec.focusRingBounds)

        // Interactive overlay STOP triggers shared kill-switch and clears pending confirmation atomically
        JarvisRuntimeHolder.requestKillSwitch()
        val afterStop = sm.state.value
        assertTrue(afterStop is JarvisState.Halted && afterStop.reason == HaltReason.UserKillSwitch)
        assertNull(sm.consumePendingConfirmation())
        val afterStopSpec = JarvisRuntimeHolder.resolveHudSpec(afterStop)
        assertFalse(afterStopSpec.showStopButton)
        assertFalse(afterStopSpec.isInteractive)
        assertNull(afterStopSpec.focusRingBounds)

        sm.returnToIdle()
    }

    @Test
    fun extractReasoningBriefParsesValidJsonAndFallsBackSafely() {
        val json = """{"type":"tap_node","nodeId":1,"label":"OK","reasoningBrief":"Confirming Wi-Fi dialog"}"""
        assertEquals("Confirming Wi-Fi dialog", ActionBoundaryParser.extractReasoningBrief(json))
        assertEquals("Planning next step", ActionBoundaryParser.extractReasoningBrief("{broken json"))
        assertEquals("Planning next step", ActionBoundaryParser.extractReasoningBrief("""{"type":"scroll","direction":"down"}"""))
    }
}
