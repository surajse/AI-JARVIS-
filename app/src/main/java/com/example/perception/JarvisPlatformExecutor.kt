package com.example.perception

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import com.example.core.model.HardwareCmd
import com.example.core.model.JarvisAction
import com.example.core.model.NavAction
import com.example.ui.SandboxUiState

/**
 * Executes verified [JarvisAction] commands against Android platform APIs and
 * the active [JarvisAccessibilityService], keeping [com.example.ui.JarvisViewModel] concise.
 */
class JarvisPlatformExecutor(private val context: Context) {

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)

    fun performAction(
        action: JarvisAction,
        targetTag: String?,
        onSandboxUpdate: ((SandboxUiState) -> SandboxUiState) -> Unit
    ): String {
        if (targetTag != null) {
            return when (targetTag) {
                "sandbox_safe_btn" -> {
                    var nextCount = 0
                    onSandboxUpdate { state ->
                        nextCount = state.safeCounter + 1
                        state.copy(safeCounter = nextCount)
                    }
                    "Counter incremented to $nextCount."
                }
                "sandbox_tier2_btn" -> {
                    onSandboxUpdate { it.copy(sentMessages = it.sentMessages + 1) }
                    "Test message sent to Mom after 3s safety countdown."
                }
                "sandbox_tier3_btn" -> {
                    onSandboxUpdate { it.copy(practiceItemsCount = 0) }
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
                    NavAction.BACK -> a11y?.performGlobalNav(AccessibilityService.GLOBAL_ACTION_BACK)
                    NavAction.HOME -> a11y?.performGlobalNav(AccessibilityService.GLOBAL_ACTION_HOME)
                    NavAction.RECENTS -> a11y?.performGlobalNav(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    NavAction.NOTIFICATIONS -> a11y?.performGlobalNav(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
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
                    onSandboxUpdate { it.copy(noteText = action.text) }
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

    fun resolveAppLabel(action: JarvisAction, targetTag: String?): String {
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

    fun currentActivePackage(isSandboxContext: Boolean): String {
        if (isSandboxContext) return context.packageName
        return JarvisAccessibilityService.instance?.currentPackage().orEmpty()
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
    }

    fun unregisterNetworkCallback(callback: ConnectivityManager.NetworkCallback) {
        runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
    }

    private fun handleHardwareCommand(cmd: HardwareCmd): String = when (cmd) {
        HardwareCmd.TORCH_ON, HardwareCmd.TORCH_OFF -> {
            val wantOn = cmd == HardwareCmd.TORCH_ON
            val cameraManager = context.getSystemService(CameraManager::class.java)
            val id = runCatching { cameraManager?.cameraIdList?.firstOrNull() }.getOrNull()
            if (id != null) {
                runCatching { cameraManager.setTorchMode(id, wantOn) }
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

    private fun launchIntentSafely(action: JarvisAction.OpenIntent): String {
        val intent = when {
            action.uri.startsWith("android.settings.") ||
                action.uri.startsWith("android.intent.") ||
                action.uri.startsWith("android.media.") -> Intent(action.uri)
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
}
