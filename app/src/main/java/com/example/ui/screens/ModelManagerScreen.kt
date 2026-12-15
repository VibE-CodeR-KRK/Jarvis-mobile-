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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.ui.JarvisUiState
import com.example.ui.components.AllowDownloadDialog
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.SectionHeader
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.AlertRed
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen
import java.util.Locale

@Composable
fun ModelManagerScreen(
    state: JarvisUiState,
    onStartOneTapDownload: (modelId: String, allowThisDownloadOffline: Boolean, autoLoadAndOpenChat: Boolean) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onLoadModel: (String) -> Unit,
    onUnloadModel: () -> Unit,
    onImportVisionProjector: (Uri) -> Unit,
    onRemoveVisionProjector: () -> Unit,
    onOpenAdvanced: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var offlineConfirmTarget by remember { mutableStateOf<LocalModelSpec?>(null) }
    var deleteDialogTarget by remember { mutableStateOf<LocalModelSpec?>(null) }
    val mmprojPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onImportVisionProjector(uri)
        }
    }

    val freeStorageBytes = (state.hardwareProfile.freeStorageGb * 1024f * 1024f * 1024f).toLong()
    val curatedOrder = JarvisSampleCatalog.curatedIds
    val curatedModels = curatedOrder.mapNotNull { id -> state.models.firstOrNull { it.id == id } }
    val extraUserModels = state.models.filter { model ->
        model.id !in curatedOrder && (
            model.isInstalledOnDisk ||
                model.downloadState == ModelDownloadState.DOWNLOADING ||
                model.downloadState == ModelDownloadState.QUEUED ||
                model.downloadState == ModelDownloadState.VERIFYING_SHA256 ||
                model.downloadState == ModelDownloadState.CANCELLED ||
                model.downloadState == ModelDownloadState.FAILED ||
                model.id.startsWith("local-") ||
                model.id.startsWith("custom-")
            )
    }
    val visibleModels = curatedModels + extraUserModels
    val recommendedId = remember(
        state.models,
        state.hardwareProfile.availableRamGb,
        state.maxModelRamMb,
        freeStorageBytes,
    ) {
        JarvisSampleCatalog.recommendOneModel(
            models = state.models,
            availablePhysicalRamGb = state.hardwareProfile.availableRamGb,
            maxModelRamMb = state.maxModelRamMb,
            freeStorageBytes = freeStorageBytes,
        )?.id
    }
    val anyInstalled = state.models.any { it.isInstalledOnDisk }

    offlineConfirmTarget?.let { target ->
        val friendlyName = JarvisSampleCatalog.friendlyNameFor(target)
        AllowDownloadDialog(
            modelLabel = friendlyName,
            sizeLabel = formatModelSize(target.expectedBytes, target.fileSizeGb),
            licenseNote = JarvisSampleCatalog.licenseRestrictionFor(target),
            onAllow = {
                offlineConfirmTarget = null
                onStartOneTapDownload(target.id, true, true)
            },
            onDismiss = { offlineConfirmTarget = null },
        )
    }

    deleteDialogTarget?.let { target ->
        val friendlyName = JarvisSampleCatalog.friendlyNameFor(target)
        AlertDialog(
            onDismissRequest = { deleteDialogTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Delete $friendlyName?") },
            text = {
                Text(
                    text = "Removes downloaded or paused files for $friendlyName from this phone. Your chats and notes stay saved.",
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

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SectionHeader(
                title = "Models",
                subtitle = "Saved privately on this phone · Runs offline once downloaded",
            )
        }

        if (!state.isNativeLlamaAvailable) {
            item {
                PrototypeDisclosureBanner(
                    text = "This app build is missing its on-device AI engine. Install the ARM64 native APK build to chat with a model.",
                )
            }
        }

        items(visibleModels, key = { it.id }) { model ->
            val fit = JarvisSampleCatalog.evaluateFit(
                model = model,
                availablePhysicalRamGb = state.hardwareProfile.availableRamGb,
                maxModelRamMb = state.maxModelRamMb,
                freeStorageBytes = freeStorageBytes,
            )
            SimpleModelCard(
                model = model,
                isRecommended = !anyInstalled && model.id == recommendedId,
                fitFits = fit.fits,
                fitDisableReason = fit.reason,
                onDownloadOrResume = {
                    if (state.offlineOnly) {
                        offlineConfirmTarget = model
                    } else {
                        onStartOneTapDownload(model.id, false, true)
                    }
                },
                onCancelDownload = { onCancelDownload(model.id) },
                onDeleteModel = { deleteDialogTarget = model },
                onLoad = { onLoadModel(model.id) },
                onUnload = onUnloadModel,
            )
        }

        item {
            VisionProjectorCard(
                mmprojName = state.visionMmprojName,
                isVisionReady = state.isVisionReady,
                activeModelName = state.activeModel?.let { JarvisSampleCatalog.friendlyNameFor(it) },
                onImport = { mmprojPicker.launch(arrayOf("*/*")) },
                onRemove = onRemoveVisionProjector,
            )
        }

        item {
            HairlineCard(
                onClick = onOpenAdvanced,
                modifier = Modifier.testTag("models_open_advanced"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Advanced model options",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Import a file from storage, use a custom URL, or tune memory settings",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = "Open advanced model options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun VisionProjectorCard(
    mmprojName: String?,
    isVisionReady: Boolean,
    activeModelName: String?,
    onImport: () -> Unit,
    onRemove: () -> Unit,
) {
    HairlineCard(modifier = Modifier.testTag("models_vision_card")) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Vision add-on (mmproj)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TelemetryPill(
                    label = when {
                        isVisionReady -> "Sees images"
                        mmprojName != null -> "Waiting"
                        else -> "OCR only"
                    },
                    accentColor = when {
                        isVisionReady -> NominalGreen
                        mmprojName != null -> CautionAmber
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Text(
                text = when {
                    isVisionReady && activeModelName != null ->
                        "Active with $activeModelName ($mmprojName). Attached photos are analyzed visually offline."
                    mmprojName != null && activeModelName != null ->
                        "Saved $mmprojName, but it does not match $activeModelName. Images fall back to offline OCR."
                    mmprojName != null ->
                        "Saved $mmprojName. Load its matching vision GGUF model (such as SmolVLM, Qwen2.5-VL, or Gemma 3 4B) to enable visual chat."
                    else ->
                        "Optional: import a matching mmproj .gguf file to describe photos visually. Without it, PALM reads text in images via offline OCR."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onImport,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("models_import_mmproj_button"),
                ) {
                    Text(if (mmprojName == null) "Import mmproj" else "Replace")
                }
                if (mmprojName != null) {
                    TextButton(
                        onClick = onRemove,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("models_remove_mmproj_button"),
                    ) {
                        Text("Remove")
                    }
                }
            }
        }
    }
}

@Composable
private fun SimpleModelCard(
    model: LocalModelSpec,
    isRecommended: Boolean,
    fitFits: Boolean,
    fitDisableReason: String?,
    onDownloadOrResume: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteModel: () -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val friendlyName = JarvisSampleCatalog.friendlyNameFor(model)
    val description = JarvisSampleCatalog.plainDescriptionFor(model)
    val licenseNote = JarvisSampleCatalog.licenseRestrictionFor(model)
    val sizeLabel = formatModelSize(model.expectedBytes, model.fileSizeGb)
    val ramLabel = String.format(Locale.US, "%.1f GB", model.estimatedRamGb)
    val isDownloading = model.downloadState == ModelDownloadState.DOWNLOADING ||
        model.downloadState == ModelDownloadState.QUEUED ||
        model.downloadState == ModelDownloadState.VERIFYING_SHA256
    val hasDownloadSource = model.downloadUrl.isNotBlank() && model.expectedSha256.length == 64

    HairlineCard(
        highlighted = model.isLoaded || isRecommended,
        modifier = Modifier.testTag("model_card_${model.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = friendlyName,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            when {
                model.isLoaded -> TelemetryPill(label = "ACTIVE", accentColor = NominalGreen)
                model.isInstalledOnDisk -> TelemetryPill(label = "READY", accentColor = MaterialTheme.colorScheme.primary)
                isDownloading -> TelemetryPill(
                    label = if (model.downloadState == ModelDownloadState.VERIFYING_SHA256) "CHECKING" else "DOWNLOADING",
                    accentColor = MaterialTheme.colorScheme.primary,
                )
                model.downloadState == ModelDownloadState.CANCELLED -> TelemetryPill(
                    label = "PAUSED",
                    accentColor = CautionAmber,
                )
                isRecommended -> TelemetryPill(label = "RECOMMENDED", accentColor = NominalGreen)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Download $sizeLabel · Needs $ramLabel memory",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "License: ${model.license.ifBlank { "Provided by you" }}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (model.modelCardUrl.startsWith("https://")) {
                TextButton(
                    onClick = { runCatching { uriHandler.openUri(model.modelCardUrl) } },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("model_card_link_${model.id}"),
                ) {
                    Text(
                        text = "Details",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }

        if (!licenseNote.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = licenseNote,
                style = MaterialTheme.typography.bodySmall,
                color = CautionAmber,
            )
        }

        if (!fitFits && !fitDisableReason.isNullOrBlank() && !model.isLoaded && !isDownloading) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = fitDisableReason,
                style = MaterialTheme.typography.bodySmall,
                color = AlertRed,
            )
        }

        if (!model.errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = model.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (model.downloadState == ModelDownloadState.CANCELLED) CautionAmber else AlertRed,
            )
        }

        if (isDownloading) {
            Spacer(modifier = Modifier.height(12.dp))
            val pct = (model.downloadProgress * 100).toInt().coerceIn(0, 100)
            LinearProgressIndicator(
                progress = { model.downloadProgress },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (model.downloadState == ModelDownloadState.VERIFYING_SHA256) {
                    "Checking file integrity..."
                } else {
                    "$pct% downloaded"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                model.isLoaded -> {
                    OutlinedButton(
                        onClick = onUnload,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("unload_${model.id}"),
                    ) {
                        Text("Unload")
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
                        enabled = fitFits,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("load_${model.id}"),
                    ) {
                        Text("Use this model")
                    }
                    OutlinedButton(
                        onClick = onDeleteModel,
                        modifier = Modifier.testTag("delete_${model.id}"),
                    ) {
                        Text("Delete")
                    }
                }
                isDownloading -> {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("cancel_dl_${model.id}"),
                    ) {
                        Text("Cancel download")
                    }
                }
                hasDownloadSource -> {
                    Button(
                        onClick = onDownloadOrResume,
                        enabled = fitFits,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isRecommended) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (isRecommended) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("download_${model.id}"),
                    ) {
                        Text(
                            when (model.downloadState) {
                                ModelDownloadState.CANCELLED -> "Resume download"
                                ModelDownloadState.FAILED -> "Try again"
                                else -> "Download"
                            }
                        )
                    }
                    if (model.downloadState == ModelDownloadState.CANCELLED ||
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
                else -> {
                    OutlinedButton(
                        onClick = onDeleteModel,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("delete_${model.id}"),
                    ) {
                        Text("Remove")
                    }
                }
            }
        }
    }
}

internal fun formatModelSize(expectedBytes: Long, fallbackGb: Float): String {
    val bytes = if (expectedBytes > 0L) expectedBytes else (fallbackGb * 1024f * 1024f * 1024f).toLong()
    val gb = bytes / (1024f * 1024f * 1024f)
    return if (gb >= 1.0f) {
        String.format(Locale.US, "%.1f GB", gb)
    } else {
        val mb = (bytes / (1024f * 1024f)).toInt().coerceAtLeast(1)
        "$mb MB"
    }
}
