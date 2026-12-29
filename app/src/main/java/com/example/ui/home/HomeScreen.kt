package com.example.ui.home

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.model.HaltReason
import com.example.core.state.JarvisState
import com.example.data.JarvisSettings
import com.example.ui.theme.JarvisThemeExtras
import com.example.voice.JarvisSpeechAndEarcon
import com.example.voice.VoiceStartDecision
import kotlinx.coroutines.delay

private val EXAMPLE_SETS = listOf(
    listOf("Check battery", "Turn flashlight on", "Call Papa on speaker"),
    listOf("Open YouTube and play Arijit Singh", "Scroll down", "Stop"),
    listOf("Explain this screen?", "Mute volume", "Emergency SOS")
)

@Composable
fun HomeScreen(
    jarvisState: JarvisState,
    settings: JarvisSettings,
    isOnline: Boolean,
    isInCall: Boolean,
    accessibilityConnected: Boolean,
    onStartVoice: () -> Unit,
    onMicPermissionDenied: () -> Unit,
    onSubmitCommand: (String) -> Unit,
    onStop: () -> Unit,
    onOpenSandbox: () -> Unit,
    onOpenWizard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accents = JarvisThemeExtras.colors
    val context = LocalContext.current
    var commandText by remember { mutableStateOf("") }
    var exampleSetIndex by remember { mutableIntStateOf(0) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartVoice()
        } else {
            onMicPermissionDenied()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(5_000L)
            exampleSetIndex = (exampleSetIndex + 1) % EXAMPLE_SETS.size
        }
    }

    val isActive = jarvisState !is JarvisState.Idle && jarvisState !is JarvisState.Halted
    val ringColor = when (jarvisState) {
        is JarvisState.Listening -> accents.listening
        is JarvisState.Observing, is JarvisState.Executing -> accents.acting
        is JarvisState.AwaitingConfirmation -> accents.confirmStop
        is JarvisState.Halted -> if (jarvisState.reason is HaltReason.Completed) accents.done else accents.confirmStop
        is JarvisState.Idle -> when {
            isInCall -> accents.confirmStop
            !isOnline -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> accents.listening
        }
    }

    val statusLine = when (jarvisState) {
        is JarvisState.Idle -> when {
            isInCall -> "Muted · Active Phone Call"
            !isOnline -> "Offline · Local Commands Ready"
            else -> "Ready · Say \"Hey Jarvis\""
        }
        is JarvisState.Listening -> "Listening…"
        is JarvisState.Observing -> "Observing screen…"
        is JarvisState.Executing -> jarvisState.action.summary
        is JarvisState.AwaitingConfirmation -> "Confirm action · Say Stop to cancel"
        is JarvisState.Halted -> if (jarvisState.reason is HaltReason.Completed) "Verified done" else "Paused safely"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .size(220.dp)
                .clip(CircleShape)
                .clickable(
                    onClick = {
                        if (isActive) {
                            onStop()
                        } else {
                            val hasMic = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            when (JarvisSpeechAndEarcon.decideVoiceStart(hasMic, isInCall)) {
                                VoiceStartDecision.START -> onStartVoice()
                                VoiceStartDecision.BLOCKED_IN_CALL -> onStartVoice()
                                VoiceStartDecision.NEEDS_MIC_PERMISSION ->
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    }
                )
                .semantics {
                    contentDescription = if (isActive) "Stop Jarvis" else "Start listening"
                }
                .testTag("home_voice_ring_button"),
            contentAlignment = Alignment.Center
        ) {
            BreathingRingCanvas(
                accentColor = ringColor,
                isActive = isActive,
                borderColor = accents.hairlineBorder
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, ringColor.copy(alpha = 0.55f)),
                modifier = Modifier.size(92.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isActive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = null,
                        tint = ringColor,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = statusLine,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (accessibilityConnected) {
                "Accessibility linked · Zero-hesitation Tier 1"
            } else {
                "Local router ready · Link Accessibility in Setup"
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(24.dp))

        OutlinedTextField(
            value = commandText,
            onValueChange = { commandText = it },
            placeholder = {
                Text(
                    "Speak or type a command…",
                    style = MaterialTheme.typography.bodyLarge
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = accents.listening,
                unfocusedBorderColor = accents.hairlineBorder,
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(
                onSend = {
                    if (commandText.isNotBlank()) {
                        onSubmitCommand(commandText)
                        commandText = ""
                    }
                }
            ),
            trailingIcon = {
                IconButton(
                    onClick = {
                        if (commandText.isNotBlank()) {
                            onSubmitCommand(commandText)
                            commandText = ""
                        }
                    },
                    colors = IconButtonDefaults.iconButtonColors(contentColor = accents.listening),
                    modifier = Modifier.testTag("home_send_command_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Run command"
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .testTag("home_command_input")
        )

        Spacer(Modifier.height(24.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Try saying",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AnimatedContent(
                targetState = EXAMPLE_SETS[exampleSetIndex],
                transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(250)) },
                label = "rotating_examples"
            ) { examples ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    examples.forEach { prompt ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, accents.hairlineBorder),
                            onClick = { onSubmitCommand(prompt) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("home_example_${prompt.lowercase().replace(" ", "_").take(16)}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "\"$prompt\"",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                    contentDescription = "Run example",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            QuickAccessCard(
                title = "Practice Sandbox",
                subtitle = "Test taps & 3s brakes",
                icon = Icons.Rounded.TouchApp,
                accentColor = accents.acting,
                onClick = onOpenSandbox,
                modifier = Modifier
                    .weight(1f)
                    .testTag("home_open_sandbox_card")
            )
            QuickAccessCard(
                title = "Caregiver Setup",
                subtitle = if (accessibilityConnected) "Linked & ready" else "4-step checklist",
                icon = Icons.Rounded.AccessibilityNew,
                accentColor = if (accessibilityConnected) accents.done else accents.listening,
                onClick = onOpenWizard,
                modifier = Modifier
                    .weight(1f)
                    .testTag("home_open_wizard_card")
            )
        }

        Spacer(Modifier.height(16.dp))

        val usageRatio = (settings.tokensUsedToday.toFloat() / settings.dailyTokenCap.coerceAtLeast(1)).coerceIn(0f, 1f)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, accents.hairlineBorder),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Daily Token Budget",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${settings.tokensUsedToday} / ${settings.dailyTokenCap}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LinearProgressIndicator(
                    progress = { usageRatio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = if (usageRatio > 0.85f) accents.confirmStop else accents.listening,
                    trackColor = accents.hairlineBorder
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun BreathingRingCanvas(
    accentColor: Color,
    isActive: Boolean,
    borderColor: Color
) {
    val infiniteTransition = rememberInfiniteTransition(label = "ring_breath")
    val breath by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isActive) 1_100 else 2_800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath_factor"
    )
    Canvas(modifier = Modifier.fillMaxSize()) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val baseRadius = size.minDimension / 2f
        val outerExpand = if (isActive) 10.dp.toPx() else 6.dp.toPx()
        val outerRadius = baseRadius - 14.dp.toPx() + (breath * outerExpand)
        val innerRadius = baseRadius - 36.dp.toPx() + (breath * 4.dp.toPx())

        drawCircle(
            color = borderColor,
            radius = baseRadius - 4.dp.toPx(),
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
        drawCircle(
            color = accentColor.copy(alpha = if (isActive) 0.42f else 0.18f),
            radius = outerRadius,
            center = center,
            style = Stroke(width = 1.5.dp.toPx())
        )
        drawCircle(
            color = accentColor.copy(alpha = if (isActive) 0.72f else 0.36f),
            radius = innerRadius,
            center = center,
            style = Stroke(width = 1.5.dp.toPx())
        )
    }
}

@Composable
private fun QuickAccessCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, JarvisThemeExtras.colors.hairlineBorder),
        onClick = onClick,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
