package com.example.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.BlockedAppEntity
import com.example.data.JarvisSettings
import com.example.data.SpeedPreset
import com.example.perception.VisionSessionState
import com.example.ui.setup.SettingsIntentLauncher
import com.example.ui.setup.SettingsLaunchResult
import com.example.ui.theme.JarvisThemeExtras
import com.example.voice.StopSpotterState
import com.example.voice.StopSpotterStatus

@Composable
fun SettingsScreen(
    settings: JarvisSettings,
    overlayRunning: Boolean,
    spotterStatus: StopSpotterStatus,
    visionSessionState: VisionSessionState,
    blockedApps: List<BlockedAppEntity>,
    onUpdateSettings: ((JarvisSettings) -> JarvisSettings) -> Unit,
    onSelectSpeed: (SpeedPreset) -> Unit,
    onToggleOverlayHud: (Boolean) -> Unit,
    onSyncOverlay: () -> Unit,
    onStopVisionCapture: () -> Unit,
    onClearIconCache: () -> Unit,
    onToggleBlockedApp: (BlockedAppEntity, Boolean) -> Unit,
    onOpenWizard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accents = JarvisThemeExtras.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var canDrawOverlays by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var overlayLaunchNotice by remember { mutableStateOf<String?>(null) }
    var iconCacheNotice by remember { mutableStateOf<String?>(null) }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { onSyncOverlay() }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canDrawOverlays = Settings.canDrawOverlays(context)
                overlayLaunchNotice = null
                onSyncOverlay()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )

            // Appearance & Speed
            SettingsSectionCard("Appearance & Pace") {
                ToggleRow(
                    title = "Obsidian Dark Theme",
                    subtitle = "OLED battery-saving dark canvas. Off uses Warm Paper Light.",
                    checked = settings.darkTheme,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(darkTheme = checked) } },
                    testTag = "settings_dark_theme_switch"
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Voice & Focus Ring Speed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SpeedPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = settings.speedPreset == preset,
                                onClick = { onSelectSpeed(preset) },
                                label = { Text(preset.label, maxLines = 1, softWrap = false) },
                                modifier = Modifier.testTag("settings_speed_${preset.name.lowercase()}")
                            )
                        }
                    }
                }
            }

            // Floating Cross-App HUD
            SettingsSectionCard("Floating Cross-App HUD") {
                val statusText = when {
                    !canDrawOverlays -> "Overlay permission required to draw the top pill and STOP brake."
                    overlayRunning -> "Active over other apps. Tap STOP anytime during execution."
                    else -> "Stopped. Enable to show the non-focusable pill over other apps."
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = when {
                        !canDrawOverlays -> accents.acting
                        overlayRunning -> accents.done
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (canDrawOverlays) {
                    ToggleRow(
                        title = "Cross-App Floating Pill",
                        subtitle = if (overlayRunning) "Service running" else "Service stopped",
                        checked = overlayRunning || settings.overlayHudEnabled,
                        onCheckedChange = onToggleOverlayHud,
                        testTag = "settings_overlay_hud_switch"
                    )
                } else {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            overlayLaunchNotice = when (
                                val result = SettingsIntentLauncher.launchSettingsSafely(context, intent, "Overlay Settings")
                            ) {
                                SettingsLaunchResult.OpenedPrimary -> null
                                SettingsLaunchResult.OpenedFallback -> "Opened App Info instead — locate Overlay Settings there."
                                is SettingsLaunchResult.Failed -> result.userMessage
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_grant_overlay_button")
                    ) {
                        Text("Grant Overlay Permission")
                    }
                    overlayLaunchNotice?.let { notice ->
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelSmall,
                            color = accents.confirmStop,
                            modifier = Modifier.testTag("settings_overlay_error_text")
                        )
                    }
                }
            }

            // Voice Kill-Switch & Hardware AEC Spotter
            SettingsSectionCard("Voice Kill-Switch & AEC Spotter") {
                val stateLabel = when (spotterStatus.state) {
                    StopSpotterState.LISTENING -> "Active · listening for local kill-words"
                    StopSpotterState.MUTED_IN_CALL -> "Paused · muted during active phone call"
                    StopSpotterState.NEEDS_MIC_PERMISSION -> "Microphone permission required"
                    StopSpotterState.AUDIO_UNAVAILABLE -> "Audio input unavailable on this device"
                    StopSpotterState.NO_PCM_MODEL -> "Transcript kill-switch ready · awaiting PCM model"
                    StopSpotterState.STOPPED -> "Stopped"
                }
                Text(
                    text = stateLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = when (spotterStatus.state) {
                        StopSpotterState.LISTENING -> accents.done
                        StopSpotterState.MUTED_IN_CALL,
                        StopSpotterState.NEEDS_MIC_PERMISSION,
                        StopSpotterState.AUDIO_UNAVAILABLE -> accents.acting
                        StopSpotterState.NO_PCM_MODEL,
                        StopSpotterState.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.testTag("settings_spotter_state_text")
                )
                val aecLabel = when {
                    spotterStatus.aecAttached -> "Hardware AEC: Available & attached"
                    spotterStatus.aecAvailable -> "Hardware AEC: Available (standby)"
                    else -> "Hardware AEC: Unavailable on this device"
                }
                Text(
                    text = aecLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Detector: ${spotterStatus.detectorName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                spotterStatus.lastKillLatencyMs?.let { latencyMs ->
                    Text(
                        text = "Last local kill-switch latency: ${latencyMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = accents.done
                    )
                }
                if (!spotterStatus.hasMicPermission) {
                    OutlinedButton(
                        onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_grant_mic_button")
                    ) {
                        Text("Grant Microphone Permission")
                    }
                }
            }

            // Stage 3 Vision Fallback & Learned Icon Cache
            SettingsSectionCard("Vision Fallback & Icon Cache") {
                val visionLabel = when (visionSessionState) {
                    VisionSessionState.Active -> "Active for current session (RAM only, zero disk writes)"
                    VisionSessionState.AwaitingConsent -> "Awaiting screen-capture approval"
                    VisionSessionState.StoppedBySystem -> "Stopped by OS / screen lock (re-prompts only if needed)"
                    VisionSessionState.Denied -> "Declined — running Accessibility DOM only"
                    VisionSessionState.Idle -> "Off · prompts only when Accessibility DOM is sparse"
                }
                Text(
                    text = visionLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (visionSessionState == VisionSessionState.Active) accents.done else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("settings_vision_state_text")
                )
                if (visionSessionState == VisionSessionState.Active) {
                    OutlinedButton(
                        onClick = onStopVisionCapture,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("settings_stop_vision_button")
                    ) {
                        Text("Stop Sharing Screen")
                    }
                }
                OutlinedButton(
                    onClick = {
                        onClearIconCache()
                        iconCacheNotice = "Cleared locally cached icon labels."
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("settings_clear_icon_cache_button")
                ) {
                    Text("Clear Learned Icon Labels")
                }
                iconCacheNotice?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = accents.done,
                        modifier = Modifier.testTag("settings_icon_cache_notice_text")
                    )
                }
            }

            // Safety & Audio Feedback
            SettingsSectionCard("Safety & Feedback") {
                ToggleRow(
                    title = "Safe Mode (Block Payments)",
                    subtitle = "Deterministically blocks UPI and financial taps inside Safety Gate.",
                    checked = settings.safeModeEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(safeModeEnabled = checked) } },
                    testTag = "settings_safe_mode_switch"
                )
                ToggleRow(
                    title = "90s Silence Auto-Sleep",
                    subtitle = "Returns to offline ₹0 standby after 90 seconds of silence.",
                    checked = settings.autoSleepEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(autoSleepEnabled = checked) } },
                    testTag = "settings_autosleep_switch"
                )
                ToggleRow(
                    title = "Audio Earcons",
                    subtitle = "Subtle 80ms wooden wake chime, tap tick, and descending halt tone.",
                    checked = settings.earconsEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(earconsEnabled = checked) } },
                    testTag = "settings_earcons_switch"
                )
                ToggleRow(
                    title = "Whisper Quiet Mode",
                    subtitle = "Softens voice replies for shared bedrooms and night use.",
                    checked = settings.whisperMode,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(whisperMode = checked) } },
                    testTag = "settings_whisper_switch"
                )
                ToggleRow(
                    title = "Haptic Vibration",
                    subtitle = "Default off to prevent rattling on bed or wheelchair mounts.",
                    checked = settings.hapticsEnabled,
                    onCheckedChange = { checked -> onUpdateSettings { it.copy(hapticsEnabled = checked) } },
                    testTag = "settings_haptics_switch"
                )
            }

            // Daily Token Cap
            SettingsSectionCard("Daily AI Token Cap") {
                val caps = listOf(20_000, 50_000, 100_000)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    caps.forEach { cap ->
                        FilterChip(
                            selected = settings.dailyTokenCap == cap,
                            onClick = { onUpdateSettings { it.copy(dailyTokenCap = cap) } },
                            label = { Text("${cap / 1000}k") },
                            modifier = Modifier.testTag("settings_cap_${cap / 1000}k")
                        )
                    }
                }
                Text(
                    text = "Used today: ${settings.tokensUsedToday} tokens. Local intents stay free forever.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Protected Apps Exclusion List
            SettingsSectionCard("Protected Apps (Never Tap)") {
                blockedApps.forEach { app ->
                    ToggleRow(
                        title = app.displayName,
                        subtitle = app.packageName,
                        checked = app.isBlocked,
                        onCheckedChange = { blocked -> onToggleBlockedApp(app, blocked) },
                        testTag = "settings_block_${app.displayName.lowercase().replace(" ", "_")}"
                    )
                }
            }

            OutlinedButton(
                onClick = onOpenWizard,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_open_wizard_button")
            ) {
                Text("Open Caregiver 4-Step Setup")
            }

            // Privacy & Medical Disclaimer
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, accents.hairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "PRIVACY & SAFETY BOUNDARY",
                        style = MaterialTheme.typography.labelMedium,
                        color = accents.done
                    )
                    Text(
                        text = "All audit logs, contact aliases, and icon caches stay locally on this device. Zero screenshots or audio frames are persisted in the cloud.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "AI Jarvis Harness is an assistive automation tool, not a certified medical device. Always keep a backup emergency contact method available.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, JarvisThemeExtras.colors.hairlineBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
