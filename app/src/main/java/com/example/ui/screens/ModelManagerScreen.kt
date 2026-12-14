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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.domain.model.QuantizationLevel
import com.example.domain.model.RamFitStatus
import com.example.domain.model.RuntimeBackend
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.RamAllocationBar
import com.example.ui.components.SectionHeader
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.AlertRed
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun ModelManagerScreen(
    state: JarvisUiState,
    onSelectBackendFilter: (RuntimeBackend?) -> Unit,
    onImportLocalGguf: (Uri) -> Unit,
    onStartVerifiedDownload: (modelId: String, url: String, sha256: String, expectedBytes: Long) -> Unit,
    onStartCustomDownload: (name: String, quant: QuantizationLevel, ramGb: Float, url: String, sha256: String, bytes: Long) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onLoadModel: (String) -> Unit,
    onUnloadModel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var downloadDialogTarget by remember { mutableStateOf<LocalModelSpec?>(null) }
    var deleteDialogTarget by remember { mutableStateOf<LocalModelSpec?>(null) }
    var showCustomDownloadDialog by remember { mutableStateOf(false) }

    val openGgufLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onImportLocalGguf(uri)
        }
    }

    downloadDialogTarget?.let { target ->
        VerifiedDownloadDialog(
            title = "Download ${target.displayName}",
            initialUrl = target.downloadUrl,
            initialSha = target.expectedSha256,
            onDismiss = { downloadDialogTarget = null },
            onConfirm = { url, sha, bytes ->
                onStartVerifiedDownload(target.id, url, sha, bytes)
                downloadDialogTarget = null
            },
        )
    }

    deleteDialogTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteDialogTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Delete ${target.displayName}?") },
            text = {
                Text(
                    text = "Removes downloaded or partial model files for ${target.displayName} from app-private storage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteModel(target.id)
                        deleteDialogTarget = null
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("models_confirm_delete_button"),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteDialogTarget = null },
                    modifier = Modifier.testTag("models_cancel_delete_button"),
                ) {
                    Text("Cancel")
                }
            },
        )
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

    val visibleModels = state.models.filter { model ->
        state.selectedBackendFilter == null || model.compatibleBackend == state.selectedBackendFilter
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SectionHeader(
                title = "Model Manager",
                subtitle = "App-private storage · Max RAM cap ${state.maxModelRamMb} MB",
            )
        }

        item {
            PrototypeDisclosureBanner(
                text = if (state.isNativeLlamaAvailable) {
                    "llama.cpp native engine active. Downloads require an HTTPS URL + 64-char SHA-256 checksum or SAF local .gguf import. LiteRT-LM (.task) is deferred to P2."
                } else {
                    "Native libjarvis_llama.so is not compiled in this APK (Android NDK missing in build environment). SAF import, OkHttp resumable downloads, and SHA-256 verification are active."
                },
            )
        }

        item {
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
                            .testTag("models_import_local_button"),
                    ) {
                        Text("Import Local .gguf")
                    }
                    OutlinedButton(
                        onClick = { showCustomDownloadDialog = true },
                        modifier = Modifier.testTag("models_add_url_button"),
                    ) {
                        Text("Download URL")
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = state.selectedBackendFilter == null,
                    onClick = { onSelectBackendFilter(null) },
                    label = { Text("All (${state.models.size})") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.testTag("models_filter_all"),
                )
                RuntimeBackend.entries.forEach { backend ->
                    FilterChip(
                        selected = state.selectedBackendFilter == backend,
                        onClick = { onSelectBackendFilter(backend) },
                        label = { Text(backend.displayName) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.testTag("models_filter_${backend.name}"),
                    )
                }
            }
        }

        items(visibleModels, key = { it.id }) { model ->
            ModelCatalogCard(
                model = model,
                availableRamGb = state.hardwareProfile.availableRamGb,
                maxModelRamMb = state.maxModelRamMb,
                onOpenDownloadConfig = { downloadDialogTarget = model },
                onCancelDownload = { onCancelDownload(model.id) },
                onDeleteModel = { deleteDialogTarget = model },
                onLoad = { onLoadModel(model.id) },
                onUnload = onUnloadModel,
            )
        }
    }
}

@Composable
private fun ModelCatalogCard(
    model: LocalModelSpec,
    availableRamGb: Float,
    maxModelRamMb: Int,
    onOpenDownloadConfig: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteModel: () -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
) {
    val fitStatus = model.evaluateRamFit(
        availablePhysicalRamGb = if (availableRamGb > 0f) availableRamGb else 4.0f,
        maxModelRamMb = maxModelRamMb,
    )
    val fitColor = when (fitStatus) {
        RamFitStatus.OPTIMAL -> NominalGreen
        RamFitStatus.TIGHT -> CautionAmber
        RamFitStatus.EXCEEDS_SAFE_BUDGET -> AlertRed
    }

    HairlineCard(
        highlighted = model.isLoaded,
        modifier = Modifier.testTag("model_card_${model.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${model.parameterCount} · arch:${model.architecture.ifBlank { "gguf" }} · ${model.quantization.label} · ${model.format.extension}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            when {
                model.isLoaded -> TelemetryPill(label = "LOADED IN RAM", accentColor = NominalGreen)
                model.isInstalledOnDisk -> TelemetryPill(label = "INSTALLED (DISK)", accentColor = MaterialTheme.colorScheme.primary)
                else -> TelemetryPill(label = model.downloadState.label.uppercase(), accentColor = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = model.notes,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (model.compatibilitySummary.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = model.compatibilitySummary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TelemetryPill(label = fitStatus.label, accentColor = fitColor)
            Text(
                text = "Disk ${"%.2f".format(model.fileSizeGb)}G · Est RAM ${"%.2f".format(model.estimatedRamGb)}G",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "License: ${model.license.ifBlank { "User-supplied" }} · SHA-256: ${
                    if (model.expectedSha256.isNotBlank()) model.expectedSha256.take(12) + "..." else "User-supplied"
                }",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (model.modelCardUrl.startsWith("https://")) {
                TextButton(
                    onClick = { runCatching { uriHandler.openUri(model.modelCardUrl) } },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.testTag("model_card_link_${model.id}"),
                ) {
                    Text(
                        text = "Model Card",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }

        if (!model.errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = model.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = AlertRed,
            )
        }

        if (model.downloadState == ModelDownloadState.DOWNLOADING ||
            model.downloadState == ModelDownloadState.QUEUED ||
            model.downloadState == ModelDownloadState.VERIFYING_SHA256
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { model.downloadProgress },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            )
        }

        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                model.isLoaded -> {
                    OutlinedButton(
                        onClick = onUnload,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("unload_${model.id}"),
                    ) {
                        Text("Unload from RAM")
                    }
                    OutlinedButton(
                        onClick = onDeleteModel,
                        modifier = Modifier.testTag("delete_${model.id}"),
                    ) {
                        Text("Delete")
                    }
                }
                model.isInstalledOnDisk -> {
                    Button(
                        onClick = onLoad,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("load_${model.id}"),
                    ) {
                        Text("Load (${model.compatibleBackend.displayName})")
                    }
                    OutlinedButton(
                        onClick = onDeleteModel,
                        modifier = Modifier.testTag("delete_${model.id}"),
                    ) {
                        Text("Delete")
                    }
                }
                model.downloadState == ModelDownloadState.DOWNLOADING ||
                    model.downloadState == ModelDownloadState.QUEUED -> {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("cancel_dl_${model.id}"),
                    ) {
                        Text("Cancel Download")
                    }
                }
                model.compatibleBackend == RuntimeBackend.LITERT_LM -> {
                    OutlinedButton(
                        onClick = onLoad,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("LiteRT-LM Deferred (P2)")
                    }
                }
                else -> {
                    Button(
                        onClick = onOpenDownloadConfig,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("download_${model.id}"),
                    ) {
                        Text(
                            if (model.downloadState == ModelDownloadState.CANCELLED) "Resume / Configure"
                            else "Download Verified GGUF"
                        )
                    }
                    if (model.id.startsWith("custom-") ||
                        model.id.startsWith("local-") ||
                        model.downloadState == ModelDownloadState.CANCELLED ||
                        model.downloadState == ModelDownloadState.FAILED
                    ) {
                        OutlinedButton(
                            onClick = onDeleteModel,
                            modifier = Modifier.testTag("delete_${model.id}"),
                        ) {
                            Text("Delete")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VerifiedDownloadDialog(
    title: String,
    initialUrl: String,
    initialSha: String,
    onDismiss: () -> Unit,
    onConfirm: (url: String, sha256: String, expectedBytes: Long) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var sha256 by remember { mutableStateOf(initialSha) }
    var bytesText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Provide a verified HTTPS GGUF URL and its official 64-character SHA-256 digest.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    label = { Text("Expected SHA-256 (64 hex chars)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = bytesText,
                    onValueChange = { bytesText = it },
                    label = { Text("Exact Byte Size (optional)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(url, sha256, bytesText.toLongOrNull() ?: 0L) },
                enabled = url.trim().toHttpUrlOrNull()?.isHttps == true &&
                    sha256.trim().let { s -> s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } },
            ) {
                Text("Start Download")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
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
