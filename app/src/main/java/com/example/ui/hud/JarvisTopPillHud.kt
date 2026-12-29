package com.example.ui.hud

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.model.HaltReason
import com.example.core.model.RiskTier
import com.example.core.state.JarvisState
import com.example.ui.theme.JarvisThemeExtras

@Composable
fun JarvisTopPillHud(
    state: JarvisState,
    isOnline: Boolean,
    isInCall: Boolean,
    onStop: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accents = JarvisThemeExtras.colors
    val infiniteTransition = rememberInfiniteTransition(label = "hud_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(750, easing = LinearEasing), RepeatMode.Reverse),
        label = "pulse_alpha"
    )

    AnimatedContent(
        targetState = state,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
        modifier = modifier.fillMaxWidth(),
        label = "top_pill_hud"
    ) { current ->
        when (current) {
            is JarvisState.Idle -> {
                val dotColor = when {
                    isInCall -> accents.confirmStop
                    !isOnline -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> accents.listening
                }
                val label = when {
                    isInCall -> "Muted · Active Call"
                    !isOnline -> "Offline · Local Ready"
                    else -> "Ready"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, accents.hairlineBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            is JarvisState.Listening -> {
                HudPillFrame(borderColor = accents.listening) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Listening",
                            tint = accents.listening,
                            modifier = Modifier
                                .size(22.dp)
                                .alpha(pulseAlpha)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = current.partialTranscript.ifBlank { "Listening…" },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        StopPillButton(onClick = onStop)
                    }
                }
            }

            is JarvisState.Observing -> {
                HudPillFrame(borderColor = accents.acting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${current.step}/${current.totalStepsEstimate}",
                            style = MaterialTheme.typography.labelMedium,
                            color = accents.acting,
                            modifier = Modifier.alpha(pulseAlpha)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Observing screen…",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        StopPillButton(onClick = onStop)
                    }
                }
            }

            is JarvisState.Executing -> {
                HudPillFrame(borderColor = accents.acting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${current.step}/${current.totalStepsEstimate}",
                            style = MaterialTheme.typography.labelMedium,
                            color = accents.acting
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = current.action.summary,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        StopPillButton(onClick = onStop)
                    }
                }
            }

            is JarvisState.AwaitingConfirmation -> {
                val isTier2 = current.tier == RiskTier.TIER_2_COUNTDOWN_3S && current.totalDurationMs > 0L
                val progress = if (isTier2) {
                    (current.remainingMs.toFloat() / current.totalDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }
                val secondsLeft = ((current.remainingMs + 999L) / 1000L).coerceAtLeast(1L)

                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.5.dp, accents.confirmStop),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .testTag("hud_confirmation_card")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = "Safety confirmation",
                                tint = accents.confirmStop,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = if (isTier2) "Executing in ${secondsLeft}s" else "Explicit Confirmation Required",
                                style = MaterialTheme.typography.titleMedium,
                                color = accents.confirmStop,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text(
                            text = current.spokenPrompt,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (isTier2) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                color = accents.confirmStop,
                                trackColor = accents.hairlineBorder
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onStop,
                                border = BorderStroke(1.dp, accents.confirmStop),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = accents.confirmStop),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("hud_cancel_button")
                            ) {
                                Text("STOP")
                            }
                            Button(
                                onClick = onConfirm,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accents.done,
                                    contentColor = Color.White
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("hud_confirm_button")
                            ) {
                                Text("Confirm")
                            }
                        }
                    }
                }
            }

            is JarvisState.Halted -> {
                val accent = if (current.completedCleanly) accents.done else accents.confirmStop
                val icon = if (current.completedCleanly) Icons.Rounded.CheckCircle else Icons.Rounded.Close
                val headline = when {
                    current.completedCleanly -> (current.reason as? HaltReason.Error)?.userMessage ?: "Done."
                    current.reason is HaltReason.UserKillSwitch -> "Stopped immediately."
                    current.reason is HaltReason.ActivePhoneCall -> "Muted during active phone call."
                    current.reason is HaltReason.FlagSecureBlocked -> "Protected screen (FLAG_SECURE). Paused."
                    current.reason is HaltReason.BlockedPackage -> "Blocked app protection active."
                    current.reason is HaltReason.CircuitBreakerLoop -> "Stopped — screen did not change."
                    current.reason is HaltReason.StaleScreenEpoch -> "Screen changed mid-step. Discarded."
                    current.reason is HaltReason.NetworkOffline -> "Offline — local commands ready."
                    current.reason is HaltReason.DailyTokenCapReached -> "Daily token cap reached (${current.reason.limit})."
                    current.reason is HaltReason.AutoSleepTimeout -> "Returned to sleep."
                    current.reason is HaltReason.Error -> current.reason.userMessage
                    else -> "Halted."
                }
                HudPillFrame(borderColor = accent) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = if (current.completedCleanly) "Done" else "Halted",
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("hud_dismiss_button")
                        ) {
                            Text("OK", color = accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HudPillFrame(
    borderColor: Color,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        content()
    }
}

@Composable
private fun StopPillButton(onClick: () -> Unit) {
    val stopColor = JarvisThemeExtras.colors.confirmStop
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = stopColor,
            contentColor = Color.White
        ),
        modifier = Modifier
            .semantics { contentDescription = "Emergency Stop" }
            .testTag("hud_stop_button")
    ) {
        Icon(
            imageVector = Icons.Rounded.Stop,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text("STOP", style = MaterialTheme.typography.labelLarge)
    }
}
