package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.example.domain.model.QuantizationLevel
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.RamAllocationBar
import com.example.ui.components.SectionHeader
import com.example.ui.components.SubScreenTopBar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun AdvancedScreen(
    state: JarvisUiState,
    onBack: () -> Unit,
    onSetContextWindow: (Int) -> Unit,
    onSetKvQuant: (String) -> Unit,
    onImportLocalGguf: (Uri) -> Unit,
    onStartCustomDownload: (name: String, quant: QuantizationLevel, ramGb: Float, url: String, sha256: String, bytes: Long) -> Unit,
    onOpenMonitor: () -> Unit,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCustomDownloadDialog by remember { mutableStateOf(false) }

    val openGgufLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onImportLocalGguf(uri)
        }
    }

    if (showCustomDownloadDialog) {
        CustomGgufDownloadDialog(
            onDismiss = { showCustomDownloadDialog = false },
            onConfirm = { name, quant, ramGb, url, sha, bytes ->
                onStartCustomDownload(name, quant, ramGb, url, sha, bytes)
                showCustomDownloadDialog = false
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Advanced",
            subtitle = "Context size, KV cache, GGUF import, monitor, and logs",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SectionHeader(
                    title = "Model Runtime (GGUF / llama.cpp)",
                    subtitle = if (state.isNativeLlamaAvailable) {
                        "Native libjarvis_llama.so loaded"
                    } else {
                        "Native libjarvis_llama.so missing from this build"
                    },
                )
                Spacer(modifier = Modifier.height(8.dp))
                HairlineCard {
                    Text(
                        text = "Context Window Size (n_ctx)",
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
                SectionHeader(
                    title = "Custom GGUF Models",
                    subtitle = "Import a local .gguf file or download from a verified HTTPS URL with SHA-256",
                )
                Spacer(modifier = Modifier.height(8.dp))
                HairlineCard {
                    RamAllocationBar(budget = state.ramBudget)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { openGgufLauncher.launch(arrayOf("*/*")) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("advanced_import_gguf_button"),
                        ) {
                            Text("Import .gguf")
                        }
                        OutlinedButton(
                            onClick = { showCustomDownloadDialog = true },
                            modifier = Modifier.testTag("advanced_custom_url_button"),
                        ) {
                            Text("Custom URL")
                        }
                    }
                }
            }

            item {
                SectionHeader(title = "Diagnostics")
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AdvancedLinkRow(
                        title = "System Monitor",
                        subtitle = "Live physical RAM, storage, thermal status, and speed history",
                        onClick = onOpenMonitor,
                        testTag = "advanced_open_monitor",
                    )
                    AdvancedLinkRow(
                        title = "Permissions & Battery",
                        subtitle = "Microphone, notifications, and MIUI battery settings",
                        onClick = onOpenPermissions,
                        testTag = "advanced_open_permissions",
                    )
                }
            }

            item {
                SectionHeader(
                    title = "Audit Log",
                    subtitle = "${state.agentLogs.size} recorded entries (local Room storage)",
                )
            }

            if (state.agentLogs.isEmpty()) {
                item {
                    HairlineCard {
                        Text(
                            text = "No audit log entries recorded.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(state.agentLogs, key = { it.id }) { entry ->
                    HairlineCard {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${entry.status.name} · ${entry.timestampLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (entry.description.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = entry.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdvancedLinkRow(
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
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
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
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CustomGgufDownloadDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, quant: QuantizationLevel, ramGb: Float, url: String, sha256: String, bytes: Long) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var sha256 by remember { mutableStateOf("") }
    var ramText by remember { mutableStateOf("2.0") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Custom Verified GGUF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Model Display Name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("HTTPS GGUF URL") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = sha256,
                    onValueChange = { sha256 = it },
                    label = { Text("SHA-256 (64 hex chars)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = ramText,
                    onValueChange = { ramText = it },
                    label = { Text("Estimated RAM (GB)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        name,
                        QuantizationLevel.Q4_K_M,
                        ramText.toFloatOrNull() ?: 2.0f,
                        url,
                        sha256,
                        0L,
                    )
                },
                enabled = name.isNotBlank() &&
                    url.trim().toHttpUrlOrNull()?.isHttps == true &&
                    sha256.trim().let { s -> s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } },
            ) {
                Text("Download")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
