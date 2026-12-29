package com.example.ui.sandbox

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.SandboxUiState
import com.example.ui.theme.JarvisThemeExtras

@Composable
fun PracticeSandboxScreen(
    state: SandboxUiState,
    onBack: () -> Unit,
    onSafeCounterTap: () -> Unit,
    onTier2SendTap: () -> Unit,
    onTier3DeleteTap: () -> Unit,
    onToggleFlagSecure: (Boolean) -> Unit,
    onNoteChange: (String) -> Unit,
    onResetItems: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val accents = JarvisThemeExtras.colors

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
                    modifier = Modifier.testTag("sandbox_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Home"
                    )
                }
                Text(
                    text = "Practice Sandbox",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            Text(
                text = "Test Tier-1 instant taps, Tier-2 3-second countdowns, Tier-3 explicit confirmation, and FLAG_SECURE clean halts with zero real-world risk.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Live status strip
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, accents.hairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = state.lastSandboxStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(16.dp)
                )
            }

            // Metrics row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SandboxStatPill("Safe Taps", state.safeCounter.toString(), accents.done, Modifier.weight(1f))
                SandboxStatPill("Sent", state.sentMessages.toString(), accents.acting, Modifier.weight(1f))
                SandboxStatPill("Items", state.practiceItemsCount.toString(), accents.listening, Modifier.weight(1f))
            }

            // Tier-1 Instant Safe Control
            val safeHighlight = state.highlightedTargetTag == "sandbox_safe_btn"
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = if (safeHighlight) 1.5.dp else 1.dp,
                    color = if (safeHighlight) accents.acting else accents.hairlineBorder
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "TIER 1 · ZERO HESITATION",
                        style = MaterialTheme.typography.labelMedium,
                        color = accents.done
                    )
                    Text(
                        text = "Reversible actions execute immediately with a brief amber target focus ring.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onSafeCounterTap,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accents.done,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sandbox_safe_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Safe Counter +1")
                    }
                }
            }

            // Tier-2 3s Countdown Control
            val tier2Highlight = state.highlightedTargetTag == "sandbox_tier2_btn"
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = if (tier2Highlight) 1.5.dp else 1.dp,
                    color = if (tier2Highlight) accents.acting else accents.hairlineBorder
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "TIER 2 · 3-SECOND COUNTDOWN",
                        style = MaterialTheme.typography.labelMedium,
                        color = accents.acting
                    )
                    Text(
                        text = "Irreversible actions announce target aloud and give 3 seconds to tap STOP or say Stop.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onTier2SendTap,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, accents.acting),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = accents.acting),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sandbox_tier2_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Send Test Message to Mom")
                    }
                }
            }

            // Tier-3 Explicit Confirmation Control
            val tier3Highlight = state.highlightedTargetTag == "sandbox_tier3_btn"
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = if (tier3Highlight) 1.5.dp else 1.dp,
                    color = if (tier3Highlight) accents.acting else accents.hairlineBorder
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "TIER 3 · EXPLICIT CONFIRMATION",
                        style = MaterialTheme.typography.labelMedium,
                        color = accents.confirmStop
                    )
                    Text(
                        text = "Bulk destructive actions never auto-execute — they wait indefinitely for Confirm or Cancel.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onTier3DeleteTap,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accents.confirmStop,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sandbox_tier3_button")
                        ) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Delete All (${state.practiceItemsCount})")
                        }
                        IconButton(
                            onClick = onResetItems,
                            modifier = Modifier.testTag("sandbox_reset_items_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Restore practice items"
                            )
                        }
                    }
                }
            }

            // FLAG_SECURE Simulation Toggle
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (state.simulateFlagSecure) accents.confirmStop else accents.hairlineBorder
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = if (state.simulateFlagSecure) accents.confirmStop else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Simulate FLAG_SECURE Screen",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Blocks automated taps cleanly like a banking app.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.simulateFlagSecure,
                        onCheckedChange = onToggleFlagSecure,
                        modifier = Modifier.testTag("sandbox_flag_secure_switch")
                    )
                }
            }

            OutlinedTextField(
                value = state.noteText,
                onValueChange = onNoteChange,
                label = { Text("Draft Note Target") },
                placeholder = { Text("Type or let Jarvis draft a note…") },
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accents.listening,
                    unfocusedBorderColor = accents.hairlineBorder,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sandbox_note_input")
            )

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SandboxStatPill(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, JarvisThemeExtras.colors.hairlineBorder),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = accent
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
