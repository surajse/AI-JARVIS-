package com.example

import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import com.example.core.state.JarvisState
import com.example.core.state.JarvisStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class JarvisStateMachineTest {

    @Test
    fun stateTransitionsFollowSingleOwnerLifecycle() {
        val sm = JarvisStateMachine()
        assertEquals(JarvisState.Idle, sm.state.value)

        sm.startListening("Hey")
        assertEquals(JarvisState.Listening("Hey"), sm.state.value)

        sm.updateTranscript("Open settings")
        assertEquals(JarvisState.Listening("Open settings"), sm.state.value)

        sm.beginObserving(goal = "Open settings", step = 1, screenEpoch = 4L, totalStepsEstimate = 6)
        assertEquals(JarvisState.Observing("Open settings", 1, 6, 4L), sm.state.value)

        val bounds = NormalizedBounds(10, 20, 110, 80)
        val tap = JarvisAction.TapNode(nodeId = 1, label = "Wi-Fi", epoch = 4L, bounds = bounds)
        sm.beginExecuting(goal = "Open settings", action = tap, step = 1, totalStepsEstimate = 6, targetBounds = bounds)
        assertEquals(JarvisState.Executing("Open settings", 1, 6, tap, bounds), sm.state.value)

        sm.returnToIdle()
        assertEquals(JarvisState.Idle, sm.state.value)
    }

    @Test
    fun midCountdownKillSwitchClearsPendingConfirmationAndFiresHaltHook() {
        val sm = JarvisStateMachine()
        val haltCalls = AtomicInteger(0)
        sm.registerHaltHook { haltCalls.incrementAndGet() }

        val riskyAction = JarvisAction.TapNode(nodeId = 1, label = "Send ₹500", epoch = 2L)
        sm.awaitConfirmation(
            goal = "Pay Rahul",
            action = riskyAction,
            tier = RiskTier.TIER_2_COUNTDOWN_3S,
            spokenPrompt = "Sending ₹500. Say Stop to cancel.",
            durationMs = 3_000L
        )

        sm.tickConfirmation(1_200L)
        val midState = sm.state.value
        assertTrue(midState is JarvisState.AwaitingConfirmation && midState.remainingMs == 1_200L)

        // Clamps below zero without throwing
        sm.tickConfirmation(-50L)
        assertEquals(0L, (sm.state.value as JarvisState.AwaitingConfirmation).remainingMs)

        // Kill-switch halts and clears pending action atomically so a racing consumer gets null
        sm.halt(HaltReason.UserKillSwitch)
        assertEquals(1, haltCalls.get())
        assertTrue(sm.state.value is JarvisState.Halted)
        assertEquals(HaltReason.UserKillSwitch, (sm.state.value as JarvisState.Halted).reason)
        assertNull(sm.consumePendingConfirmation())
    }

    @Test
    fun consumePendingConfirmationReturnsActionOnceAndClearsSlot() {
        val sm = JarvisStateMachine()
        val action = JarvisAction.TapNode(nodeId = 3, label = "Delete All", epoch = 5L)
        sm.awaitConfirmation(
            goal = "Clear items",
            action = action,
            tier = RiskTier.TIER_3_EXPLICIT_CONFIRM,
            spokenPrompt = "Say Confirm to delete all.",
            durationMs = 0L
        )

        val first = sm.consumePendingConfirmation()
        val second = sm.consumePendingConfirmation()
        assertEquals(action, first?.action)
        assertNull(second)
    }

    @Test
    fun observingStatusNoteUpdatesAndClearsOnNextStep() {
        val sm = JarvisStateMachine()
        sm.updateObservingStatus("Ignored while idle")
        assertEquals(JarvisState.Idle, sm.state.value)

        sm.beginObserving(goal = "Open YouTube", step = 1, screenEpoch = 1L)
        assertNull((sm.state.value as JarvisState.Observing).statusNote)

        sm.updateObservingStatus("Switching to fast backup…")
        val updated = sm.state.value as JarvisState.Observing
        assertEquals("Switching to fast backup…", updated.statusNote)
        assertEquals("Open YouTube", updated.goal)
        assertEquals(1, updated.step)

        sm.beginObserving(goal = "Open YouTube", step = 2, screenEpoch = 2L)
        assertNull((sm.state.value as JarvisState.Observing).statusNote)
    }
}
