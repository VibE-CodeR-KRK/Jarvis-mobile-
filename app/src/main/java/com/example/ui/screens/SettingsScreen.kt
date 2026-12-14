package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SubScreenTopBar

@Composable
fun SettingsScreen(
    state: JarvisUiState,
    onBack: () -> Unit,
    onSetOfflineOnly: (Boolean) -> Unit,
    onSetAutoUnloadMinutes: (Int) -> Unit,
    onSetContextWindow: (Int) -> Unit,
    onSetMaxModelRamMb: (Int) -> Unit,
    onSetRequireAgentConfirm: (Boolean) -> Unit,
    onSetDarkTheme: (Boolean) -> Unit,
    onSetKvQuant: (String) -> Unit,
    onClearAllLocalMemory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showWipeConfirmDialog by remember { mutableStateOf(false) }

    if (showWipeConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showWipeConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Wipe Local Room Database?") },
            text = {
                Text(
                    text = "This permanently deletes all conversations, memory facts, and agent logs stored on this device. Model files are not removed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWipeConfirmDialog = false
                        onClearAllLocalMemory()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("settings_confirm_clear_db_button"),
                ) {
                    Text("Wipe Data")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showWipeConfirmDialog = false },
                    modifier = Modifier.testTag("settings_cancel_clear_db_button"),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Settings",
            subtitle = "Local-first policy persisted in Room",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SectionHeader(title = "Privacy & Execution Policy")
                Spacer(modifier = Modifier.height(8.dp))
                HairlineCard {
                    ToggleRow(
                        title = "Enforce Offline-Only Mode",
                        subtitle = "Default ON. Blocks all downloads and network requests; no conversations, files, or screen frames leave the device. Local SAF .gguf import remains active.",
                        checked = state.offlineOnly,
                        onCheckedChange = onSetOfflineOnly,
                        testTag = "settings_offline_switch",
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    ToggleRow(
                        title = "Require Audit Confirmation",
                        subtitle = "Accessibility device control and app launching are disabled in PALM V1. Keep confirmation enabled when reviewing audit entries.",
                        checked = state.requireAgentConfirmation,
                        onCheckedChange = onSetRequireAgentConfirm,
                        testTag = "settings_agent_confirm_switch",
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    ToggleRow(
                        title = "Dark Charcoal Theme",
                        subtitle = "Toggle between PALM deep charcoal/navy dark mode and matching light mode.",
                        checked = state.darkTheme,
                        onCheckedChange = onSetDarkTheme,
                        testTag = "settings_dark_theme_switch",
                    )
                }
            }

            item {
                SectionHeader(
                    title = "RAM & Context Limits (Mi 10T Safe Caps)",
                    subtitle = "Physical RAM only — virtual swap is excluded",
                )
                Spacer(modifier = Modifier.height(8.dp))
                HairlineCard {
                    Text(
                        text = "Max Model Memory Limit",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2560, 3200, 3800, 4400).forEach { limitMb ->
                            FilterChip(
                                selected = state.maxModelRamMb == limitMb,
                                onClick = { onSetMaxModelRamMb(limitMb) },
                                label = { Text("${"%.1f".format(limitMb / 1024f)}G") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.testTag("settings_ram_limit_$limitMb"),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Auto-Unload Inactive Model",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(5, 10, 20, 0).forEach { mins ->
                            FilterChip(
                                selected = state.autoUnloadMinutes == mins,
                                onClick = { onSetAutoUnloadMinutes(mins) },
                                label = { Text(if (mins == 0) "Never" else "${mins}m") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.testTag("settings_unload_$mins"),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Context Window Size",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2048, 4096, 8192).forEach { ctx ->
                            FilterChip(
                                selected = state.contextWindow == ctx,
                                onClick = { onSetContextWindow(ctx) },
                                label = { Text("$ctx") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.testTag("settings_ctx_$ctx"),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "KV Cache Quantization",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("FP16", "Q8_0", "Q4_0").forEach { kv ->
                            FilterChip(
                                selected = state.kvQuant == kv,
                                onClick = { onSetKvQuant(kv) },
                                label = { Text(kv) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.testTag("settings_kv_$kv"),
                            )
                        }
                    }
                }
            }

            item {
                HairlineCard {
                    Text(
                        text = "Local Data Reset",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Permanently purge all conversations, memory facts, and agent logs from Room SQLite.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { showWipeConfirmDialog = true },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_clear_db_button"),
                    ) {
                        Text("Wipe Local Room Database")
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}
