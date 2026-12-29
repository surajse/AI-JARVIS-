package com.example.core.state

import com.example.core.model.HaltReason
import com.example.core.model.NormalizedBounds
import com.example.voice.StopSpotterStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HudAccentRole {
    IDLE,
    CYAN_LISTENING,
    AMBER_ACTING,
    CORAL_STOP,
    EMERALD_DONE
}

data class HudRenderSpec(
    val statusText: String,
    val accentRole: HudAccentRole,
    val showStopButton: Boolean,
    val isInteractive: Boolean,
    val focusRingBounds: NormalizedBounds?
)

/**
 * Process-wide single owner for the agent [JarvisStateMachine].
 * Shared by [com.example.ui.JarvisViewModel] and [com.example.ui.hud.JarvisOverlayService]
 * so the in-app UI and cross-app overlay observe identical state with zero duplicated flags.
 */
object JarvisRuntimeHolder {
    val stateMachine: JarvisStateMachine = JarvisStateMachine()
    private val _spotterStatus = MutableStateFlow(StopSpotterStatus())
    val spotterStatus: StateFlow<StopSpotterStatus> = _spotterStatus.asStateFlow()

    fun updateSpotterStatus(status: StopSpotterStatus) {
        _spotterStatus.value = status
    }

    fun requestKillSwitch() {
        stateMachine.halt(HaltReason.UserKillSwitch)
    }

    fun resolveHudSpec(state: JarvisState): HudRenderSpec = when (state) {
        JarvisState.Idle -> HudRenderSpec(
            statusText = "Jarvis · Ready",
            accentRole = HudAccentRole.IDLE,
            showStopButton = false,
            isInteractive = false,
            focusRingBounds = null
        )

        is JarvisState.Listening -> HudRenderSpec(
            statusText = state.partialTranscript.trim().ifEmpty { "Listening…" },
            accentRole = HudAccentRole.CYAN_LISTENING,
            showStopButton = true,
            isInteractive = true,
            focusRingBounds = null
        )

        is JarvisState.Observing -> HudRenderSpec(
            statusText = "Step ${state.step}/${state.totalStepsEstimate} · Observing",
            accentRole = HudAccentRole.AMBER_ACTING,
            showStopButton = false,
            isInteractive = false,
            focusRingBounds = null
        )

        is JarvisState.Executing -> HudRenderSpec(
            statusText = "Step ${state.step}/${state.totalStepsEstimate} · ${state.action.summary}",
            accentRole = HudAccentRole.AMBER_ACTING,
            showStopButton = true,
            isInteractive = true,
            focusRingBounds = state.targetBounds?.takeIf { it.isValid }
        )

        is JarvisState.AwaitingConfirmation -> {
            val prefix = if (state.totalDurationMs > 0L) {
                val secs = ((state.remainingMs + 999L) / 1_000L).coerceAtLeast(0L)
                "${secs}s"
            } else {
                "Confirm"
            }
            HudRenderSpec(
                statusText = "$prefix · ${state.action.summary}",
                accentRole = HudAccentRole.CORAL_STOP,
                showStopButton = true,
                isInteractive = true,
                focusRingBounds = null
            )
        }

        is JarvisState.Halted -> {
            if (state.reason is HaltReason.Completed) {
                HudRenderSpec(
                    statusText = state.reason.summary.ifBlank { "Done" },
                    accentRole = HudAccentRole.EMERALD_DONE,
                    showStopButton = false,
                    isInteractive = false,
                    focusRingBounds = null
                )
            } else {
                HudRenderSpec(
                    statusText = haltSummary(state.reason),
                    accentRole = HudAccentRole.CORAL_STOP,
                    showStopButton = false,
                    isInteractive = false,
                    focusRingBounds = null
                )
            }
        }
    }

    private fun haltSummary(reason: HaltReason): String = when (reason) {
        HaltReason.UserKillSwitch -> "Stopped"
        HaltReason.ActivePhoneCall -> "Paused (in call)"
        HaltReason.FlagSecureBlocked -> "Blocked (secure screen)"
        is HaltReason.BlockedPackage -> "Blocked (${reason.packageName})"
        HaltReason.CircuitBreakerLoop -> "Halted (loop detected)"
        HaltReason.StaleScreenEpoch -> "Halted (screen changed)"
        is HaltReason.NetworkOffline -> "Offline (step ${reason.lastStep})"
        is HaltReason.DailyTokenCapReached -> "Daily cap reached (${reason.limit})"
        HaltReason.AutoSleepTimeout -> "Sleeping"
        is HaltReason.Completed -> reason.summary.ifBlank { "Done" }
        is HaltReason.Error -> reason.userMessage.ifBlank { "Halted" }
    }
}
