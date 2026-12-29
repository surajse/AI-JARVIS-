package com.example.core.state

import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier

sealed interface JarvisState {
    data object Idle : JarvisState

    data class Listening(
        val partialTranscript: String = ""
    ) : JarvisState

    data class Observing(
        val goal: String,
        val step: Int,
        val totalStepsEstimate: Int = 4,
        val screenEpoch: Long
    ) : JarvisState

    data class Executing(
        val goal: String,
        val step: Int,
        val totalStepsEstimate: Int = 4,
        val action: JarvisAction,
        val targetBounds: NormalizedBounds? = null
    ) : JarvisState

    data class AwaitingConfirmation(
        val goal: String,
        val action: JarvisAction,
        val tier: RiskTier,
        val spokenPrompt: String,
        val remainingMs: Long,
        val totalDurationMs: Long
    ) : JarvisState

    data class Halted(
        val reason: HaltReason,
        val lastGoal: String = "",
        val completedCleanly: Boolean = false
    ) : JarvisState
}
