package com.example.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.brain.CloudLoopCallbacks
import com.example.brain.CloudTaskRunner
import com.example.brain.GeminiAiLogicProvider
import com.example.brain.LlmProvider
import com.example.brain.SessionScratchpad
import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.model.NormalizedBounds
import com.example.core.model.RiskTier
import com.example.core.safety.ActionSafetyGate
import com.example.core.state.JarvisRuntimeHolder
import com.example.core.state.JarvisState
import com.example.core.telemetry.JarvisMetrics
import com.example.core.verifier.UiDiffCircuitBreaker
import com.example.data.AuditLogEntity
import com.example.data.BlockedAppEntity
import com.example.data.ContactAliasEntity
import com.example.data.JarvisDatabase
import com.example.data.JarvisPreferences
import com.example.data.JarvisRepository
import com.example.data.JarvisSettings
import com.example.data.MacroEntity
import com.example.data.SpeedPreset
import com.example.perception.ExecutionOutcome
import com.example.perception.JarvisAccessibilityService
import com.example.perception.JarvisMediaProjectionService
import com.example.perception.JarvisPlatformExecutor
import com.example.perception.VisionSessionHolder
import com.example.perception.VisionSessionState
import com.example.ui.hud.JarvisOverlayService
import com.example.voice.AecAudioSpotter
import com.example.voice.ContactAliasRecord
import com.example.voice.EarconType
import com.example.voice.JarvisSpeechAndEarcon
import com.example.voice.LocalIntentRouter
import com.example.voice.LocalRouteResult
import com.example.voice.MacroRecord
import com.example.voice.StopSpotterState
import com.example.voice.StopSpotterStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val CONFIRM_COUNTDOWN_MS = 3_000L
private const val AUTO_SLEEP_MS = 90_000L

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

    private val stateMachine = JarvisRuntimeHolder.stateMachine
    private val circuitBreaker = UiDiffCircuitBreaker()
    private val scratchpad = SessionScratchpad()
    private val speech = JarvisSpeechAndEarcon(context)
    private val llmProvider: LlmProvider = GeminiAiLogicProvider(onFailoverStatus = stateMachine::updateObservingStatus)
    private val platformExecutor = JarvisPlatformExecutor(context)
    private val cloudTaskRunner = CloudTaskRunner(llmProvider, stateMachine, circuitBreaker, scratchpad)
    private val stopSpotter = AecAudioSpotter(context, onStatusChanged = JarvisRuntimeHolder::updateSpotterStatus, onKillDetected = { JarvisRuntimeHolder.requestKillSwitch() })
    val jarvisState: StateFlow<JarvisState> = stateMachine.state
    val settings: StateFlow<JarvisSettings> = preferences.settings
    val accessibilityConnected: StateFlow<Boolean> = JarvisAccessibilityService.isConnected
    val overlayRunning: StateFlow<Boolean> = JarvisOverlayService.isRunning
    val spotterStatus: StateFlow<StopSpotterStatus> = JarvisRuntimeHolder.spotterStatus
    val visionSessionState: StateFlow<VisionSessionState> = VisionSessionHolder.state

    val auditLogs: StateFlow<List<AuditLogEntity>> = repository.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val macros: StateFlow<List<MacroEntity>> = repository.macros
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val aliases: StateFlow<List<ContactAliasEntity>> = repository.contactAliases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val blockedApps: StateFlow<List<BlockedAppEntity>> = repository.blockedApps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _isOnline = MutableStateFlow(platformExecutor.checkIsOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isInCall = MutableStateFlow(platformExecutor.checkIsInCall())
    val isInCall: StateFlow<Boolean> = _isInCall.asStateFlow()

    private val _sandboxState = MutableStateFlow(SandboxUiState())
    val sandboxState: StateFlow<SandboxUiState> = _sandboxState.asStateFlow()

    private val _lastAssistantReply = MutableStateFlow("")
    val lastAssistantReply: StateFlow<String> = _lastAssistantReply.asStateFlow()

    private var activeTaskJob: Job? = null
    private var autoSleepJob: Job? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { _isOnline.value = true }
        override fun onLost(network: Network) { _isOnline.value = platformExecutor.checkIsOnline() }
    }

    init {
        stateMachine.registerHaltHook {
            cancelActiveJob()
            scratchpad.clear()
            _sandboxState.update { it.copy(highlightedTargetTag = null) }
            viewModelScope.launch(Dispatchers.Main.immediate) { speech.stopListening(); speech.stopSpeaking() }
        }
        platformExecutor.registerNetworkCallback(networkCallback)
        stopSpotter.start()
        viewModelScope.launch { repository.seedDefaultsIfEmpty() }
    }

    fun reportMicPermissionDenied() = stateMachine.halt(HaltReason.Error("Microphone permission denied. Allow mic access in Settings or type your command below."))

    fun startVoiceListening() {
        if (platformExecutor.checkIsInCall()) {
            _isInCall.value = true
            JarvisMetrics.recordSafetyEvent(JarvisMetrics.SafetyMetricKind.MUTED_IN_CALL, "none")
            stateMachine.halt(HaltReason.ActivePhoneCall)
            return
        }
        _isInCall.value = false
        cancelActiveJob()
        speech.playEarcon(EarconType.WAKE, settings.value.earconsEnabled)
        stateMachine.startListening()
        resetAutoSleepTimer()
        speech.startListening(
            onPartial = { partial -> if (!stopSpotter.onTranscriptFragment(partial) && spotterStatus.value.state != StopSpotterState.MUTED_IN_CALL) stateMachine.updateTranscript(partial) },
            onFinal = { finalText -> submitCommand(finalText) },
            onError = { err -> stateMachine.halt(HaltReason.Error(err)) }
        )
    }

    fun submitCommand(rawCommand: String, isSandboxContext: Boolean = false) {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return
        if (platformExecutor.checkIsInCall()) {
            _isInCall.value = true
            JarvisMetrics.recordSafetyEvent(JarvisMetrics.SafetyMetricKind.MUTED_IN_CALL, "none")
            stateMachine.halt(HaltReason.ActivePhoneCall, lastGoal = trimmed)
            return
        }
        _isInCall.value = false
        resetAutoSleepTimer()

        val startMs = SystemClock.elapsedRealtime()
        val epoch = circuitBreaker.advanceEpoch()
        val aliasRecords = aliases.value.map { ContactAliasRecord(it.alias, it.displayName, it.phoneNumber) }
        val macroRecords = macros.value.map { MacroRecord(it.triggerPhrase, it.targetCommand) }

        when (val local = LocalIntentRouter.route(trimmed, epoch, aliasRecords, macroRecords)) {
            LocalRouteResult.KillSwitch -> {
                triggerKillSwitch(JarvisMetrics.KillSwitchSource.COMMAND, startMs)
                logResult(trimmed, "System", "Cancelled", RiskTier.TIER_1_INSTANT, "Layer 0 (Kill-Switch)", startMs, epoch)
            }
            LocalRouteResult.ConfirmPending -> confirmPendingAction()
            is LocalRouteResult.Matched -> {
                val verdict = ActionSafetyGate.classify(
                    action = local.action,
                    currentPackage = platformExecutor.currentActivePackage(isSandboxContext),
                    isFlagSecure = isSandboxContext && _sandboxState.value.simulateFlagSecure,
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
            }
            LocalRouteResult.NeedsCloudBrain -> runCloudBrain(trimmed, isSandboxContext, startMs, epoch)
        }
    }

    fun triggerSandboxAction(commandLabel: String, action: JarvisAction, targetTag: String) {
        resetAutoSleepTimer()
        val startMs = SystemClock.elapsedRealtime()
        val epoch = circuitBreaker.advanceEpoch()
        val verdict = ActionSafetyGate.classify(
            action = action,
            currentPackage = context.packageName,
            nodeText = commandLabel,
            isFlagSecure = _sandboxState.value.simulateFlagSecure,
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
            executeActionInline(
                goal = pending.goal,
                action = pending.action,
                tier = pending.tier,
                routeLayer = "Confirmed Gate",
                startMs = SystemClock.elapsedRealtime(),
                epoch = circuitBreaker.getEpoch(),
                step = 1,
                totalSteps = 1,
                targetTag = null,
                targetBounds = (pending.action as? JarvisAction.TapNode)?.bounds,
                finishGoal = true
            )
        }
    }

    fun triggerKillSwitch(source: JarvisMetrics.KillSwitchSource = JarvisMetrics.KillSwitchSource.VIEWMODEL, startedAtMs: Long = JarvisMetrics.monotonicNowMs()) {
        speech.playEarcon(EarconType.HALT, settings.value.earconsEnabled)
        JarvisRuntimeHolder.requestKillSwitch()
        JarvisMetrics.recordKillSwitchSince(source, startedAtMs)
        _sandboxState.update { it.copy(highlightedTargetTag = null, lastSandboxStatus = "Stopped immediately by kill-switch.") }
    }

    fun dismissBanner() { stateMachine.returnToIdle() }
    fun setSandboxFlagSecure(enabled: Boolean) = _sandboxState.update { it.copy(simulateFlagSecure = enabled, lastSandboxStatus = if (enabled) "FLAG_SECURE simulation ON — automated taps will halt cleanly." else "FLAG_SECURE simulation OFF.") }
    fun updateSandboxNote(text: String) { _sandboxState.update { it.copy(noteText = text) } }
    fun resetSandboxItems() = _sandboxState.update { it.copy(practiceItemsCount = 5, lastSandboxStatus = "Practice items restored to 5.") }

    fun updateSettings(transform: (JarvisSettings) -> JarvisSettings) = preferences.update(transform)
    fun setSpeedPreset(preset: SpeedPreset) = preferences.update { it.copy(speedPreset = preset) }

    fun setOverlayHudEnabled(enabled: Boolean): JarvisOverlayService.OverlayControlResult {
        return if (enabled) {
            when (val result = JarvisOverlayService.start(context)) {
                JarvisOverlayService.OverlayControlResult.STARTED -> {
                    preferences.update { it.copy(overlayHudEnabled = true) }
                    result
                }
                else -> {
                    preferences.update { it.copy(overlayHudEnabled = false) }
                    result
                }
            }
        } else {
            preferences.update { it.copy(overlayHudEnabled = false) }
            JarvisOverlayService.stop(context)
        }
    }

    fun syncOverlayService() {
        val wantsOverlay = settings.value.overlayHudEnabled
        val hasPermission = Settings.canDrawOverlays(context)
        if (wantsOverlay && hasPermission && !overlayRunning.value) {
            JarvisOverlayService.start(context)
        } else if (!hasPermission && (wantsOverlay || overlayRunning.value)) {
            preferences.update { it.copy(overlayHudEnabled = false) }
            JarvisOverlayService.stop(context)
        }
        stopSpotter.refreshStatus()
    }
    fun saveMacro(triggerPhrase: String, targetCommand: String, description: String) = viewModelScope.launch { repository.saveMacro(triggerPhrase, targetCommand, description) }
    fun deleteMacro(id: Long) = viewModelScope.launch { repository.deleteMacro(id) }
    fun saveAlias(alias: String, displayName: String, phoneNumber: String) = viewModelScope.launch { repository.saveAlias(alias, displayName, phoneNumber) }
    fun deleteAlias(id: Long) = viewModelScope.launch { repository.deleteAlias(id) }
    fun toggleBlockedApp(app: BlockedAppEntity, blocked: Boolean) = viewModelScope.launch { repository.setBlockedApp(app, blocked) }
    fun clearAuditLogs() = viewModelScope.launch { repository.clearLogs() }
    fun clearLearnedIconLabels() = viewModelScope.launch { repository.clearIconLabelCache() }
    fun stopVisionCapture() = JarvisMediaProjectionService.stop(context)

    private fun runCloudBrain(goal: String, isSandboxContext: Boolean, startMs: Long, initialEpoch: Long) {
        if (!platformExecutor.checkIsOnline()) {
            _isOnline.value = false
            stateMachine.halt(HaltReason.NetworkOffline(lastStep = 1), lastGoal = goal)
            logResult(goal, "System", "Offline", RiskTier.TIER_1_INSTANT, "Layer 2 (Blocked Offline)", startMs, initialEpoch)
            return
        }
        cancelActiveJob()
        circuitBreaker.resetLoopState()
        val callbacks = CloudLoopCallbacks(
            packageName = context.packageName,
            settings = { settings.value },
            blockedPackages = { activeBlockedPackageSet() },
            simulateFlagSecure = { _sandboxState.value.simulateFlagSecure },
            sandboxSnapshot = { platformExecutor.sandboxSnapshot(_sandboxState.value) },
            recordTokenUsage = { tokens -> preferences.recordTokenUsage(tokens) },
            logResult = ::logResult,
            onNonInstantAction = { g, act, tier, prompt, layer, sMs, ep, bounds ->
                handleVerifiedAction(g, act, tier, prompt, layer, sMs, ep, null, bounds)
            },
            onExecuteInstantStep = { g, act, tier, layer, sMs, ep, step, total, bounds, finish ->
                executeActionInline(g, act, tier, layer, sMs, ep, step, total, null, bounds, finish)
            },
            findCachedIconLabel = { key -> repository.findCachedIconLabel(key)?.semanticLabel },
            isVisionFrameAvailable = { VisionSessionHolder.isActive() },
            resolveAppVersionCode = { pkg -> platformExecutor.resolveAppVersionCode(pkg) }
        )
        activeTaskJob = viewModelScope.launch {
            cloudTaskRunner.run(goal, isSandboxContext, startMs, initialEpoch, callbacks)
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
                    HaltReason.BlockedPackage(platformExecutor.currentActivePackage(targetTag != null))
                }
                stateMachine.halt(reason, lastGoal = goal)
                JarvisMetrics.recordSafetyEvent(JarvisMetrics.SafetyMetricKind.PROTECTED_WINDOW_BLOCKED, tier.name)
                _sandboxState.update { it.copy(lastSandboxStatus = spokenPrompt, highlightedTargetTag = null) }
                logResult(goal, "Safety Gate", "Blocked", tier, routeLayer, startMs, epoch, spokenPrompt)
            }
            RiskTier.TIER_3_EXPLICIT_CONFIRM -> {
                speech.playEarcon(EarconType.COUNTDOWN, settings.value.earconsEnabled)
                speech.speak(spokenPrompt, settings.value.speedPreset.speechRate, settings.value.whisperMode)
                stateMachine.awaitConfirmation(goal, action, tier, spokenPrompt, durationMs = 0L)
                JarvisMetrics.recordSafetyEvent(JarvisMetrics.SafetyMetricKind.TIER3_BLOCKED, tier.name)
                logResult(goal, "Safety Gate", "Awaiting Confirm", tier, routeLayer, startMs, epoch, spokenPrompt)
            }
            RiskTier.TIER_2_COUNTDOWN_3S -> {
                cancelActiveJob()
                speech.playEarcon(EarconType.COUNTDOWN, settings.value.earconsEnabled)
                speech.speak(spokenPrompt, settings.value.speedPreset.speechRate, settings.value.whisperMode)
                stateMachine.awaitConfirmation(goal, action, tier, spokenPrompt, durationMs = CONFIRM_COUNTDOWN_MS)
                JarvisMetrics.recordSafetyEvent(JarvisMetrics.SafetyMetricKind.TIER2_COUNTDOWN, tier.name)
                activeTaskJob = viewModelScope.launch {
                    var remaining = CONFIRM_COUNTDOWN_MS
                    while (remaining > 0L) {
                        delay(100L)
                        remaining = (remaining - 100L).coerceAtLeast(0L)
                        stateMachine.tickConfirmation(remaining)
                    }
                    val stillPending = stateMachine.consumePendingConfirmation() ?: return@launch
                    executeActionInline(
                        goal = stillPending.goal,
                        action = stillPending.action,
                        tier = stillPending.tier,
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
            }
            RiskTier.TIER_1_INSTANT -> {
                cancelActiveJob()
                activeTaskJob = viewModelScope.launch {
                    executeActionInline(goal, action, tier, routeLayer, startMs, epoch, 1, 1, targetTag, targetBounds, true)
                }
            }
        }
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
    ): ExecutionOutcome {
        stateMachine.beginExecuting(goal, action, step, totalSteps, targetBounds)
        if (targetTag != null) {
            _sandboxState.update { it.copy(highlightedTargetTag = targetTag) }
        }
        speech.playEarcon(EarconType.TAP, settings.value.earconsEnabled)
        delay(settings.value.speedPreset.focusRingMs)

        val outcome = platformExecutor.performAction(
            action = action,
            targetTag = targetTag,
            onSandboxUpdate = { transform -> _sandboxState.update(transform) }
        )
        val appLabel = platformExecutor.resolveAppLabel(action, targetTag)
        when (outcome) {
            is ExecutionOutcome.Succeeded -> {
                _sandboxState.update { it.copy(highlightedTargetTag = null, lastSandboxStatus = outcome.message) }
                _lastAssistantReply.value = outcome.message
                speech.speak(outcome.message, settings.value.speedPreset.speechRate, settings.value.whisperMode)
                logResult(goal, appLabel, "Done", tier, routeLayer, startMs, epoch, outcome.message)
                if (routeLayer.startsWith("Layer 1")) JarvisMetrics.recordLocalIntent(startMs, tier.name, JarvisMetrics.LocalIntentOutcome.DONE, !_isOnline.value)
                if (finishGoal) stateMachine.halt(HaltReason.Completed(outcome.message), lastGoal = goal)
            }
            is ExecutionOutcome.Failed -> {
                _sandboxState.update { it.copy(highlightedTargetTag = null, lastSandboxStatus = outcome.userMessage) }
                _lastAssistantReply.value = outcome.userMessage
                speech.speak(outcome.userMessage, settings.value.speedPreset.speechRate, settings.value.whisperMode)
                logResult(goal, appLabel, if (outcome.needsSetup) "Needs Setup" else "Failed", tier, routeLayer, startMs, epoch, outcome.userMessage)
                if (routeLayer.startsWith("Layer 1")) JarvisMetrics.recordLocalIntent(startMs, tier.name, JarvisMetrics.LocalIntentOutcome.FAILED, !_isOnline.value)
                stateMachine.halt(HaltReason.Error(outcome.userMessage), lastGoal = goal)
            }
        }
        return outcome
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
            repository.logAction(command, appLabel, outcome, tier.name, routeLayer, latency, epoch, detail)
        }
    }

    private fun activeBlockedPackageSet(): Set<String> {
        val dbBlocked = blockedApps.value
        return if (dbBlocked.isEmpty()) ActionSafetyGate.DEFAULT_BLOCKED_PACKAGES
        else dbBlocked.filter { it.isBlocked }.map { it.packageName }.toSet()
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

    override fun onCleared() {
        super.onCleared()
        cancelActiveJob()
        autoSleepJob?.cancel()
        stopSpotter.release()
        speech.release()
        platformExecutor.unregisterNetworkCallback(networkCallback)
    }
}
