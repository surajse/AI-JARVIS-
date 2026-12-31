package com.example.core.state

import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicReference

/**
 * Single-owner reactive state machine for AI Jarvis Harness.
 * Enforces strict transitions and immediate cancellation via the halt trigger.
 */
class JarvisStateMachine {
    private val _state = MutableStateFlow<JarvisState>(JarvisState.Idle)
    val state: StateFlow<JarvisState> = _state.asStateFlow()

    private val onHaltCallback = AtomicReference<(() -> Unit)?>(null)
    private val pendingConfirmation = AtomicReference<JarvisState.AwaitingConfirmation?>(null)

    fun registerHaltHook(hook: () -> Unit) {
        onHaltCallback.set(hook)
    }

    fun startListening(initialTranscript: String = "") {
        pendingConfirmation.set(null)
        _state.value = JarvisState.Listening(partialTranscript = initialTranscript)
    }

    fun updateTranscript(transcript: String) {
        _state.update { current ->
            if (current is JarvisState.Listening) {
                current.copy(partialTranscript = transcript)
            } else {
                JarvisState.Listening(partialTranscript = transcript)
            }
        }
    }

    fun beginObserving(goal: String, step: Int, screenEpoch: Long, totalStepsEstimate: Int = 4) {
        pendingConfirmation.set(null)
        _state.value = JarvisState.Observing(
            goal = goal,
            step = step,
            totalStepsEstimate = totalStepsEstimate,
            screenEpoch = screenEpoch
        )
    }

    fun updateObservingStatus(statusNote: String?) {
        _state.update { current ->
            if (current is JarvisState.Observing) {
                current.copy(statusNote = statusNote)
            } else {
                current
            }
        }
    }

    fun beginExecuting(
        goal: String,
        action: JarvisAction,
        step: Int = 1,
        totalStepsEstimate: Int = 1,
        targetBounds: NormalizedBounds? = null
    ) {
        pendingConfirmation.set(null)
        _state.value = JarvisState.Executing(
            goal = goal,
            step = step,
            totalStepsEstimate = totalStepsEstimate,
            action = action,
            targetBounds = targetBounds
        )
    }

    fun awaitConfirmation(
        goal: String,
        action: JarvisAction,
        tier: RiskTier,
        spokenPrompt: String,
        durationMs: Long
    ) {
        val next = JarvisState.AwaitingConfirmation(
            goal = goal,
            action = action,
            tier = tier,
            spokenPrompt = spokenPrompt,
            remainingMs = durationMs,
            totalDurationMs = durationMs
        )
        pendingConfirmation.set(next)
        _state.value = next
    }

    fun tickConfirmation(remainingMs: Long) {
        _state.update { current ->
            if (current is JarvisState.AwaitingConfirmation) {
                val updated = current.copy(remainingMs = remainingMs.coerceAtLeast(0L))
                pendingConfirmation.set(updated)
                updated
            } else {
                current
            }
        }
    }

    fun consumePendingConfirmation(): JarvisState.AwaitingConfirmation? {
        return pendingConfirmation.getAndSet(null)
    }

    fun halt(
        reason: HaltReason,
        lastGoal: String = currentGoal()
    ) {
        pendingConfirmation.set(null)
        _state.value = JarvisState.Halted(
            reason = reason,
            lastGoal = lastGoal
        )
        onHaltCallback.get()?.invoke()
    }

    fun returnToIdle() {
        pendingConfirmation.set(null)
        _state.value = JarvisState.Idle
    }

    private fun currentGoal(): String = when (val s = _state.value) {
        is JarvisState.Idle -> ""
        is JarvisState.Listening -> s.partialTranscript
        is JarvisState.Observing -> s.goal
        is JarvisState.Executing -> s.goal
        is JarvisState.AwaitingConfirmation -> s.goal
        is JarvisState.Halted -> s.lastGoal
    }
}
