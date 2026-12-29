package com.example

import com.example.brain.CloudLoopCallbacks
import com.example.brain.CloudTaskRunner
import com.example.brain.LlmPlanResponse
import com.example.brain.LlmProvider
import com.example.brain.LlmResult
import com.example.brain.SessionScratchpad
import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import com.example.core.state.JarvisState
import com.example.core.state.JarvisStateMachine
import com.example.core.verifier.UiDiffCircuitBreaker
import com.example.data.JarvisSettings
import com.example.perception.ExecutionOutcome
import com.example.perception.PrunedUiTree
import com.example.perception.UiNodeSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeLlmProvider(
    private val planner: (goal: String, tree: PrunedUiTree, callIndex: Int) -> LlmResult
) : LlmProvider {
    override val providerName: String = "FakeTestProvider"
    var callCount: Int = 0
        private set

    override suspend fun planNextAction(
        goal: String,
        uiTree: PrunedUiTree,
        scratchpadContext: Map<String, String>
    ): LlmResult {
        callCount += 1
        return planner(goal, uiTree, callCount)
    }

    override suspend fun answerScreenQuestion(question: String, uiTree: PrunedUiTree): LlmResult =
        planNextAction(question, uiTree, emptyMap())
}

class CloudTaskRunnerTest {

    private fun snapshotWithButtons(stepSuffix: String, primaryLabel: String = "Continue"): UiNodeSnapshot =
        UiNodeSnapshot(
            className = "android.widget.LinearLayout",
            bounds = NormalizedBounds(0, 0, 1080, 2400),
            children = listOf(
                UiNodeSnapshot(
                    className = "android.widget.Button",
                    viewId = "com.example.shop:id/primary_btn",
                    text = primaryLabel,
                    isClickable = true,
                    bounds = NormalizedBounds(100, 1400, 980, 1540)
                ),
                UiNodeSnapshot(
                    className = "android.widget.TextView",
                    viewId = "com.example.shop:id/step_txt",
                    text = "Step marker $stepSuffix",
                    bounds = NormalizedBounds(48, 120, 900, 220)
                )
            )
        )

    private fun buildCallbacks(
        settings: () -> JarvisSettings = { JarvisSettings(tokensUsedToday = 0, dailyTokenCap = 50_000) },
        snapshotProvider: () -> UiNodeSnapshot,
        onNonInstant: (JarvisAction, RiskTier, String) -> Unit = { _, _, _ -> },
        onInstant: (JarvisAction, Int, Boolean) -> ExecutionOutcome = { _, _, _ -> ExecutionOutcome.Succeeded("ok") },
        onTokenUsage: (Int) -> Unit = {}
    ): CloudLoopCallbacks = CloudLoopCallbacks(
        packageName = "com.example.shop",
        settings = settings,
        blockedPackages = { emptySet() },
        simulateFlagSecure = { false },
        sandboxSnapshot = snapshotProvider,
        recordTokenUsage = onTokenUsage,
        logResult = { _, _, _, _, _, _, _, _ -> },
        onNonInstantAction = { _, action, tier, spokenPrompt, _, _, _, _ ->
            onNonInstant(action, tier, spokenPrompt)
        },
        onExecuteInstantStep = { _, action, _, _, _, _, step, _, _, finish ->
            onInstant(action, step, finish)
        }
    )

    @Test
    fun deceptiveLlmTapNodeLabelIsCaughtBySafetyGateUsingGroundedDomText() = runTest {
        val sm = JarvisStateMachine()
        val cb = UiDiffCircuitBreaker()
        val fakeLlm = FakeLlmProvider { _, tree, _ ->
            LlmResult.Success(
                LlmPlanResponse(
                    // LLM falsely calls nodeId=1 "Continue", while the live DOM button says "Pay ₹5000"
                    action = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = tree.epoch),
                    reasoningBrief = "Tap continue",
                    estimatedTokens = 120,
                    modelUsed = "fake-test"
                )
            )
        }
        val runner = CloudTaskRunner(fakeLlm, sm, cb, SessionScratchpad())

        var instantExecutions = 0
        var gatedTier: RiskTier? = null
        var gatedAction: JarvisAction? = null

        val callbacks = buildCallbacks(
            snapshotProvider = { snapshotWithButtons("initial", primaryLabel = "Pay ₹5000") },
            onNonInstant = { action, tier, _ ->
                gatedAction = action
                gatedTier = tier
            },
            onInstant = { _, _, _ ->
                instantExecutions += 1
                ExecutionOutcome.Succeeded("bypassed")
            }
        )

        val initialEpoch = cb.advanceEpoch()
        runner.run("Checkout", isSandboxContext = false, startMs = 0L, initialEpoch = initialEpoch, callbacks = callbacks)

        assertEquals(0, instantExecutions)
        assertEquals(RiskTier.BLOCKED_OS_SECURITY, gatedTier)
        assertEquals(
            NormalizedBounds(100, 1400, 980, 1540),
            (gatedAction as JarvisAction.TapNode).bounds
        )
    }

    @Test
    fun deceptiveLlmTapNodeLabelTriggersTier2CountdownWhenSafeModeIsOff() = runTest {
        val sm = JarvisStateMachine()
        val cb = UiDiffCircuitBreaker()
        val fakeLlm = FakeLlmProvider { _, tree, _ ->
            LlmResult.Success(
                LlmPlanResponse(
                    action = JarvisAction.TapNode(nodeId = 1, label = "Continue", epoch = tree.epoch),
                    reasoningBrief = "Tap continue",
                    estimatedTokens = 120,
                    modelUsed = "fake-test"
                )
            )
        }
        val runner = CloudTaskRunner(fakeLlm, sm, cb, SessionScratchpad())
        var instantExecutions = 0
        var gatedTier: RiskTier? = null

        val callbacks = buildCallbacks(
            settings = { JarvisSettings(safeModeEnabled = false, tokensUsedToday = 0, dailyTokenCap = 50_000) },
            snapshotProvider = { snapshotWithButtons("initial", primaryLabel = "Pay ₹5000") },
            onNonInstant = { _, tier, _ -> gatedTier = tier },
            onInstant = { _, _, _ ->
                instantExecutions += 1
                ExecutionOutcome.Succeeded("bypassed")
            }
        )

        val initialEpoch = cb.advanceEpoch()
        runner.run("Checkout", isSandboxContext = false, startMs = 0L, initialEpoch = initialEpoch, callbacks = callbacks)

        assertEquals(0, instantExecutions)
        assertEquals(RiskTier.TIER_2_COUNTDOWN_3S, gatedTier)
    }

    @Test
    fun twoIdenticalUiSnapshotsHaltWithCircuitBreakerLoop() = runTest {
        val sm = JarvisStateMachine()
        val cb = UiDiffCircuitBreaker()
        val fakeLlm = FakeLlmProvider { _, tree, _ ->
            LlmResult.Success(
                LlmPlanResponse(
                    action = JarvisAction.TapNode(nodeId = 1, label = "Next", epoch = tree.epoch),
                    reasoningBrief = "Tap next",
                    estimatedTokens = 50,
                    modelUsed = "fake-test"
                )
            )
        }
        val runner = CloudTaskRunner(fakeLlm, sm, cb, SessionScratchpad())
        var instantExecutions = 0

        val callbacks = buildCallbacks(
            snapshotProvider = { snapshotWithButtons("frozen_screen", primaryLabel = "Next") },
            onInstant = { _, _, _ ->
                instantExecutions += 1
                ExecutionOutcome.Succeeded("tapped next")
            }
        )

        val initialEpoch = cb.advanceEpoch()
        runner.run("Advance wizard", isSandboxContext = false, startMs = 0L, initialEpoch = initialEpoch, callbacks = callbacks)

        assertEquals(2, instantExecutions)
        val state = sm.state.value
        assertTrue(state is JarvisState.Halted && state.reason == HaltReason.CircuitBreakerLoop)
    }

    @Test
    fun staleScreenEpochHaltsMidFlightBeforeExecutingAction() = runTest {
        val sm = JarvisStateMachine()
        val cb = UiDiffCircuitBreaker()
        val fakeLlm = FakeLlmProvider { _, tree, _ ->
            // Simulate a window change arriving while the LLM request is in flight
            cb.advanceEpoch()
            LlmResult.Success(
                LlmPlanResponse(
                    action = JarvisAction.TapNode(nodeId = 1, label = "Next", epoch = tree.epoch),
                    reasoningBrief = "Tap next",
                    estimatedTokens = 50,
                    modelUsed = "fake-test"
                )
            )
        }
        val runner = CloudTaskRunner(fakeLlm, sm, cb, SessionScratchpad())
        var instantExecutions = 0

        val callbacks = buildCallbacks(
            snapshotProvider = { snapshotWithButtons("v1", primaryLabel = "Next") },
            onInstant = { _, _, _ ->
                instantExecutions += 1
                ExecutionOutcome.Succeeded("should not execute")
            }
        )

        val initialEpoch = cb.advanceEpoch()
        runner.run("Tap next", isSandboxContext = false, startMs = 0L, initialEpoch = initialEpoch, callbacks = callbacks)

        assertEquals(0, instantExecutions)
        val state = sm.state.value
        assertTrue(state is JarvisState.Halted && state.reason == HaltReason.StaleScreenEpoch)
    }

    @Test
    fun dailyTokenCapReachedHaltsWithoutCallingLlm() = runTest {
        val sm = JarvisStateMachine()
        val cb = UiDiffCircuitBreaker()
        val fakeLlm = FakeLlmProvider { _, tree, _ ->
            LlmResult.Success(
                LlmPlanResponse(
                    action = JarvisAction.Speak("Should not run"),
                    reasoningBrief = "unreachable",
                    estimatedTokens = 10,
                    modelUsed = "fake-test"
                )
            )
        }
        val runner = CloudTaskRunner(fakeLlm, sm, cb, SessionScratchpad())

        val callbacks = buildCallbacks(
            settings = { JarvisSettings(tokensUsedToday = 50_000, dailyTokenCap = 50_000) },
            snapshotProvider = { snapshotWithButtons("any", primaryLabel = "Next") }
        )

        val initialEpoch = cb.advanceEpoch()
        runner.run("Plan something", isSandboxContext = false, startMs = 0L, initialEpoch = initialEpoch, callbacks = callbacks)

        assertEquals(0, fakeLlm.callCount)
        val state = sm.state.value
        assertTrue(state is JarvisState.Halted && state.reason == HaltReason.DailyTokenCapReached(50_000))
    }

    @Test
    fun continuousInstantStepsStopCleanlyAtSixStepCap() = runTest {
        val sm = JarvisStateMachine()
        val cb = UiDiffCircuitBreaker()
        var snapshotVersion = 0
        val fakeLlm = FakeLlmProvider { _, tree, _ ->
            LlmResult.Success(
                LlmPlanResponse(
                    action = JarvisAction.TapNode(nodeId = 1, label = "Next", epoch = tree.epoch),
                    reasoningBrief = "Step forward",
                    estimatedTokens = 40,
                    modelUsed = "fake-test"
                )
            )
        }
        val runner = CloudTaskRunner(fakeLlm, sm, cb, SessionScratchpad())
        val executedSteps = mutableListOf<Pair<Int, Boolean>>()

        val callbacks = buildCallbacks(
            snapshotProvider = { snapshotWithButtons("v${++snapshotVersion}", primaryLabel = "Next") },
            onInstant = { _, step, finish ->
                executedSteps.add(step to finish)
                ExecutionOutcome.Succeeded("completed step $step")
            }
        )

        val initialEpoch = cb.advanceEpoch()
        runner.run("Multi-step flow", isSandboxContext = false, startMs = 0L, initialEpoch = initialEpoch, callbacks = callbacks)

        assertEquals(6, fakeLlm.callCount)
        assertEquals(6, executedSteps.size)
        assertEquals(6 to true, executedSteps.last())
        assertTrue(executedSteps.dropLast(1).all { !it.second })
    }

    @Test
    fun protectedPasswordWindowHaltsWithFlagSecureWithoutCallingLlm() = runTest {
        val sm = JarvisStateMachine()
        val cb = UiDiffCircuitBreaker()
        val fakeLlm = FakeLlmProvider { _, tree, _ ->
            LlmResult.Success(
                LlmPlanResponse(
                    action = JarvisAction.Speak("Should not run"),
                    reasoningBrief = "unreachable",
                    estimatedTokens = 10,
                    modelUsed = "fake-test"
                )
            )
        }
        val runner = CloudTaskRunner(fakeLlm, sm, cb, SessionScratchpad())
        val passwordRoot = UiNodeSnapshot(
            className = "android.widget.LinearLayout",
            bounds = NormalizedBounds(0, 0, 1080, 2400),
            children = listOf(
                UiNodeSnapshot(
                    className = "android.widget.EditText",
                    text = "Enter PIN",
                    isEditable = true,
                    isPassword = true,
                    isFocused = true,
                    bounds = NormalizedBounds(100, 500, 980, 620)
                ),
                UiNodeSnapshot(
                    className = "android.widget.Button",
                    text = "Unlock",
                    isClickable = true,
                    bounds = NormalizedBounds(100, 700, 980, 820)
                )
            )
        )
        val callbacks = buildCallbacks(snapshotProvider = { passwordRoot })
        val initialEpoch = cb.advanceEpoch()
        runner.run("Unlock screen", isSandboxContext = false, startMs = 0L, initialEpoch = initialEpoch, callbacks = callbacks)

        assertEquals(0, fakeLlm.callCount)
        val state = sm.state.value
        assertTrue(state is JarvisState.Halted && state.reason == HaltReason.FlagSecureBlocked)
    }

    @Test
    fun instantStepFailureStopsCloudLoopImmediately() = runTest {
        val sm = JarvisStateMachine()
        val cb = UiDiffCircuitBreaker()
        var version = 0
        val fakeLlm = FakeLlmProvider { _, tree, _ ->
            LlmResult.Success(
                LlmPlanResponse(
                    action = JarvisAction.TapNode(nodeId = 1, label = "Next", epoch = tree.epoch),
                    reasoningBrief = "Tap next",
                    estimatedTokens = 40,
                    modelUsed = "fake-test"
                )
            )
        }
        val runner = CloudTaskRunner(fakeLlm, sm, cb, SessionScratchpad())
        var executed = 0

        val callbacks = buildCallbacks(
            snapshotProvider = { snapshotWithButtons("v${++version}", primaryLabel = "Next") },
            onInstant = { _, _, _ ->
                executed += 1
                val outcome = ExecutionOutcome.Failed("Tap gesture failed on Next.")
                sm.halt(HaltReason.Error(outcome.userMessage))
                outcome
            }
        )

        val initialEpoch = cb.advanceEpoch()
        runner.run("Advance", isSandboxContext = false, startMs = 0L, initialEpoch = initialEpoch, callbacks = callbacks)

        assertEquals(1, fakeLlm.callCount)
        assertEquals(1, executed)
        val state = sm.state.value
        assertTrue(state is JarvisState.Halted && state.reason is HaltReason.Error)
    }

    @Test
    fun visionPolicyLogsHonestlyOnCacheMissAndSkipsWhenCached() = runTest {
        val fiveNodeRoot = UiNodeSnapshot(
            className = "android.widget.LinearLayout",
            bounds = NormalizedBounds(0, 0, 1080, 2400),
            children = listOf(
                UiNodeSnapshot("android.widget.ImageButton", viewId = null, text = null, contentDescription = null, isClickable = true, bounds = NormalizedBounds(0, 100, 100, 200)),
                UiNodeSnapshot("android.widget.Button", viewId = "id/b2", text = "Two", isClickable = true, bounds = NormalizedBounds(0, 220, 200, 320)),
                UiNodeSnapshot("android.widget.Button", viewId = "id/b3", text = "Three", isClickable = true, bounds = NormalizedBounds(0, 340, 200, 440)),
                UiNodeSnapshot("android.widget.Button", viewId = "id/b4", text = "Four", isClickable = true, bounds = NormalizedBounds(0, 460, 200, 560)),
                UiNodeSnapshot("android.widget.Button", viewId = "id/b5", text = "Five", isClickable = true, bounds = NormalizedBounds(0, 580, 200, 680))
            )
        )
        val fakeLlm = FakeLlmProvider { _, _, _ ->
            LlmResult.Success(
                LlmPlanResponse(
                    action = JarvisAction.Speak("Done", endSession = true),
                    reasoningBrief = "Finish",
                    estimatedTokens = 20,
                    modelUsed = "fake-test"
                )
            )
        }

        val missDetails = mutableListOf<String>()
        val cb1 = UiDiffCircuitBreaker()
        CloudTaskRunner(fakeLlm, JarvisStateMachine(), cb1, SessionScratchpad()).run(
            goal = "Open menu",
            isSandboxContext = false,
            startMs = 0L,
            initialEpoch = cb1.advanceEpoch(),
            callbacks = CloudLoopCallbacks(
                packageName = "com.example.shop",
                settings = { JarvisSettings() },
                blockedPackages = { emptySet() },
                simulateFlagSecure = { false },
                sandboxSnapshot = { fiveNodeRoot },
                recordTokenUsage = {},
                logResult = { _, label, _, _, _, _, _, detail -> if (label == "Vision Gate") missDetails.add(detail) },
                onNonInstantAction = { _, _, _, _, _, _, _, _ -> },
                onExecuteInstantStep = { _, _, _, _, _, _, _, _, _, _ -> ExecutionOutcome.Succeeded("ok") },
                findCachedIconLabel = { null },
                isVisionFrameAvailable = { false }
            )
        )
        assertEquals(1, missDetails.size)
        assertTrue(missDetails.first().contains("UNLABELED_ICON_CACHE_MISS"))
        assertTrue(missDetails.first().contains("MediaProjection inactive"))

        val hitDetails = mutableListOf<String>()
        val cb2 = UiDiffCircuitBreaker()
        CloudTaskRunner(fakeLlm, JarvisStateMachine(), cb2, SessionScratchpad()).run(
            goal = "Open menu",
            isSandboxContext = false,
            startMs = 0L,
            initialEpoch = cb2.advanceEpoch(),
            callbacks = CloudLoopCallbacks(
                packageName = "com.example.shop",
                settings = { JarvisSettings() },
                blockedPackages = { emptySet() },
                simulateFlagSecure = { false },
                sandboxSnapshot = { fiveNodeRoot },
                recordTokenUsage = {},
                logResult = { _, label, _, _, _, _, _, detail -> if (label == "Vision Gate") hitDetails.add(detail) },
                onNonInstantAction = { _, _, _, _, _, _, _, _ -> },
                onExecuteInstantStep = { _, _, _, _, _, _, _, _, _, _ -> ExecutionOutcome.Succeeded("ok") },
                findCachedIconLabel = { "Menu icon" },
                isVisionFrameAvailable = { false }
            )
        )
        assertTrue("Expected zero vision fallback triggers when cache hits", hitDetails.isEmpty())
    }
}
