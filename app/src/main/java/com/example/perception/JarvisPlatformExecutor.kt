package com.example.perception

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.example.core.model.HardwareCmd
import com.example.core.model.JarvisAction
import com.example.core.model.NavAction
import com.example.core.model.ScrollDir
import com.example.ui.SandboxUiState

private const val TAG = "JarvisPlatformExecutor"

/**
 * Typed outcome for every platform/sandbox action so failed gestures, missing permissions,
 * or unavailable hardware never masquerade as [com.example.core.model.HaltReason.Completed].
 */
sealed interface ExecutionOutcome {
    data class Succeeded(val message: String) : ExecutionOutcome
    data class Failed(
        val userMessage: String,
        val needsSetup: Boolean = false
    ) : ExecutionOutcome
}

internal data class PlatformDispatchHooks(
    val a11yConnected: Boolean,
    val performGlobalNav: (Int) -> Boolean,
    val performScroll: (ScrollDir) -> Boolean,
    val performTap: (Float, Float) -> Boolean,
    val setTextByLabel: (String, String) -> Boolean,
    val displaySizePx: () -> Pair<Int, Int>,
    val launchDialer: (String) -> Result<Unit>,
    val launchIntent: (JarvisAction.OpenIntent) -> Result<Unit>,
    val setTorchMode: (Boolean) -> Result<Unit>,
    val adjustVolume: (HardwareCmd) -> Result<Unit>,
    val readBatteryPercent: () -> Int?
)

/**
 * Executes verified [JarvisAction] commands against Android platform APIs and
 * the active [JarvisAccessibilityService], returning explicit [ExecutionOutcome] values.
 */
class JarvisPlatformExecutor(private val context: Context) {

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)

    fun performAction(
        action: JarvisAction,
        targetTag: String?,
        isSandboxContext: Boolean = targetTag != null,
        onSandboxUpdate: ((SandboxUiState) -> SandboxUiState) -> Unit
    ): ExecutionOutcome {
        if (targetTag != null) {
            return when (targetTag) {
                "sandbox_safe_btn" -> {
                    var nextCount = 0
                    onSandboxUpdate { state ->
                        nextCount = state.safeCounter + 1
                        state.copy(safeCounter = nextCount)
                    }
                    ExecutionOutcome.Succeeded("Counter incremented to $nextCount.")
                }
                "sandbox_tier2_btn" -> {
                    onSandboxUpdate { it.copy(sentMessages = it.sentMessages + 1) }
                    ExecutionOutcome.Succeeded("Test message sent to Mom after 3s safety countdown.")
                }
                "sandbox_tier3_btn" -> {
                    onSandboxUpdate { it.copy(practiceItemsCount = 0) }
                    ExecutionOutcome.Succeeded("All practice items cleared after explicit confirmation.")
                }
                else -> ExecutionOutcome.Failed("Unknown sandbox control: $targetTag.")
            }
        }

        val a11y = JarvisAccessibilityService.instance
        val hooks = PlatformDispatchHooks(
            a11yConnected = a11y != null,
            performGlobalNav = { nav -> a11y?.performGlobalNav(nav) == true },
            performScroll = { dir -> a11y?.performScroll(dir) == true },
            performTap = { x, y -> a11y?.performTap(x, y) == true },
            setTextByLabel = { label, text -> a11y?.setTextByNodeLabel(label, text) == true },
            displaySizePx = {
                val dm = context.resources.displayMetrics
                dm.widthPixels to dm.heightPixels
            },
            launchDialer = { phoneNumber ->
                runCatching {
                    val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneNumber")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(dialIntent)
                }.onFailure { e -> Log.w(TAG, "Failed to launch Emergency SOS dialer", e) }
            },
            launchIntent = { openAction -> launchIntentSafely(openAction) },
            setTorchMode = { wantOn -> toggleTorch(wantOn) },
            adjustVolume = { cmd -> adjustAudioVolume(cmd) },
            readBatteryPercent = { readBatteryPct() }
        )

        return dispatchAction(
            action = action,
            hooks = hooks,
            allowSandboxDraftFallback = isSandboxContext,
            onSandboxDraft = { text -> onSandboxUpdate { it.copy(noteText = text) } }
        )
    }

    fun resolveAppLabel(action: JarvisAction, targetTag: String?): String {
        if (targetTag != null) return "Practice Sandbox"
        return when (action) {
            is JarvisAction.OpenIntent -> formatAppLabel(action.label, action.uri)
            is JarvisAction.HardwareControl -> "Device Control"
            is JarvisAction.EmergencySos -> "Emergency SOS"
            is JarvisAction.Navigate -> "Navigation"
            is JarvisAction.Scroll -> "Screen"
            else -> "Jarvis"
        }
    }

    fun currentActivePackage(isSandboxContext: Boolean): String {
        if (isSandboxContext) return context.packageName
        return JarvisAccessibilityService.instance?.currentPackage().orEmpty()
    }

    fun resolveAppVersionCode(packageName: String): Long {
        if (packageName.isBlank()) return 0L
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        }.onFailure { e -> Log.w(TAG, "Version lookup skipped for $packageName: ${e.message}") }
            .getOrDefault(0L)
    }

    fun sandboxSnapshot(s: SandboxUiState): UiNodeSnapshot = UiNodeSnapshot(
        className = "android.widget.LinearLayout",
        children = listOf(
            UiNodeSnapshot("android.widget.Button", "safe_btn", "Safe Counter +1 (${s.safeCounter})", isClickable = true),
            UiNodeSnapshot("android.widget.Button", "tier2_btn", "Send Test Message to Mom", isClickable = true),
            UiNodeSnapshot("android.widget.Button", "tier3_btn", "Delete All Practice Items (${s.practiceItemsCount})", isClickable = true),
            UiNodeSnapshot("android.widget.EditText", "note_input", s.noteText.ifBlank { "Draft note" }, isEditable = true),
            UiNodeSnapshot("android.widget.Switch", "secure_toggle", "Simulate FLAG_SECURE (${s.simulateFlagSecure})", isClickable = true)
        )
    )

    fun checkIsOnline(): Boolean {
        val active = connectivityManager?.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun checkIsInCall(): Boolean {
        val mode = context.getSystemService(AudioManager::class.java)?.mode ?: AudioManager.MODE_NORMAL
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    fun registerNetworkCallback(callback: ConnectivityManager.NetworkCallback) {
        runCatching { connectivityManager?.registerDefaultNetworkCallback(callback) }
            .onFailure { e -> Log.w(TAG, "Network callback registration failed", e) }
    }

    fun unregisterNetworkCallback(callback: ConnectivityManager.NetworkCallback) {
        runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
            .onFailure { e -> Log.w(TAG, "Network callback unregister skipped", e) }
    }

    private fun toggleTorch(wantOn: Boolean): Result<Unit> = runCatching {
        val cameraManager = context.getSystemService(CameraManager::class.java)
            ?: error("Camera service unavailable")
        val id = cameraManager.cameraIdList.firstOrNull()
            ?: error("No camera flash available on this device")
        cameraManager.setTorchMode(id, wantOn)
    }.onFailure { e -> Log.w(TAG, "Flashlight toggle failed (wantOn=$wantOn)", e) }

    private fun adjustAudioVolume(cmd: HardwareCmd): Result<Unit> = runCatching {
        val audioManager = context.getSystemService(AudioManager::class.java)
            ?: error("Audio service unavailable")
        when (cmd) {
            HardwareCmd.VOLUME_UP ->
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            HardwareCmd.VOLUME_DOWN ->
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            HardwareCmd.VOLUME_MUTE ->
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            else -> error("Unsupported volume command: $cmd")
        }
    }.onFailure { e -> Log.w(TAG, "Volume command failed ($cmd)", e) }

    private fun readBatteryPct(): Int? {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.onFailure { e -> Log.w(TAG, "Battery readout failed", e) }.getOrNull() ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        return if (level >= 0 && scale > 0) (level * 100) / scale else null
    }

    private fun launchIntentSafely(action: JarvisAction.OpenIntent): Result<Unit> = runCatching {
        val spec = classifyLaunchUri(action.uri, action.packageName)
        val intent = when {
            spec.isAppLaunchScheme -> {
                val pkg = spec.packageName ?: error("Missing package name for app launch.")
                context.packageManager.getLaunchIntentForPackage(pkg)
                    ?: error("App not installed: $pkg")
            }
            spec.isIntentScheme -> {
                val parsed = Intent.parseUri(action.uri, Intent.URI_INTENT_SCHEME).apply {
                    selector = null
                    component = null
                    replaceExtras(null as Bundle?)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val pkg = spec.packageName ?: parsed.`package`
                if (parsed.data == null && (parsed.action.isNullOrBlank() || parsed.action == Intent.ACTION_VIEW) && !pkg.isNullOrBlank()) {
                    context.packageManager.getLaunchIntentForPackage(pkg) ?: parsed
                } else {
                    parsed
                }
            }
            action.uri.startsWith("android.settings.") ||
                action.uri.startsWith("android.intent.") ||
                action.uri.startsWith("android.media.") -> Intent(action.uri)
            action.uri.startsWith("tel:") -> Intent(Intent.ACTION_DIAL, Uri.parse(action.uri))
            else -> Intent(Intent.ACTION_VIEW, Uri.parse(action.uri))
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!spec.isAppLaunchScheme && !spec.isIntentScheme) {
                spec.packageName?.let { setPackage(it) }
            }
        }
        context.startActivity(intent)
    }.onFailure { e -> Log.w(TAG, "Failed to launch intent for ${formatAppLabel(action.label, action.uri)}", e) }

    internal data class LaunchUriSpec(
        val packageName: String?,
        val isIntentScheme: Boolean,
        val isAppLaunchScheme: Boolean
    )

    companion object {
        private val INTENT_PACKAGE_REGEX = Regex("(?:^|;)package=([A-Za-z0-9._]+)")
        private val KNOWN_PACKAGE_LABELS = mapOf(
            "com.google.android.youtube" to "YouTube",
            "com.whatsapp" to "WhatsApp",
            "com.android.chrome" to "Chrome",
            "com.google.android.apps.maps" to "Maps",
            "com.instagram.android" to "Instagram"
        )

        internal fun classifyLaunchUri(uri: String, explicitPackage: String? = null): LaunchUriSpec {
            val trimmed = uri.trim()
            val isApp = trimmed.startsWith("app://", ignoreCase = true)
            val isIntent = trimmed.startsWith("intent:", ignoreCase = true)
            val extractedPkg = when {
                !explicitPackage.isNullOrBlank() -> explicitPackage.trim()
                isApp -> trimmed.removePrefix("app://").substringBefore('/').trim().ifEmpty { null }
                isIntent -> INTENT_PACKAGE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                else -> null
            }
            return LaunchUriSpec(
                packageName = extractedPkg,
                isIntentScheme = isIntent,
                isAppLaunchScheme = isApp
            )
        }

        fun formatAppLabel(rawLabel: String, fallbackUri: String = ""): String {
            val label = rawLabel.trim()
            val looksRaw = label.isEmpty() ||
                label.startsWith("intent:", ignoreCase = true) ||
                label.startsWith("app://", ignoreCase = true) ||
                label.startsWith("http://", ignoreCase = true) ||
                label.startsWith("https://", ignoreCase = true) ||
                label.startsWith("android.", ignoreCase = true)
            if (!looksRaw) return label

            val pkg = classifyLaunchUri(label).packageName ?: classifyLaunchUri(fallbackUri).packageName
            if (!pkg.isNullOrBlank()) {
                KNOWN_PACKAGE_LABELS[pkg.lowercase()]?.let { return it }
                val tail = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
                if (tail.isNotBlank()) return tail
            }
            return "App"
        }

        internal fun dispatchAction(
            action: JarvisAction,
            hooks: PlatformDispatchHooks,
            allowSandboxDraftFallback: Boolean = false,
            onSandboxDraft: (String) -> Unit = {}
        ): ExecutionOutcome = when (action) {
            is JarvisAction.HardwareControl -> handleHardware(action.command, hooks)
            is JarvisAction.Navigate -> {
                if (!hooks.a11yConnected) {
                    ExecutionOutcome.Failed(
                        "Enable Accessibility in Caregiver Setup for ${action.summary}.",
                        needsSetup = true
                    )
                } else {
                    val navId = when (action.target) {
                        NavAction.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
                        NavAction.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
                        NavAction.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
                        NavAction.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                    }
                    if (hooks.performGlobalNav(navId)) {
                        ExecutionOutcome.Succeeded("Done: ${action.summary}.")
                    } else {
                        ExecutionOutcome.Failed("Could not complete ${action.summary}.")
                    }
                }
            }
            is JarvisAction.Scroll -> {
                if (!hooks.a11yConnected) {
                    ExecutionOutcome.Failed(
                        "Enable Accessibility in Caregiver Setup to scroll across apps.",
                        needsSetup = true
                    )
                } else if (hooks.performScroll(action.direction)) {
                    ExecutionOutcome.Succeeded("Scrolled ${action.direction.name.lowercase()}.")
                } else {
                    ExecutionOutcome.Failed("Could not scroll ${action.direction.name.lowercase()} on this screen.")
                }
            }
            is JarvisAction.OpenIntent -> {
                val displayLabel = formatAppLabel(action.label, action.uri)
                hooks.launchIntent(action).fold(
                    onSuccess = { ExecutionOutcome.Succeeded("Opened $displayLabel.") },
                    onFailure = { ExecutionOutcome.Failed("Could not open $displayLabel. Check that the app is installed.") }
                )
            }
            is JarvisAction.EmergencySos -> {
                val number = action.phoneNumber?.trim().orEmpty()
                if (number.isEmpty()) {
                    ExecutionOutcome.Failed(
                        "No emergency phone number configured for ${action.caregiverLabel}. Add a contact alias first.",
                        needsSetup = true
                    )
                } else {
                    hooks.launchDialer(number).fold(
                        onSuccess = { ExecutionOutcome.Succeeded("Opened dialer for ${action.caregiverLabel}.") },
                        onFailure = { ExecutionOutcome.Failed("Could not open dialer for ${action.caregiverLabel}.") }
                    )
                }
            }
            is JarvisAction.TypeText -> {
                if (hooks.a11yConnected) {
                    if (hooks.setTextByLabel(action.targetLabel, action.text)) {
                        ExecutionOutcome.Succeeded("Typed into ${action.targetLabel}.")
                    } else {
                        ExecutionOutcome.Failed("Could not find editable field '${action.targetLabel}'.")
                    }
                } else if (allowSandboxDraftFallback) {
                    onSandboxDraft(action.text)
                    ExecutionOutcome.Succeeded("Drafted note locally in Practice Sandbox.")
                } else {
                    ExecutionOutcome.Failed(
                        "Enable Accessibility in Caregiver Setup to type into ${action.targetLabel}.",
                        needsSetup = true
                    )
                }
            }
            is JarvisAction.TapNode -> {
                val bounds = action.bounds
                when {
                    !hooks.a11yConnected -> ExecutionOutcome.Failed(
                        "Enable Accessibility in Caregiver Setup to tap ${action.label}.",
                        needsSetup = true
                    )
                    bounds == null || !bounds.isValid -> ExecutionOutcome.Failed(
                        "Cannot tap ${action.label}: missing valid screen bounds."
                    )
                    hooks.performTap(bounds.centerX.toFloat(), bounds.centerY.toFloat()) ->
                        ExecutionOutcome.Succeeded("Tapped ${action.label}.")
                    else -> ExecutionOutcome.Failed("Tap gesture failed on ${action.label}.")
                }
            }
            is JarvisAction.TapCoord -> {
                if (!hooks.a11yConnected) {
                    ExecutionOutcome.Failed(
                        "Enable Accessibility in Caregiver Setup to tap this screen.",
                        needsSetup = true
                    )
                } else {
                    val (widthPx, heightPx) = hooks.displaySizePx()
                    if (widthPx <= 0 || heightPx <= 0) {
                        ExecutionOutcome.Failed("Display dimensions unavailable for tap.")
                    } else {
                        val x = (action.xNorm / 1000f) * widthPx
                        val y = (action.yNorm / 1000f) * heightPx
                        if (hooks.performTap(x, y)) {
                            ExecutionOutcome.Succeeded("Tapped ${action.reason}.")
                        } else {
                            ExecutionOutcome.Failed("Tap gesture failed on ${action.reason}.")
                        }
                    }
                }
            }
            is JarvisAction.InspectCrop ->
                ExecutionOutcome.Failed("Vision crop inspection is not available in this build yet.")
            is JarvisAction.Speak -> ExecutionOutcome.Succeeded(action.message)
        }

        private fun handleHardware(cmd: HardwareCmd, hooks: PlatformDispatchHooks): ExecutionOutcome = when (cmd) {
            HardwareCmd.TORCH_ON, HardwareCmd.TORCH_OFF -> {
                val wantOn = cmd == HardwareCmd.TORCH_ON
                hooks.setTorchMode(wantOn).fold(
                    onSuccess = {
                        ExecutionOutcome.Succeeded(if (wantOn) "Flashlight turned on." else "Flashlight turned off.")
                    },
                    onFailure = {
                        ExecutionOutcome.Failed(
                            if (wantOn) "Could not turn on flashlight on this device."
                            else "Could not turn off flashlight on this device."
                        )
                    }
                )
            }
            HardwareCmd.VOLUME_UP -> hooks.adjustVolume(cmd).fold(
                onSuccess = { ExecutionOutcome.Succeeded("Volume raised.") },
                onFailure = { ExecutionOutcome.Failed("Could not raise volume.") }
            )
            HardwareCmd.VOLUME_DOWN -> hooks.adjustVolume(cmd).fold(
                onSuccess = { ExecutionOutcome.Succeeded("Volume lowered.") },
                onFailure = { ExecutionOutcome.Failed("Could not lower volume.") }
            )
            HardwareCmd.VOLUME_MUTE -> hooks.adjustVolume(cmd).fold(
                onSuccess = { ExecutionOutcome.Succeeded("Audio muted.") },
                onFailure = { ExecutionOutcome.Failed("Could not mute audio.") }
            )
            HardwareCmd.BATTERY_STATUS -> {
                val pct = hooks.readBatteryPercent()
                if (pct != null) {
                    ExecutionOutcome.Succeeded("Battery is at $pct percent.")
                } else {
                    ExecutionOutcome.Failed("Battery level unavailable.")
                }
            }
            HardwareCmd.SPEAKER_ANSWER -> ExecutionOutcome.Failed(
                "Automatic speakerphone call answering is unavailable here. Answer incoming calls manually.",
                needsSetup = true
            )
        }
    }
}
