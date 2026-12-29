package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.model.HaltReason
import com.example.core.model.JarvisAction
import com.example.core.state.JarvisState
import com.example.ui.audit.ActivityLogScreen
import com.example.ui.home.HomeScreen
import com.example.ui.hud.JarvisTopPillHud
import com.example.ui.sandbox.PracticeSandboxScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.setup.CaregiverWizardScreen
import com.example.ui.theme.JarvisTheme
import com.example.voice.JarvisSpeechAndEarcon
import kotlinx.coroutines.delay

private enum class JarvisRoute(
    val label: String,
    val selectedIcon: ImageVector? = null,
    val unselectedIcon: ImageVector? = null
) {
    HOME("Home", Icons.Rounded.GraphicEq, Icons.Outlined.GraphicEq),
    ACTIVITY("Activity", Icons.Rounded.History, Icons.Outlined.History),
    SETTINGS("Settings", Icons.Rounded.Settings, Icons.Outlined.Settings),
    SANDBOX("Sandbox"),
    WIZARD("Setup")
}

private val PRIMARY_TABS = listOf(JarvisRoute.HOME, JarvisRoute.ACTIVITY, JarvisRoute.SETTINGS)

@Composable
fun JarvisApp(
    viewModel: JarvisViewModel = viewModel()
) {
    val jarvisState by viewModel.jarvisState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val isInCall by viewModel.isInCall.collectAsStateWithLifecycle()
    val a11yConnected by viewModel.accessibilityConnected.collectAsStateWithLifecycle()
    val overlayRunning by viewModel.overlayRunning.collectAsStateWithLifecycle()
    val spotterStatus by viewModel.spotterStatus.collectAsStateWithLifecycle()
    val visionSessionState by viewModel.visionSessionState.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val macros by viewModel.macros.collectAsStateWithLifecycle()
    val aliases by viewModel.aliases.collectAsStateWithLifecycle()
    val blockedApps by viewModel.blockedApps.collectAsStateWithLifecycle()
    val sandboxState by viewModel.sandboxState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.setOverlayHudEnabled(true)
    }

    val requestToggleOverlayHud: (Boolean) -> Unit = { enabled ->
        if (enabled) {
            val hasNotifPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            if (JarvisSpeechAndEarcon.shouldRequestPostNotifications(Build.VERSION.SDK_INT, hasNotifPerm)) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.setOverlayHudEnabled(true)
            }
        } else {
            viewModel.setOverlayHudEnabled(false)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.syncOverlayService()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var currentRoute by rememberSaveable { mutableStateOf(JarvisRoute.HOME) }
    val showPrimaryNav = currentRoute in PRIMARY_TABS

    LaunchedEffect(jarvisState, currentRoute) {
        val halted = jarvisState as? JarvisState.Halted
        if (halted?.reason is HaltReason.Completed) {
            if (currentRoute != JarvisRoute.HOME) {
                viewModel.dismissBanner()
            } else {
                delay(4_000L)
                viewModel.dismissBanner()
            }
        }
    }

    JarvisTheme(darkTheme = settings.darkTheme) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 600.dp

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                bottomBar = {
                    if (showPrimaryNav && !useNavRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            PRIMARY_TABS.forEach { tab ->
                                val selected = currentRoute == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentRoute = tab },
                                    icon = {
                                        Icon(
                                            imageVector = (if (selected) tab.selectedIcon else tab.unselectedIcon) ?: Icons.Rounded.GraphicEq,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (showPrimaryNav && useNavRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            PRIMARY_TABS.forEach { tab ->
                                val selected = currentRoute == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentRoute = tab },
                                    icon = {
                                        Icon(
                                            imageVector = (if (selected) tab.selectedIcon else tab.unselectedIcon) ?: Icons.Rounded.GraphicEq,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label) },
                                    modifier = Modifier.testTag("rail_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                    ) {
                        JarvisTopPillHud(
                            state = jarvisState,
                            isOnline = isOnline,
                            isInCall = isInCall,
                            onStop = viewModel::triggerKillSwitch,
                            onConfirm = viewModel::confirmPendingAction,
                            onDismiss = viewModel::dismissBanner,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                        )

                        when (currentRoute) {
                            JarvisRoute.HOME -> HomeScreen(
                                jarvisState = jarvisState,
                                settings = settings,
                                isOnline = isOnline,
                                isInCall = isInCall,
                                accessibilityConnected = a11yConnected,
                                onStartVoice = viewModel::startVoiceListening,
                                onMicPermissionDenied = viewModel::reportMicPermissionDenied,
                                onSubmitCommand = { cmd -> viewModel.submitCommand(cmd, isSandboxContext = false) },
                                onStop = viewModel::triggerKillSwitch,
                                onOpenSandbox = { currentRoute = JarvisRoute.SANDBOX },
                                onOpenWizard = { currentRoute = JarvisRoute.WIZARD },
                                modifier = Modifier.weight(1f)
                            )

                            JarvisRoute.ACTIVITY -> ActivityLogScreen(
                                logs = auditLogs,
                                macros = macros,
                                aliases = aliases,
                                onRunCommand = { cmd ->
                                    viewModel.submitCommand(cmd, isSandboxContext = false)
                                },
                                onSaveMacro = viewModel::saveMacro,
                                onDeleteMacro = viewModel::deleteMacro,
                                onSaveAlias = viewModel::saveAlias,
                                onDeleteAlias = viewModel::deleteAlias,
                                onClearLogs = viewModel::clearAuditLogs,
                                modifier = Modifier.weight(1f)
                            )

                            JarvisRoute.SETTINGS -> SettingsScreen(
                                settings = settings,
                                overlayRunning = overlayRunning,
                                spotterStatus = spotterStatus,
                                visionSessionState = visionSessionState,
                                blockedApps = blockedApps,
                                onUpdateSettings = viewModel::updateSettings,
                                onSelectSpeed = viewModel::setSpeedPreset,
                                onToggleOverlayHud = requestToggleOverlayHud,
                                onSyncOverlay = viewModel::syncOverlayService,
                                onStopVisionCapture = viewModel::stopVisionCapture,
                                onClearIconCache = viewModel::clearLearnedIconLabels,
                                onToggleBlockedApp = viewModel::toggleBlockedApp,
                                onOpenWizard = { currentRoute = JarvisRoute.WIZARD },
                                modifier = Modifier.weight(1f)
                            )

                            JarvisRoute.SANDBOX -> PracticeSandboxScreen(
                                state = sandboxState,
                                onBack = { currentRoute = JarvisRoute.HOME },
                                onSafeCounterTap = {
                                    viewModel.triggerSandboxAction(
                                        commandLabel = "Safe Counter +1",
                                        action = JarvisAction.TapNode(nodeId = 1, label = "Safe Counter +1", epoch = 1L),
                                        targetTag = "sandbox_safe_btn"
                                    )
                                },
                                onTier2SendTap = {
                                    viewModel.triggerSandboxAction(
                                        commandLabel = "Send Test Message to Mom",
                                        action = JarvisAction.TapNode(nodeId = 2, label = "Send Test Message to Mom", epoch = 1L),
                                        targetTag = "sandbox_tier2_btn"
                                    )
                                },
                                onTier3DeleteTap = {
                                    viewModel.triggerSandboxAction(
                                        commandLabel = "Delete All Practice Items",
                                        action = JarvisAction.TapNode(nodeId = 3, label = "Delete All Practice Items", epoch = 1L),
                                        targetTag = "sandbox_tier3_btn"
                                    )
                                },
                                onToggleFlagSecure = viewModel::setSandboxFlagSecure,
                                onNoteChange = viewModel::updateSandboxNote,
                                onResetItems = viewModel::resetSandboxItems,
                                modifier = Modifier.weight(1f)
                            )

                            JarvisRoute.WIZARD -> CaregiverWizardScreen(
                                overlayRunning = overlayRunning,
                                onToggleOverlayHud = requestToggleOverlayHud,
                                onSyncOverlay = viewModel::syncOverlayService,
                                onBack = { currentRoute = JarvisRoute.HOME },
                                onOpenSandbox = { currentRoute = JarvisRoute.SANDBOX },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
