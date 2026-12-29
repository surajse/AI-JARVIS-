package com.example.brain

import android.util.Log
import com.example.core.model.ActionBoundaryParser
import com.example.core.model.GroundingResult
import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import com.example.core.safety.ActionSafetyGate
import com.example.core.state.JarvisStateMachine
import com.example.core.telemetry.JarvisMetrics
import com.example.core.verifier.UiDiffCircuitBreaker
import com.example.core.verifier.VerificationOutcome
import com.example.data.JarvisSettings
import com.example.perception.AccessibilityTreePruner
import com.example.perception.ExecutionOutcome
import com.example.perception.JarvisAccessibilityService
import com.example.perception.UiNodeSnapshot
import com.example.perception.VisionFallbackPolicy
import com.example.perception.VisionTriggerReason
import com.example.perception.WindowProtectionSignal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val TAG = "CloudTaskRunner"
private const val MAX_CLOUD_STEPS = 6
private const val STEP_SETTLE_MS = 350L

data class CloudLoopCallbacks(
    val packageName: String,
    val settings: () -> JarvisSettings,
    val blockedPackages: () -> Set<String>,
    val simulateFlagSecure: () -> Boolean,
    val sandboxSnapshot: () -> UiNodeSnapshot,
    val recordTokenUsage: (Int) -> Unit,
    val logResult: (goal: String, appLabel: String, outcome: String, tier: RiskTier, routeLayer: String, startMs: Long, epoch: Long, detail: String) -> Unit,
    val onNonInstantAction: (
        goal: String,
        action: JarvisAction,
        tier: RiskTier,
        spokenPrompt: String,
        routeLayer: String,
        startMs: Long,
        epoch: Long,
        targetBounds: NormalizedBounds?
    ) -> Unit,
    val onExecuteInstantStep: suspend (
        goal: String,
        action: JarvisAction,
        tier: RiskTier,
        routeLayer: String,
        startMs: Long,
        epoch: Long,
        step: Int,
        totalSteps: Int,
        targetBounds: NormalizedBounds?,
        finishGoal: Boolean
    ) -> ExecutionOutcome,
    val findCachedIconLabel: suspend (cacheKey: String) -> String? = { null },
    val isVisionFrameAvailable: () -> Boolean = { false },
    val resolveAppVersionCode: (packageName: String) -> Long = { 0L }
)

/**
 * Runs the bounded multi-step cloud planning loop with monotonic screen-epoch checks,
 * UI-diff loop protection, DOM bounding-box grounding, and deterministic safety gating.
 */
class CloudTaskRunner(
    private val llmProvider: LlmProvider,
    private val stateMachine: JarvisStateMachine,
    private val circuitBreaker: UiDiffCircuitBreaker,
    private val scratchpad: SessionScratchpad,
    private val clockMillis: () -> Long = { JarvisMetrics.monotonicNowMs() }
) {
    suspend fun run(
        goal: String,
        isSandboxContext: Boolean,
        startMs: Long,
        initialEpoch: Long,
        callbacks: CloudLoopCallbacks
    ) {
        try {
            for (step in 1..MAX_CLOUD_STEPS) {
                val currentSettings = callbacks.settings()
                if (currentSettings.tokensUsedToday >= currentSettings.dailyTokenCap) {
                    JarvisMetrics.recordCloudStep(step, "budget_guard", JarvisMetrics.CloudStepOutcome.CAP, startMs, clockMillis())
                    stateMachine.halt(HaltReason.DailyTokenCapReached(currentSettings.dailyTokenCap), lastGoal = goal)
                    callbacks.logResult(goal, "System", "Cap Reached", RiskTier.TIER_1_INSTANT, "Budget Guard", startMs, initialEpoch, "")
                    return
                }

                val a11yService = JarvisAccessibilityService.instance
                val tree = if (a11yService != null) {
                    a11yService.capturePrunedTree()
                } else {
                    val syntheticEpoch = if (step == 1) initialEpoch else circuitBreaker.advanceEpoch()
                    AccessibilityTreePruner.prune(
                        packageName = callbacks.packageName,
                        root = callbacks.sandboxSnapshot(),
                        epoch = syntheticEpoch
                    )
                }
                val stepEpoch = tree.epoch
                stateMachine.beginObserving(
                    goal = goal,
                    step = step,
                    screenEpoch = stepEpoch,
                    totalStepsEstimate = MAX_CLOUD_STEPS
                )

                if (tree.protectionSignal != WindowProtectionSignal.NORMAL) {
                    val detail = when (tree.protectionSignal) {
                        WindowProtectionSignal.PROTECTED_PASSWORD_FIELD -> "Password or credential field active"
                        WindowProtectionSignal.EMPTY_OR_SECURE_WINDOW -> "Empty or FLAG_SECURE window"
                        WindowProtectionSignal.NORMAL -> ""
                    }
                    JarvisMetrics.recordSafetyEvent(JarvisMetrics.SafetyMetricKind.PROTECTED_WINDOW_BLOCKED, RiskTier.BLOCKED_OS_SECURITY.name)
                    JarvisMetrics.recordCloudStep(step, "window_guard", JarvisMetrics.CloudStepOutcome.PROTECTED, startMs, clockMillis())
                    stateMachine.halt(HaltReason.FlagSecureBlocked, lastGoal = goal)
                    callbacks.logResult(
                        goal,
                        "Protected Screen",
                        "Halted",
                        RiskTier.BLOCKED_OS_SECURITY,
                        "Window Guard",
                        startMs,
                        stepEpoch,
                        detail
                    )
                    return
                }

                if (circuitBreaker.recordSnapshotAndCheckLoop(tree.serializedText) == VerificationOutcome.StalledLoopDetected) {
                    JarvisMetrics.recordCloudStep(step, "ui_diff_guard", JarvisMetrics.CloudStepOutcome.LOOP, startMs, clockMillis())
                    stateMachine.halt(HaltReason.CircuitBreakerLoop, lastGoal = goal)
                    callbacks.logResult(goal, "Circuit Breaker", "Halted Loop", RiskTier.TIER_1_INSTANT, "UI Diff Guard", startMs, stepEpoch, "")
                    return
                }

                val isQuestion = step == 1 && (
                    goal.endsWith("?") ||
                        goal.lowercase().startsWith("what") ||
                        goal.lowercase().startsWith("explain") ||
                        goal.lowercase().startsWith("read")
                    )

                val unlabeledIcons = VisionFallbackPolicy.findUnlabeledClickableIcons(tree)
                val appVersionCode = if (unlabeledIcons.isNotEmpty()) callbacks.resolveAppVersionCode(tree.packageName) else 0L
                val hasUnlabeledIconCacheMiss = unlabeledIcons.any { icon ->
                    val cacheKey = VisionFallbackPolicy.iconCacheKey(tree.packageName, icon.viewId, appVersionCode)
                    callbacks.findCachedIconLabel(cacheKey).isNullOrBlank()
                }
                val visionTrigger = VisionFallbackPolicy.evaluate(
                    tree = tree,
                    isVisualQuestion = isQuestion,
                    hasUnlabeledIconCacheMiss = hasUnlabeledIconCacheMiss
                )
                if (visionTrigger != VisionTriggerReason.NONE &&
                    visionTrigger != VisionTriggerReason.BLOCKED_PROTECTED_WINDOW &&
                    !callbacks.isVisionFrameAvailable()
                ) {
                    JarvisMetrics.recordCloudStep(step, "vision_policy", JarvisMetrics.CloudStepOutcome.VISION_DOM_ONLY, startMs, clockMillis())
                    callbacks.logResult(
                        goal,
                        "Vision Gate",
                        "DOM Only",
                        RiskTier.TIER_1_INSTANT,
                        "Vision Policy",
                        startMs,
                        stepEpoch,
                        "Vision fallback requested ($visionTrigger); MediaProjection inactive — using Accessibility DOM only."
                    )
                }

                val stepStartMs = clockMillis()
                val result = if (isQuestion) {
                    llmProvider.answerScreenQuestion(goal, tree)
                } else {
                    llmProvider.planNextAction(goal, tree, scratchpad.snapshot())
                }
                val llmDoneMs = clockMillis()

                val epochStillFresh = if (a11yService != null) {
                    JarvisAccessibilityService.screenEpoch.value == stepEpoch
                } else {
                    circuitBreaker.isEpochFresh(stepEpoch)
                }
                if (!epochStillFresh) {
                    JarvisMetrics.recordCloudStep(step, "epoch_guard", JarvisMetrics.CloudStepOutcome.STALE, stepStartMs, llmDoneMs)
                    stateMachine.halt(HaltReason.StaleScreenEpoch, lastGoal = goal)
                    callbacks.logResult(goal, "Epoch Guard", "Stale Discarded", RiskTier.TIER_1_INSTANT, "Linearizability", startMs, stepEpoch, "")
                    return
                }

                when (result) {
                    is LlmResult.Failure -> {
                        JarvisMetrics.recordCloudStep(step, "gemini_ai_logic", JarvisMetrics.CloudStepOutcome.FAILED, stepStartMs, llmDoneMs)
                        stateMachine.halt(
                            HaltReason.Error(result.userMessage, result.technicalDetail),
                            lastGoal = goal
                        )
                        callbacks.logResult(
                            goal,
                            "AI Planner",
                            "Failed",
                            RiskTier.TIER_1_INSTANT,
                            "Layer 2 (Gemini AI Logic)",
                            startMs,
                            stepEpoch,
                            result.technicalDetail
                        )
                        return
                    }

                    is LlmResult.Success -> {
                        callbacks.recordTokenUsage(result.response.estimatedTokens)
                        val groundedResult = ActionBoundaryParser.groundToTree(result.response.action, tree)
                        if (groundedResult is GroundingResult.Rejected) {
                            JarvisMetrics.recordCloudStep(step, result.response.modelUsed, JarvisMetrics.CloudStepOutcome.REJECTED, stepStartMs, llmDoneMs)
                            stateMachine.halt(groundedResult.reason, lastGoal = goal)
                            callbacks.logResult(
                                goal,
                                "Grounding Guard",
                                "Rejected",
                                RiskTier.TIER_1_INSTANT,
                                "Layer 2 (${result.response.modelUsed})",
                                startMs,
                                stepEpoch,
                                groundedResult.detail
                            )
                            return
                        }
                        val grounded = groundedResult as GroundingResult.Grounded
                        val flagSecure = (isSandboxContext && callbacks.simulateFlagSecure()) ||
                            tree.protectionSignal != WindowProtectionSignal.NORMAL
                        val verdict = ActionSafetyGate.classify(
                            action = grounded.action,
                            currentPackage = tree.packageName,
                            nodeText = grounded.nodeText,
                            isFlagSecure = flagSecure,
                            safeModeEnabled = currentSettings.safeModeEnabled,
                            blockedPackages = callbacks.blockedPackages()
                        )
                        val routeLayer = "Layer 2 (${result.response.modelUsed})"

                        if (verdict.tier != RiskTier.TIER_1_INSTANT) {
                            JarvisMetrics.recordCloudStep(step, result.response.modelUsed, JarvisMetrics.CloudStepOutcome.NON_INSTANT, stepStartMs, llmDoneMs)
                            callbacks.onNonInstantAction(
                                goal,
                                grounded.action,
                                verdict.tier,
                                verdict.spokenPrompt,
                                routeLayer,
                                startMs,
                                stepEpoch,
                                grounded.targetBounds
                            )
                            return
                        }
                        JarvisMetrics.recordCloudStep(step, result.response.modelUsed, JarvisMetrics.CloudStepOutcome.OK, stepStartMs, llmDoneMs)

                        val finish = (grounded.action is JarvisAction.Speak && grounded.action.endSession) ||
                            step == MAX_CLOUD_STEPS
                        val outcome = callbacks.onExecuteInstantStep(
                            goal,
                            grounded.action,
                            verdict.tier,
                            routeLayer,
                            startMs,
                            stepEpoch,
                            step,
                            MAX_CLOUD_STEPS,
                            grounded.targetBounds,
                            finish
                        )
                        if (outcome is ExecutionOutcome.Failed) return
                        if (finish) return
                        scratchpad.put("step_$step", (outcome as ExecutionOutcome.Succeeded).message)
                        delay(STEP_SETTLE_MS)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Cloud planning error", e)
            stateMachine.halt(HaltReason.Error(e.localizedMessage ?: "Planning error."), lastGoal = goal)
        }
    }
}
