package com.example.ui.audit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.AuditLogEntity
import com.example.data.ContactAliasEntity
import com.example.data.MacroEntity
import com.example.perception.JarvisPlatformExecutor
import com.example.ui.theme.JarvisThemeExtras
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActivityLogScreen(
    logs: List<AuditLogEntity>,
    macros: List<MacroEntity>,
    aliases: List<ContactAliasEntity>,
    onRunCommand: (String) -> Unit,
    onSaveMacro: (String, String, String) -> Unit,
    onDeleteMacro: (Long) -> Unit,
    onSaveAlias: (String, String, String) -> Unit,
    onDeleteAlias: (Long) -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accents = JarvisThemeExtras.colors
    var selectedTab by remember { mutableIntStateOf(0) }
    var macroDraftCommand by remember { mutableStateOf<String?>(null) }
    var showAddAliasDialog by remember { mutableStateOf(false) }
    var showAddMacroDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .padding(horizontal = 20.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Activity Log",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            when (selectedTab) {
                0 -> if (logs.isNotEmpty()) {
                    TextButton(
                        onClick = onClearLogs,
                        modifier = Modifier.testTag("activity_clear_logs_button")
                    ) {
                        Text("Clear")
                    }
                }
                1 -> IconButton(
                    onClick = { showAddMacroDialog = true },
                    modifier = Modifier.testTag("activity_add_macro_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Add macro")
                }
                2 -> IconButton(
                    onClick = { showAddAliasDialog = true },
                    modifier = Modifier.testTag("activity_add_alias_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Add contact alias")
                }
            }
        }

        SecondaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = accents.listening
        ) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Timeline") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Macros") })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Aliases") })
        }

        Spacer(Modifier.height(12.dp))

        when (selectedTab) {
            0 -> TimelineTab(
                logs = logs,
                onSaveAsMacro = { cmd -> macroDraftCommand = cmd }
            )
            1 -> MacrosTab(
                macros = macros,
                onRunMacro = onRunCommand,
                onDeleteMacro = onDeleteMacro
            )
            2 -> AliasesTab(
                aliases = aliases,
                onCallAlias = { alias -> onRunCommand("Call ${alias.alias}") },
                onDeleteAlias = onDeleteAlias
            )
        }
    }

    macroDraftCommand?.let { prefilledCmd ->
        AddMacroDialog(
            initialCommand = prefilledCmd,
            onDismiss = { macroDraftCommand = null },
            onSave = { trigger, cmd, desc ->
                onSaveMacro(trigger, cmd, desc)
                macroDraftCommand = null
            }
        )
    }

    if (showAddMacroDialog) {
        AddMacroDialog(
            initialCommand = "",
            onDismiss = { showAddMacroDialog = false },
            onSave = { trigger, cmd, desc ->
                onSaveMacro(trigger, cmd, desc)
                showAddMacroDialog = false
            }
        )
    }

    if (showAddAliasDialog) {
        AddAliasDialog(
            onDismiss = { showAddAliasDialog = false },
            onSave = { alias, name, phone ->
                onSaveAlias(alias, name, phone)
                showAddAliasDialog = false
            }
        )
    }
}

@Composable
private fun TimelineTab(
    logs: List<AuditLogEntity>,
    onSaveAsMacro: (String) -> Unit
) {
    val accents = JarvisThemeExtras.colors
    if (logs.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(44.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = "No actions recorded yet",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Run a command from Home or test safety brakes in the Practice Sandbox.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(logs, key = { it.id }) { entry ->
            var expanded by remember { mutableStateOf(false) }
            val badgeColor = when (entry.outcome) {
                "Done" -> accents.done
                "Blocked", "Failed" -> accents.confirmStop
                "Awaiting Confirm", "Offline" -> accents.acting
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, accents.hairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = timeFmt.format(Date(entry.timestampMs)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = badgeColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = entry.outcome,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        text = entry.spokenCommand,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${JarvisPlatformExecutor.formatAppLabel(entry.appLabel)} · ${entry.routeLayer} · ${entry.latencyMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AnimatedVisibility(visible = expanded) {
                        Column(
                            modifier = Modifier.padding(top = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Tier: ${entry.riskTier} | Epoch: #${entry.screenEpoch}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (entry.detail.isNotBlank()) {
                                Text(
                                    text = entry.detail,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            OutlinedButton(
                                onClick = { onSaveAsMacro(entry.spokenCommand) },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Save as Macro")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MacrosTab(
    macros: List<MacroEntity>,
    onRunMacro: (String) -> Unit,
    onDeleteMacro: (Long) -> Unit
) {
    val accents = JarvisThemeExtras.colors
    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(macros, key = { it.id }) { macro ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, accents.hairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "\"${macro.triggerPhrase}\"",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = macro.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "→ ${macro.targetCommand}",
                            style = MaterialTheme.typography.labelSmall,
                            color = accents.listening
                        )
                    }
                    IconButton(onClick = { onRunMacro(macro.triggerPhrase) }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Run macro", tint = accents.done)
                    }
                    IconButton(onClick = { onDeleteMacro(macro.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete macro")
                    }
                }
            }
        }
    }
}

@Composable
private fun AliasesTab(
    aliases: List<ContactAliasEntity>,
    onCallAlias: (ContactAliasEntity) -> Unit,
    onDeleteAlias: (Long) -> Unit
) {
    val accents = JarvisThemeExtras.colors
    if (aliases.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Built-in aliases active: Mummy, Papa, Bhai, Doctor.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Tap + above to add custom family or caregiver numbers.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(aliases, key = { it.id }) { item ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, accents.hairlineBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("\"${item.alias}\" → ${item.displayName}", style = MaterialTheme.typography.titleMedium)
                        Text(item.phoneNumber, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { onCallAlias(item) }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Call alias", tint = accents.done)
                    }
                    IconButton(onClick = { onDeleteAlias(item.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete alias")
                    }
                }
            }
        }
    }
}

@Composable
private fun AddMacroDialog(
    initialCommand: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var trigger by remember { mutableStateOf("") }
    var command by remember { mutableStateOf(initialCommand) }
    var description by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Voice Macro") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = trigger, onValueChange = { trigger = it }, label = { Text("Trigger phrase (e.g. Morning)") }, singleLine = true)
                OutlinedTextField(value = command, onValueChange = { command = it }, label = { Text("Target command") }, singleLine = true)
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Note (optional)") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(onClick = { onSave(trigger, command, description) }, enabled = trigger.isNotBlank() && command.isNotBlank()) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AddAliasDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var alias by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Contact Alias") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text("Spoken alias (e.g. Didi)") }, singleLine = true)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Display name") }, singleLine = true)
                OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone number") }, singleLine = true)
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(alias, name, phone) },
                enabled = alias.isNotBlank() && name.isNotBlank() && phone.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
