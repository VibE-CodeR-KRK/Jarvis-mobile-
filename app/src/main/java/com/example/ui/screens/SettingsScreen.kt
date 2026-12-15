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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.SectionHeader

@Composable
fun SettingsScreen(
    state: JarvisUiState,
    onSetOfflineOnly: (Boolean) -> Unit,
    onSetWebSearchEnabled: (Boolean) -> Unit,
    onSetAutoUnloadMinutes: (Int) -> Unit,
    onSetMaxModelRamMb: (Int) -> Unit,
    onSetDarkTheme: (Boolean) -> Unit,
    onOpenMemory: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenAdvanced: () -> Unit,
    onClearAllLocalMemory: () -> Unit,
    onSetOnlineAiEnabled: (Boolean) -> Unit = {},
    onSaveOnlineApiSettings: (baseUrl: String, chatModel: String, imageModel: String, newApiKey: String, includeMemories: Boolean) -> Unit = { _, _, _, _, _ -> },
    onTestOnlineConnection: (baseUrlOverride: String?, apiKeyOverride: String?) -> Unit = { _, _ -> },
    onDeleteOnlineApiKey: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var showWipeConfirmDialog by remember { mutableStateOf(false) }
    var showDeleteKeyDialog by remember { mutableStateOf(false) }
    val online = state.onlineConfig
    var baseUrlInput by rememberSaveable(online.baseUrl) { mutableStateOf(online.baseUrl) }
    var chatModelInput by rememberSaveable(online.chatModel) { mutableStateOf(online.chatModel) }
    var imageModelInput by rememberSaveable(online.imageModel) { mutableStateOf(online.imageModel) }
    var apiKeyInput by remember { mutableStateOf("") } // Never saved across config/process in plain Bundle
    var includeMemInput by rememberSaveable(online.includeMemoriesApproved) { mutableStateOf(online.includeMemoriesApproved) }

    if (showWipeConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showWipeConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Clear all chats and notes?") },
            text = {
                Text(
                    text = "This permanently deletes all conversations and saved notes from this phone. Downloaded models are kept.",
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
                    Text("Clear data")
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

    if (showDeleteKeyDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteKeyDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Delete saved API key?") },
            text = {
                Text(
                    text = "Removes the encrypted API key from Android Keystore on this phone and turns off online routing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteKeyDialog = false
                        apiKeyInput = ""
                        onDeleteOnlineApiKey()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("settings_online_confirm_delete_key"),
                ) {
                    Text("Delete key")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteKeyDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SectionHeader(
                title = "Settings",
                subtitle = "Saved on this phone",
            )
        }

        item {
            SectionHeader(title = "Privacy & appearance")
            Spacer(modifier = Modifier.height(8.dp))
            HairlineCard {
                ToggleRow(
                    title = "Offline mode",
                    subtitle = "On by default. Keeps PALM offline unless you approve a single download or web search.",
                    checked = state.offlineOnly,
                    onCheckedChange = onSetOfflineOnly,
                    testTag = "settings_offline_switch",
                )
                Spacer(modifier = Modifier.height(14.dp))
                ToggleRow(
                    title = "Web search (opt-in)",
                    subtitle = if (state.offlineOnly) {
                        "Off by default. Offline mode still asks before every lookup."
                    } else {
                        "Off by default. Sends only the question you tap Web for over HTTPS — never memories, chats, or files."
                    },
                    checked = state.webSearchEnabled,
                    onCheckedChange = onSetWebSearchEnabled,
                    testTag = "settings_web_search_switch",
                )
                Spacer(modifier = Modifier.height(14.dp))
                ToggleRow(
                    title = "Dark theme",
                    subtitle = "Switch between dark charcoal and light colors.",
                    checked = state.darkTheme,
                    onCheckedChange = onSetDarkTheme,
                    testTag = "settings_dark_theme_switch",
                )
            }
        }

        item {
            SectionHeader(
                title = "Online AI (API)",
                subtitle = "Off by default · HTTPS only · Key encrypted with Android Keystore",
            )
            Spacer(modifier = Modifier.height(8.dp))
            HairlineCard {
                ToggleRow(
                    title = "Enable Online AI (API)",
                    subtitle = "Lets you switch individual chats to an OpenAI-compatible HTTPS endpoint using your own API key.",
                    checked = online.enabled,
                    onCheckedChange = onSetOnlineAiEnabled,
                    testTag = "settings_online_enabled_switch",
                )
                if (online.enabled) {
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedTextField(
                        value = baseUrlInput,
                        onValueChange = { baseUrlInput = it },
                        label = { Text("HTTPS base URL") },
                        placeholder = { Text("https://api.openai.com/v1") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_online_base_url"),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = chatModelInput,
                        onValueChange = { chatModelInput = it },
                        label = { Text("Chat model") },
                        placeholder = { Text("gpt-4o-mini") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_online_chat_model"),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = imageModelInput,
                        onValueChange = { imageModelInput = it },
                        label = { Text("Image model (optional)") },
                        placeholder = { Text("gpt-image-1") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_online_image_model"),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text(if (online.hasApiKey) "Replace API key (encrypted key saved)" else "API key") },
                        placeholder = { Text(if (online.hasApiKey) "Leave blank to keep saved key" else "sk-...") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_online_api_key"),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    ToggleRow(
                        title = "Allow sending saved memories",
                        subtitle = "Off by default. Attached files, screen captures, and detected secrets are never sent online.",
                        checked = includeMemInput,
                        onCheckedChange = { includeMemInput = it },
                        testTag = "settings_online_include_memories_switch",
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = {
                            onSaveOnlineApiSettings(
                                baseUrlInput,
                                chatModelInput,
                                imageModelInput,
                                apiKeyInput,
                                includeMemInput,
                            )
                            apiKeyInput = ""
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_online_save_button"),
                    ) {
                        Text("Save online settings")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                onTestOnlineConnection(
                                    baseUrlInput.takeIf { it.isNotBlank() },
                                    apiKeyInput.takeIf { it.isNotBlank() },
                                )
                            },
                            enabled = !state.isTestingOnlineConnection && (online.hasApiKey || apiKeyInput.isNotBlank()),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_online_test_button"),
                        ) {
                            if (state.isTestingOnlineConnection) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text("Test connection")
                        }
                        if (online.hasApiKey) {
                            OutlinedButton(
                                onClick = { showDeleteKeyDialog = true },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                                modifier = Modifier.testTag("settings_online_delete_key_button"),
                            ) {
                                Text("Delete key")
                            }
                        }
                    }
                    if (!state.onlineTestStatus.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = state.onlineTestStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("settings_online_status_text"),
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Memory limits",
                subtitle = "Uses real physical memory only (swap is excluded)",
            )
            Spacer(modifier = Modifier.height(8.dp))
            HairlineCard {
                Text(
                    text = "Maximum model memory",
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
                    text = "Free memory when idle",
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
            }
        }

        item {
            SectionHeader(title = "More")
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val memStatus = if (state.memoryEnabled) {
                    "On · ${state.memoryProfile.totalUserFactCount} saved. View, edit, export, or delete."
                } else {
                    "Off · Tap to manage saved memories or turn it back on."
                }
                SettingsLinkCard(
                    title = "Memory",
                    subtitle = memStatus,
                    onClick = onOpenMemory,
                    testTag = "settings_open_memory",
                )
                SettingsLinkCard(
                    title = "Voice",
                    subtitle = "On-device speech input and read-aloud",
                    onClick = onOpenVoice,
                    testTag = "settings_open_voice",
                )
                SettingsLinkCard(
                    title = "Advanced",
                    subtitle = "Custom file import, monitor, audit log, and technical tuning",
                    onClick = onOpenAdvanced,
                    testTag = "settings_open_advanced",
                )
            }
        }

        item {
            HairlineCard {
                Text(
                    text = "Clear local data",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Deletes all conversations and saved notes from this phone. Models stay installed.",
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
                    Text("Clear chats and notes")
                }
            }
        }
    }
}

@Composable
private fun SettingsLinkCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
) {
    HairlineCard(
        onClick = onClick,
        modifier = Modifier.testTag(testTag),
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
