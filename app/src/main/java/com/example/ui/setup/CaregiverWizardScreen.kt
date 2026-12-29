package com.example.ui.setup

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.ui.theme.JarvisThemeExtras

private data class WizardPermissionState(
    val accessibilityEnabled: Boolean = false,
    val overlayEnabled: Boolean = false,
    val micGranted: Boolean = false,
    val batteryUnrestricted: Boolean = false
)

@Composable
fun CaregiverWizardScreen(
    overlayRunning: Boolean,
    onToggleOverlayHud: (Boolean) -> Unit,
    onSyncOverlay: () -> Unit,
    onBack: () -> Unit,
    onOpenSandbox: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val accents = JarvisThemeExtras.colors

    var permState by remember { mutableStateOf(readPermissions(context)) }
    var launchNotice by remember { mutableStateOf<String?>(null) }

    val openSettings: (Intent, String) -> Unit = { intent, label ->
        launchNotice = when (val result = SettingsIntentLauncher.launchSettingsSafely(context, intent, label)) {
            SettingsLaunchResult.OpenedPrimary -> null
            SettingsLaunchResult.OpenedFallback -> "Opened App Info instead — locate $label there."
            is SettingsLaunchResult.Failed -> result.userMessage
        }
    }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        permState = readPermissions(context)
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permState = readPermissions(context)
                launchNotice = null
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("wizard_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Home"
                    )
                }
                Text(
                    text = "Caregiver Setup",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            Text(
                text = "One-time 2-minute checklist. Each step turns emerald automatically when Android reports the permission active.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            launchNotice?.let { notice ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, accents.confirmStop),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wizard_settings_error_banner")
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodyMedium,
                        color = accents.confirmStop,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            WizardStepCard(
                stepNumber = 1,
                title = "Allow Restricted Settings",
                description = "For sideloaded APKs on Android 13+, open App Info → 3-dot menu → Allow restricted settings.",
                isComplete = permState.accessibilityEnabled,
                actionLabel = "Open App Info",
                onAction = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    openSettings(intent, "App Info")
                },
                testTag = "wizard_step1_button"
            )

            WizardStepCard(
                stepNumber = 2,
                title = "Enable Accessibility Control",
                description = "Lets Jarvis read screen button labels locally and execute your approved taps and scrolls.",
                isComplete = permState.accessibilityEnabled,
                actionLabel = "Accessibility Settings",
                onAction = {
                    openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "Accessibility Settings")
                },
                testTag = "wizard_step2_button"
            )

            WizardStepCard(
                stepNumber = 3,
                title = "Floating HUD & Microphone",
                description = when {
                    permState.overlayEnabled && overlayRunning ->
                        "Floating HUD is active over other apps. Microphone access enables hands-free commands."
                    permState.overlayEnabled ->
                        "Overlay permission granted. Launch the floating HUD to show the slim pill and STOP brake."
                    else ->
                        "Enables the non-blocking top pill HUD and microphone access for hands-free commands."
                },
                isComplete = permState.overlayEnabled && permState.micGranted,
                actionLabel = when {
                    !permState.micGranted -> "Grant Microphone"
                    permState.overlayEnabled && overlayRunning -> "Stop Floating HUD"
                    permState.overlayEnabled -> "Launch Floating HUD"
                    else -> "Overlay Settings"
                },
                onAction = {
                    when {
                        !permState.micGranted -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        permState.overlayEnabled -> onToggleOverlayHud(!overlayRunning)
                        else -> {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            openSettings(intent, "Overlay Settings")
                        }
                    }
                },
                secondaryActionLabel = when {
                    !permState.micGranted && !permState.overlayEnabled -> "Overlay Settings"
                    !permState.micGranted && permState.overlayEnabled ->
                        if (overlayRunning) "Stop HUD" else "Launch HUD"
                    else -> null
                },
                onSecondaryAction = {
                    if (permState.overlayEnabled) {
                        onToggleOverlayHud(!overlayRunning)
                    } else {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        openSettings(intent, "Overlay Settings")
                    }
                },
                testTag = "wizard_step3_button"
            )

            WizardStepCard(
                stepNumber = 4,
                title = "Battery Keep-Alive & AI Ready",
                description = "Prevents OEM battery killers from halting Jarvis. Gemini AI runs securely via Firebase AI Logic with no API key.",
                isComplete = permState.batteryUnrestricted,
                actionLabel = "Unrestricted Battery",
                onAction = {
                    openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), "Battery Settings")
                },
                testTag = "wizard_step4_button"
            )

            OemKeepAliveChecklistCard(
                isVivoDevice = remember { isVivoOrIqooDevice() }
            )

            Button(
                onClick = onOpenSandbox,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accents.listening,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wizard_launch_sandbox_button")
            ) {
                Text("Test in Practice Sandbox")
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun WizardStepCard(
    stepNumber: Int,
    title: String,
    description: String,
    isComplete: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    testTag: String,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null
) {
    val accents = JarvisThemeExtras.colors
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (isComplete) accents.done else accents.hairlineBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isComplete) accents.done else accents.surfaceElevated,
                    modifier = Modifier.size(32.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isComplete) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Completed",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Text(
                                text = stepNumber.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag(testTag)
                ) {
                    Text(actionLabel)
                    Spacer(Modifier.size(6.dp))
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    OutlinedButton(
                        onClick = onSecondaryAction,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(secondaryActionLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun OemKeepAliveChecklistCard(
    isVivoDevice: Boolean
) {
    val accents = JarvisThemeExtras.colors
    var expanded by remember(isVivoDevice) { mutableStateOf(isVivoDevice) }
    val steps = remember {
        listOf(
            "App Info → 3-dot menu → Allow restricted settings (Android 13+).",
            "Settings → Apps → Jarvis → Autostart = ON.",
            "App Info → Battery → Unrestricted.",
            "Settings → Battery → Background power consumption management → Don't restrict.",
            "Recents switcher → Jarvis card dropdown → Lock so Clear All keeps Accessibility active.",
            "iManager → App Manager / Trustlist → whitelist Jarvis (+ overlay & notifications)."
        )
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (isVivoDevice) accents.acting else accents.hairlineBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wizard_oem_keepalive_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        onClickLabel = if (expanded) "Collapse OEM keep-alive checklist" else "Expand OEM keep-alive checklist"
                    ) { expanded = !expanded }
                    .padding(vertical = 8.dp)
                    .testTag("wizard_oem_keepalive_toggle")
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isVivoDevice) {
                            "Vivo FuntouchOS Keep-Alive (6 steps)"
                        } else {
                            "Vivo FuntouchOS & OEM Keep-Alive"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isVivoDevice) {
                            "Detected Vivo/iQOO device — complete all 6 steps to prevent overnight kills."
                        } else {
                            "Pixel only needs Unrestricted Battery; tap to view Vivo FuntouchOS steps."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse checklist" else "Expand checklist",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    steps.forEachIndexed { index, step ->
                        Text(
                            text = "${index + 1}. $step",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

private fun isVivoOrIqooDevice(): Boolean {
    val manufacturer = Build.MANUFACTURER.orEmpty()
    val brand = Build.BRAND.orEmpty()
    return manufacturer.equals("vivo", ignoreCase = true) ||
        brand.equals("vivo", ignoreCase = true) ||
        brand.equals("iqoo", ignoreCase = true)
}

private fun readPermissions(context: Context): WizardPermissionState {
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ).orEmpty()
    val a11yEnabled = enabledServices.contains(context.packageName, ignoreCase = true)
    val overlay = Settings.canDrawOverlays(context)
    val mic = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
    val pm = context.getSystemService(PowerManager::class.java)
    val unrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    return WizardPermissionState(
        accessibilityEnabled = a11yEnabled,
        overlayEnabled = overlay,
        micGranted = mic,
        batteryUnrestricted = unrestricted
    )
}
