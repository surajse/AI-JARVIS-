package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.brain.GeminiAiLogicProvider
import com.example.brain.LlmProvider
import com.example.brain.LlmResult
import com.example.brain.SessionScratchpad
import com.example.core.model.ActionBoundaryParser
import com.example.core.model.GroundingResult
import com.example.core.model.HaltReason
import com.example.core.model.HardwareCmd
import com.example.core.model.JarvisAction
import com.example.core.model.NavAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import com.example.core.model.ScrollDir
import com.example.core.safety.ActionSafetyGate
import com.example.core.state.JarvisState
import com.example.core.state.JarvisStateMachine
import com.example.core.verifier.UiDiffCircuitBreaker
import com.example.core.verifier.VerificationOutcome
import com.example.data.AuditLogEntity
import com.example.data.BlockedAppEntity
import com.example.data.ContactAliasEntity
import com.example.data.JarvisDatabase
import com.example.data.JarvisPreferences
import com.example.data.JarvisRepository
import com.example.data.JarvisSettings
import com.example.data.MacroEntity
import com.example.data.SpeedPreset
import com.example.perception.AccessibilityTreePruner
import com.example.perception.JarvisAccessibilityService
import com.example.perception.UiNodeSnapshot
import com.example.voice.ContactAliasRecord
import com.example.voice.EarconType
import com.example.voice.JarvisSpeechAndEarcon
import com.example.voice.LocalIntentRouter
import com.example.voice.LocalRouteResult
import com.example.voice.MacroRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "JarvisViewModel"
private const val CONFIRM_COUNTDOWN_MS = 3_000L
private const val AUTO_SLEEP_MS = 90_000L
private const val MAX_CLOUD_STEPS = 6
private const val STEP_SETTLE_MS = 350L

data class SandboxUiState(
    val safeCounter: Int = 0,
    val sentMessages: Int = 0,
    val practiceItemsCount: Int = 5,
    val noteText: String = "",
    val simulateFlagSecure: Boolean = false,
    val highlightedTargetTag: String? = null,
    val lastSandboxStatus: String = "Tap any control or run a command to test safety gates."
)

class JarvisViewModel(application: Application) : AndroidViewModel(application) {
    private val context: Context = application.applicationContext
    private val database = JarvisDatabase.getInstance(context)
    private val preferences = JarvisPreferences(context)
    private val repository = JarvisRepository(database.jarvisDao(), preferences)

    private val stateMachine = JarvisStateMachine()
    private val circuitBreaker = UiDiffCircuitBreaker()
    private val scratchpad = SessionScratchpad()
    private val speech = JarvisSpeechAndEarcon(context)
    private val llmProvider: LlmProvider = GeminiAiLogicProvider()

    val jarvisState: StateFlow<JarvisState> = stateMachine.state
    val settings: StateFlow<JarvisSettings> = preferences.settings
    val accessibilityConnected: StateFlow<Boolean> = JarvisAccessibilityService.isConnected

    val auditLogs: StateFlow<List<AuditLogEntity>> = repository.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val macros: StateFlow<List<MacroEntity>> = repository.macros
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val aliases: StateFlow<List<ContactAliasEntity>> = repository.contactAliases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val blockedApps: StateFlow<List<BlockedAppEntity>> = repository.blockedApps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _isOnline = MutableStateFlow(checkIsOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isInCall = MutableStateFlow(checkIsInCall())
    val isInCall: StateFlow<Boolean> = _isInCall.asStateFlow()

    private val _sandboxState = MutableStateFlow(SandboxUiState())
    val sandboxState: StateFlow<SandboxUiState> = _sandboxState.asStateFlow()

    private val _lastAssistantReply = MutableStateFlow("")
    val lastAssistantReply: StateFlow<String> = _lastAssistantReply.asStateFlow()

    private var activeTaskJob: Job? = null
    private var autoSleepJob: Job? = null
    private var torchEnabled = false
    private val connectivityManager = context.getSystemService(ConnectivityManager::class.java)

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOnline.value = true
        }

        override fun onLost(network: Network) {
            _isOnline.value = checkIsOnline()
        }
    }

    init {
        stateMachine.registerHaltHook {
            activeTaskJob?.cancel()
            activeTaskJob = null
            speech.stopListening()
            speech.stopSpeaking()
            scratchpad.clear()
            _sandboxState.update { it.copy(highlightedTargetTag = null) }
        }

        runCatching { connectivityManager?.registerDefaultNetworkCallback(networkCallback) }

        viewModelScope.launch {
            repository.seedDefaultsIfEmpty()
        }
    }

    fun startVoiceListening() {
        if (checkIsInCall()) {
            _isInCall.value = true
            stateMachine.halt(HaltReason.ActivePhoneCall)
            return
        }
        _isInCall.value = false
        cancelActiveJob()
        speech.playEarcon(EarconType.WAKE, settings.value.earconsEnabled)
        stateMachine.startListening()
        resetAutoSleepTimer()

        speech.startListening(
            onPartial = { partial ->
                if (LocalIntentRouter.isKillSwitch(partial)) {
                    triggerKillSwitch()
                } else {
                    stateMachine.updateTranscript(partial)
                }
            },
            onFinal = { finalText ->
                submitCommand(finalText)
            },
            onError = { err ->
                stateMachine.halt(HaltReason.Error(err))
            }
        )
    }

    fun submitCommand(rawCommand: String, isSandboxContext: Boolean = false) {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return
        if (checkIsInCall()) {
            _isInCall.value = true
            stateMachine.halt(HaltReason.ActivePhoneCall, lastGoal = trimmed)
            return
        }
        _isInCall.value = false
        resetAutoSleepTimer()

        val startMs = SystemClock.elapsedRealtime()
        val epoch = circuitBreaker.advanceEpoch()

        val aliasRecords = aliases.value.map {
            ContactAliasRecord(it.alias, it.displayName, it.phoneNumber)
        }
        val macroRecords = macros.value.map {
            MacroRecord(it.triggerPhrase, it.targetCommand)
        }

        when (val local = LocalIntentRouter.route(trimmed, epoch, aliasRecords, macroRecords)) {
            LocalRouteResult.KillSwitch -> {
                triggerKillSwitch()
                logResult(trimmed, "System", "Cancelled", RiskTier.TIER_1_INSTANT, "Layer 0 (Kill-Switch)", startMs, epoch)
                return
            }

            LocalRouteResult.ConfirmPending -> {
                confirmPendingAction()
                return
            }

            is LocalRouteResult.Matched -> {
                val activePkg = currentActivePackage(isSandboxContext)
                val flagSecure = isSandboxContext && _sandboxState.value.simulateFlagSecure
                val verdict = ActionSafetyGate.classify(
                    action = local.action,
                    currentPackage = activePkg,
                    isFlagSecure = flagSecure,
                    safeModeEnabled = settings.value.safeModeEnabled,
                    blockedPackages = activeBlockedPackageSet()
                )
                handleVerifiedAction(
                    goal = trimmed,
                    action = local.action,
                    tier = verdict.tier,
                    spokenPrompt = verdict.spokenPrompt.ifEmpty { local.spokenConfirmation },
                    routeLayer = "Layer 1 (Offline Local)",
                    startMs = startMs,
                    epoch = epoch,
                    targetTag = null
                )
                return
            }

            LocalRouteResult.NeedsCloudBrain -> {
                runCloudBrain(trimmed, isSandboxContext, startMs, epoch)
            }
        }
    }

    fun triggerSandboxAction(
        commandLabel: String,
        action: JarvisAction,
        targetTag: String
    ) {
        resetAutoSleepTimer()
        val startMs = SystemClock.elapsedRealtime()
        val epoch = circuitBreaker.advanceEpoch()
        val isSecure = _sandboxState.value.simulateFlagSecure
        val verdict = ActionSafetyGate.classify(
            action = action,
            currentPackage = context.packageName,
            nodeText = commandLabel,
            isFlagSecure = isSecure,
            safeModeEnabled = settings.value.safeModeEnabled,
            blockedPackages = emptySet()
        )
        handleVerifiedAction(
            goal = commandLabel,
            action = action,
            tier = verdict.tier,
            spokenPrompt = verdict.spokenPrompt,
            routeLayer = "Practice Sandbox",
            startMs = startMs,
            epoch = epoch,
            targetTag = targetTag
        )
    }

    fun confirmPendingAction() {
        val pending = stateMachine.consumePendingConfirmation() ?: return
        cancelActiveJob()
        activeTaskJob = viewModelScope.launch {
            executeActionNow(
                goal = pending.goal,
                action = pending.action,
                tier = pending.tier,
                routeLayer = "Confirmed Gate",
                startMs = SystemClock.elapsedRealtime(),
                epoch = circuitBreaker.getEpoch(),
                targetTag = null,
                targetBounds = (pending.action as? JarvisAction.TapNode)?.bounds
            )
        }
    }

    fun triggerKillSwitch() {
        speech.playEarcon(EarconType.HALT, settings.value.earconsEnabled)
        stateMachine.halt(HaltReason.UserKillSwitch)
        _sandboxState.update { it.copy(highlightedTargetTag = null, lastSandboxStatus = "Stopped immediately by kill-switch.") }
    }

    fun dismissBanner() {
        stateMachine.returnToIdle()
    }

    fun setSandboxFlagSecure(enabled: Boolean) {
        _sandboxState.update {
            it.copy(
                simulateFlagSecure = enabled,
                lastSandboxStatus = if (enabled) "FLAG_SECURE simulation ON — automated taps will halt cleanly." else "FLAG_SECURE simulation OFF."
            )
        }
    }

    fun updateSandboxNote(text: String) {
        _sandboxState.update { it.copy(noteText = text) }
    }

    fun resetSandboxItems() {
        _sandboxState.update { it.copy(practiceItemsCount = 5, lastSandboxStatus = "Practice items restored to 5.") }
    }

    fun updateSettings(transform: (JarvisSettings) -> JarvisSettings) {
        preferences.update(transform)
    }

    fun setSpeedPreset(preset: SpeedPreset) {
        preferences.update { it.copy(speedPreset = preset) }
    }

    fun saveMacro(triggerPhrase: String, targetCommand: String, description: String) {
        viewModelScope.launch { repository.saveMacro(triggerPhrase, targetCommand, description) }
    }

    fun deleteMacro(id: Long) {
        viewModelScope.launch { repository.deleteMacro(id) }
    }

    fun saveAlias(alias: String, displayName: String, phoneNumber: String) {
        viewModelScope.launch { repository.saveAlias(alias, displayName, phoneNumber) }
    }

    fun deleteAlias(id: Long) {
        viewModelScope.launch { repository.deleteAlias(id) }
    }

    fun toggleBlockedApp(app: BlockedAppEntity, blocked: Boolean) {
        viewModelScope.launch { repository.setBlockedApp(app, blocked) }
    }

    fun clearAuditLogs() {
        viewModelScope.launch { repository.clearLogs() }
    }

    private fun runCloudBrain(
        goal: String,
        isSandboxContext: Boolean,
        startMs: Long,
        initialEpoch: Long
    ) {
        if (!checkIsOnline()) {
            _isOnline.value = false
            stateMachine.halt(HaltReason.NetworkOffline(lastStep = 1), lastGoal = goal)
            logResult(goal, "System", "Offline", RiskTier.TIER_1_INSTANT, "Layer 2 (Blocked Offline)", startMs, initialEpoch)
            return
        }

        cancelActiveJob()
        circuitBreaker.resetLoopState()
        activeTaskJob = viewModelScope.launch {
            try {
                for (step in 1..MAX_CLOUD_STEPS) {
                    val currentSettings = settings.value
                    if (currentSettings.tokensUsedToday >= currentSettings.dailyTokenCap) {
                        stateMachine.halt(HaltReason.DailyTokenCapReached(currentSettings.dailyTokenCap), lastGoal = goal)
                        logResult(goal, "System", "Cap Reached", RiskTier.TIER_1_INSTANT, "Budget Guard", startMs, initialEpoch)
                        return@launch
                    }

                    val a11yService = JarvisAccessibilityService.instance
                    val tree = if (a11yService != null) {
                        a11yService.capturePrunedTree()
                    } else {
                        val syntheticEpoch = if (step == 1) initialEpoch else circuitBreaker.advanceEpoch()
                        AccessibilityTreePruner.prune(
                            packageName = context.packageName,
                            root = sandboxSnapshot(),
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

                    if (circuitBreaker.recordSnapshotAndCheckLoop(tree.serializedText) == VerificationOutcome.StalledLoopDetected) {
                        stateMachine.halt(HaltReason.CircuitBreakerLoop, lastGoal = goal)
                        logResult(goal, "Circuit Breaker", "Halted Loop", RiskTier.TIER_1_INSTANT, "UI Diff Guard", startMs, stepEpoch)
                        return@launch
                    }

                    val isQuestion = step == 1 && (
                        goal.endsWith("?") ||
                            goal.lowercase().startsWith("what") ||
                            goal.lowercase().startsWith("explain") ||
                            goal.lowercase().startsWith("read")
                        )

                    val result = if (isQuestion) {
                        llmProvider.answerScreenQuestion(goal, tree)
                    } else {
                        llmProvider.planNextAction(goal, tree, scratchpad.snapshot())
                    }

                    val epochStillFresh = if (a11yService != null) {
                        JarvisAccessibilityService.screenEpoch.value == stepEpoch
                    } else {
                        circuitBreaker.isEpochFresh(stepEpoch)
                    }
                    if (!epochStillFresh) {
                        stateMachine.halt(HaltReason.StaleScreenEpoch, lastGoal = goal)
                        logResult(goal, "Epoch Guard", "Stale Discarded", RiskTier.TIER_1_INSTANT, "Linearizability", startMs, stepEpoch)
                        return@launch
                    }

                    when (result) {
                        is LlmResult.Failure -> {
                            stateMachine.halt(
                                HaltReason.Error(result.userMessage, result.technicalDetail),
                                lastGoal = goal
                            )
                            logResult(
                                goal,
                                "AI Planner",
                                "Failed",
                                RiskTier.TIER_1_INSTANT,
                                "Layer 2 (Gemini AI Logic)",
                                startMs,
                                stepEpoch,
                                result.technicalDetail
                            )
                            return@launch
                        }

                        is LlmResult.Success -> {
                            preferences.recordTokenUsage(result.response.estimatedTokens)
                            val groundedResult = ActionBoundaryParser.groundToTree(result.response.action, tree)
                            if (groundedResult is GroundingResult.Rejected) {
                                stateMachine.halt(groundedResult.reason, lastGoal = goal)
                                logResult(
                                    goal,
                                    "Grounding Guard",
                                    "Rejected",
                                    RiskTier.TIER_1_INSTANT,
                                    "Layer 2 (${result.response.modelUsed})",
                                    startMs,
                                    stepEpoch,
                                    groundedResult.detail
                                )
                                return@launch
                            }
                            val grounded = groundedResult as GroundingResult.Grounded
                            val flagSecure = isSandboxContext && _sandboxState.value.simulateFlagSecure
                            val verdict = ActionSafetyGate.classify(
                                action = grounded.action,
                                currentPackage = tree.packageName,
                                nodeText = grounded.nodeText,
                                isFlagSecure = flagSecure,
                                safeModeEnabled = settings.value.safeModeEnabled,
                                blockedPackages = activeBlockedPackageSet()
                            )
                            val routeLayer = "Layer 2 (${result.response.modelUsed})"

                            if (verdict.tier != RiskTier.TIER_1_INSTANT) {
                                handleVerifiedAction(
                                    goal = goal,
                                    action = grounded.action,
                                    tier = verdict.tier,
                                    spokenPrompt = verdict.spokenPrompt,
                                    routeLayer = routeLayer,
                                    startMs = startMs,
                                    epoch = stepEpoch,
                                    targetTag = null,
                                    targetBounds = grounded.targetBounds
                                )
                                return@launch
                            }

                            val message = executeActionInline(
                                goal = goal,
                                action = grounded.action,
                                tier = verdict.tier,
                                routeLayer = routeLayer,
                                startMs = startMs,
                                epoch = stepEpoch,
                                step = step,
                                totalSteps = MAX_CLOUD_STEPS,
                                targetTag = null,
                                targetBounds = grounded.targetBounds,
                                finishGoal = (grounded.action is JarvisAction.Speak && grounded.action.endSession) ||
                                    step == MAX_CLOUD_STEPS
                            )
                            if ((grounded.action is JarvisAction.Speak && grounded.action.endSession) ||
                                step == MAX_CLOUD_STEPS
                            ) {
                                return@launch
                            }
                            scratchpad.put("step_$step", message)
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

    private fun handleVerifiedAction(
        goal: String,
        action: JarvisAction,
        tier: RiskTier,
        spokenPrompt: String,
        routeLayer: String,
        startMs: Long,
        epoch: Long,
        targetTag: String?,
        targetBounds: NormalizedBounds? = null
    ) {
        when (tier) {
            RiskTier.BLOCKED_OS_SECURITY -> {
                speech.playEarcon(EarconType.HALT, settings.value.earconsEnabled)
                speech.speak(spokenPrompt, settings.value.speedPreset.speechRate, settings.value.whisperMode)
                val reason = if (spokenPrompt.contains("FLAG_SECURE")) {
                    HaltReason.FlagSecureBlocked
                } else {
                    HaltReason.BlockedPackage(currentActivePackage(targetTag != null))
                }
                stateMachine.halt(reason, lastGoal = goal)
                _sandboxState.update { it.copy(lastSandboxStatus = spokenPrompt, highlightedTargetTag = null) }
                logResult(goal, "Safety Gate", "Blocked", tier, routeLayer, startMs, epoch, spokenPrompt)
            }

            RiskTier.TIER_3_EXPLICIT_CONFIRM -> {
                speech.playEarcon(EarconType.COUNTDOWN, settings.value.earconsEnabled)
                speech.speak(spokenPrompt, settings.value.speedPreset.speechRate, settings.value.whisperMode)
                stateMachine.awaitConfirmation(
                    goal = goal,
                    action = action,
                    tier = tier,
                    spokenPrompt = spokenPrompt,
                    durationMs = 0L
                )
                logResult(goal, "Safety Gate", "Awaiting Confirm", tier, routeLayer, startMs, epoch, spokenPrompt)
            }

            RiskTier.TIER_2_COUNTDOWN_3S -> {
                cancelActiveJob()
                speech.playEarcon(EarconType.COUNTDOWN, settings.value.earconsEnabled)
                speech.speak(spokenPrompt, settings.value.speedPreset.speechRate, settings.value.whisperMode)
                stateMachine.awaitConfirmation(
                    goal = goal,
                    action = action,
                    tier = tier,
                    spokenPrompt = spokenPrompt,
                    durationMs = CONFIRM_COUNTDOWN_MS
                )
                activeTaskJob = viewModelScope.launch {
                    var remaining = CONFIRM_COUNTDOWN_MS
                    while (remaining > 0L) {
                        delay(100L)
                        remaining = (remaining - 100L).coerceAtLeast(0L)
                        stateMachine.tickConfirmation(remaining)
                    }
                    val stillPending = stateMachine.consumePendingConfirmation() ?: return@launch
                    executeActionNow(
                        goal = stillPending.goal,
                        action = stillPending.action,
                        tier = stillPending.tier,
                        routeLayer = routeLayer,
                        startMs = startMs,
                        epoch = epoch,
                        targetTag = targetTag,
                        targetBounds = targetBounds
                    )
                }
            }

            RiskTier.TIER_1_INSTANT -> {
                cancelActiveJob()
                activeTaskJob = viewModelScope.launch {
                    executeActionNow(goal, action, tier, routeLayer, startMs, epoch, targetTag, targetBounds)
                }
            }
        }
    }

    private suspend fun executeActionNow(
        goal: String,
        action: JarvisAction,
        tier: RiskTier,
        routeLayer: String,
        startMs: Long,
        epoch: Long,
        targetTag: String?,
        targetBounds: NormalizedBounds? = null
    ) {
        executeActionInline(
            goal = goal,
            action = action,
            tier = tier,
            routeLayer = routeLayer,
            startMs = startMs,
            epoch = epoch,
            step = 1,
            totalSteps = 1,
            targetTag = targetTag,
            targetBounds = targetBounds,
            finishGoal = true
        )
    }

    private suspend fun executeActionInline(
        goal: String,
        action: JarvisAction,
        tier: RiskTier,
        routeLayer: String,
        startMs: Long,
        epoch: Long,
        step: Int,
        totalSteps: Int,
        targetTag: String?,
        targetBounds: NormalizedBounds?,
        finishGoal: Boolean
    ): String {
        stateMachine.beginExecuting(
            goal = goal,
            action = action,
            step = step,
            totalStepsEstimate = totalSteps,
            targetBounds = targetBounds
        )
        if (targetTag != null) {
            _sandboxState.update { it.copy(highlightedTargetTag = targetTag) }
        }
        speech.playEarcon(EarconType.TAP, settings.value.earconsEnabled)
        delay(settings.value.speedPreset.focusRingMs)

        val resultMessage = performPlatformAction(action, targetTag)
        _sandboxState.update { it.copy(highlightedTargetTag = null, lastSandboxStatus = resultMessage) }
        _lastAssistantReply.value = resultMessage
        speech.speak(resultMessage, settings.value.speedPreset.speechRate, settings.value.whisperMode)

        logResult(goal, resolveAppLabel(action, targetTag), "Done", tier, routeLayer, startMs, epoch, resultMessage)
        if (finishGoal) {
            stateMachine.halt(
                reason = HaltReason.Error(resultMessage),
                lastGoal = goal,
                completedCleanly = true
            )
        }
        return resultMessage
    }

    private fun performPlatformAction(action: JarvisAction, targetTag: String?): String {
        if (targetTag != null) {
            return when (targetTag) {
                "sandbox_safe_btn" -> {
                    _sandboxState.update { it.copy(safeCounter = it.safeCounter + 1) }
                    "Counter incremented to ${_sandboxState.value.safeCounter}."
                }
                "sandbox_tier2_btn" -> {
                    _sandboxState.update { it.copy(sentMessages = it.sentMessages + 1) }
                    "Test message sent to Mom after 3s safety countdown."
                }
                "sandbox_tier3_btn" -> {
                    _sandboxState.update { it.copy(practiceItemsCount = 0) }
                    "All practice items cleared after explicit confirmation."
                }
                else -> "Sandbox action completed."
            }
        }

        val a11y = JarvisAccessibilityService.instance
        return when (action) {
            is JarvisAction.HardwareControl -> handleHardwareCommand(action.command)
            is JarvisAction.Navigate -> {
                val ok = when (action.target) {
                    NavAction.BACK -> a11y?.performGlobalNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                    NavAction.HOME -> a11y?.performGlobalNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
                    NavAction.RECENTS -> a11y?.performGlobalNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS)
                    NavAction.NOTIFICATIONS -> a11y?.performGlobalNav(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                } == true
                if (ok) "Done: ${action.summary}." else "Enable Accessibility in Caregiver Setup for ${action.summary}."
            }
            is JarvisAction.Scroll -> {
                val ok = a11y?.performScroll(action.direction) == true
                if (ok) "Scrolled ${action.direction.name.lowercase()}." else "Enable Accessibility in Caregiver Setup to scroll across apps."
            }
            is JarvisAction.OpenIntent -> launchIntentSafely(action)
            is JarvisAction.EmergencySos -> {
                val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${action.phoneNumber ?: ""}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(dialIntent) }
                "Emergency SOS ready for ${action.caregiverLabel}."
            }
            is JarvisAction.TypeText -> {
                val ok = a11y?.setTextByNodeLabel(action.targetLabel, action.text) == true
                if (ok) "Typed into ${action.targetLabel}." else {
                    _sandboxState.update { it.copy(noteText = action.text) }
                    "Drafted note locally in Practice Sandbox."
                }
            }
            is JarvisAction.TapNode -> {
                if (a11y != null && action.bounds != null && action.bounds.isValid) {
                    a11y.performTap(action.bounds.centerX.toFloat(), action.bounds.centerY.toFloat())
                    "Tapped ${action.label}."
                } else {
                    "Action planned: ${action.summary}."
                }
            }
            is JarvisAction.TapCoord -> {
                if (a11y != null) {
                    val dm = context.resources.displayMetrics
                    val x = (action.xNorm / 1000f) * dm.widthPixels
                    val y = (action.yNorm / 1000f) * dm.heightPixels
                    a11y.performTap(x, y)
                    "Tapped ${action.reason}."
                } else {
                    "Action planned: ${action.summary}."
                }
            }
            is JarvisAction.InspectCrop -> "Vision crop requested."
            is JarvisAction.Speak -> action.message
        }
    }

    private fun handleHardwareCommand(cmd: HardwareCmd): String {
        return when (cmd) {
            HardwareCmd.TORCH_ON, HardwareCmd.TORCH_OFF -> {
                val wantOn = cmd == HardwareCmd.TORCH_ON
                val cameraManager = context.getSystemService(CameraManager::class.java)
                val id = runCatching { cameraManager?.cameraIdList?.firstOrNull() }.getOrNull()
                if (id != null) {
                    runCatching { cameraManager.setTorchMode(id, wantOn) }
                        .onSuccess { torchEnabled = wantOn }
                }
                if (wantOn) "Flashlight turned on." else "Flashlight turned off."
            }
            HardwareCmd.VOLUME_UP -> {
                context.getSystemService(AudioManager::class.java)
                    ?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "Volume raised."
            }
            HardwareCmd.VOLUME_DOWN -> {
                context.getSystemService(AudioManager::class.java)
                    ?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "Volume lowered."
            }
            HardwareCmd.VOLUME_MUTE -> {
                context.getSystemService(AudioManager::class.java)
                    ?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                "Audio muted."
            }
            HardwareCmd.BATTERY_STATUS -> {
                val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
                if (pct >= 0) "Battery is at $pct percent." else "Battery level unavailable."
            }
            HardwareCmd.SPEAKER_ANSWER -> "Speakerphone answer ready for incoming calls."
        }
    }

    private fun launchIntentSafely(action: JarvisAction.OpenIntent): String {
        val intent = when {
            action.uri.startsWith("android.settings.") || action.uri.startsWith("android.intent.") || action.uri.startsWith("android.media.") ->
                Intent(action.uri)
            action.uri.startsWith("tel:") -> Intent(Intent.ACTION_DIAL, Uri.parse(action.uri))
            else -> Intent(Intent.ACTION_VIEW, Uri.parse(action.uri))
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            action.packageName?.let { setPackage(it) }
        }
        return runCatching {
            context.startActivity(intent)
            "Opened ${action.label}."
        }.getOrElse {
            "Prepared ${action.label} (${action.uri})."
        }
    }

    private fun resolveAppLabel(action: JarvisAction, targetTag: String?): String {
        if (targetTag != null) return "Practice Sandbox"
        return when (action) {
            is JarvisAction.OpenIntent -> action.label
            is JarvisAction.HardwareControl -> "Device Control"
            is JarvisAction.EmergencySos -> "Emergency SOS"
            is JarvisAction.Navigate -> "Navigation"
            is JarvisAction.Scroll -> "Screen"
            else -> "Jarvis"
        }
    }

    private fun logResult(
        command: String,
        appLabel: String,
        outcome: String,
        tier: RiskTier,
        routeLayer: String,
        startMs: Long,
        epoch: Long,
        detail: String = ""
    ) {
        val latency = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
        viewModelScope.launch {
            repository.logAction(
                spokenCommand = command,
                appLabel = appLabel,
                outcome = outcome,
                riskTier = tier.name,
                routeLayer = routeLayer,
                latencyMs = latency,
                screenEpoch = epoch,
                detail = detail
            )
        }
    }

    private fun sandboxSnapshot(): UiNodeSnapshot {
        val s = _sandboxState.value
        return UiNodeSnapshot(
            className = "android.widget.LinearLayout",
            children = listOf(
                UiNodeSnapshot("android.widget.Button", "safe_btn", "Safe Counter +1 (${s.safeCounter})", isClickable = true),
                UiNodeSnapshot("android.widget.Button", "tier2_btn", "Send Test Message to Mom", isClickable = true),
                UiNodeSnapshot("android.widget.Button", "tier3_btn", "Delete All Practice Items (${s.practiceItemsCount})", isClickable = true),
                UiNodeSnapshot("android.widget.EditText", "note_input", s.noteText.ifBlank { "Draft note" }, isEditable = true),
                UiNodeSnapshot("android.widget.Switch", "secure_toggle", "Simulate FLAG_SECURE (${s.simulateFlagSecure})", isClickable = true)
            )
        )
    }

    private fun currentActivePackage(isSandboxContext: Boolean): String {
        if (isSandboxContext) return context.packageName
        return JarvisAccessibilityService.instance?.currentPackage().orEmpty()
    }

    private fun activeBlockedPackageSet(): Set<String> {
        val dbBlocked = blockedApps.value
        return if (dbBlocked.isEmpty()) {
            ActionSafetyGate.DEFAULT_BLOCKED_PACKAGES
        } else {
            dbBlocked.filter { it.isBlocked }.map { it.packageName }.toSet()
        }
    }

    private fun cancelActiveJob() {
        activeTaskJob?.cancel()
        activeTaskJob = null
    }

    private fun resetAutoSleepTimer() {
        autoSleepJob?.cancel()
        if (!settings.value.autoSleepEnabled) return
        autoSleepJob = viewModelScope.launch {
            delay(AUTO_SLEEP_MS)
            if (jarvisState.value !is JarvisState.Idle) {
                stateMachine.returnToIdle()
            }
        }
    }

    private fun checkIsOnline(): Boolean {
        val active = connectivityManager?.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun checkIsInCall(): Boolean {
        val mode = context.getSystemService(AudioManager::class.java)?.mode ?: AudioManager.MODE_NORMAL
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    override fun onCleared() {
        super.onCleared()
        cancelActiveJob()
        autoSleepJob?.cancel()
        speech.release()
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
    }
}
