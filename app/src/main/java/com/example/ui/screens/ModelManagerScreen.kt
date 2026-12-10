package com.example.ui.screens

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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.LocalModelSpec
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

@Composable
fun ModelManagerScreen(
    state: JarvisUiState,
    onSelectBackendFilter: (RuntimeBackend?) -> Unit,
    onDownloadModel: (String) -> Unit,
    onLoadModel: (String, RuntimeBackend?) -> Unit,
    onUnloadModel: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
                subtitle = "Open-weight local runtimes · Auto-unload after ${state.autoUnloadMinutes}m idle",
            )
        }

        item {
            PrototypeDisclosureBanner(
                text = "Format isolation enforced: LiteRT-LM (.task/.tflite) and llama.cpp (.gguf) are distinct binaries and are never cross-loaded.",
            )
        }

        item {
            HairlineCard {
                RamAllocationBar(budget = state.ramBudget)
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
                onDownload = { onDownloadModel(model.id) },
                onLoad = { onLoadModel(model.id, model.compatibleBackend) },
                onUnload = onUnloadModel,
                onTestIncompatibleLoad = {
                    val wrongBackend = if (model.compatibleBackend == RuntimeBackend.LITERT_LM) {
                        RuntimeBackend.LLAMA_CPP
                    } else {
                        RuntimeBackend.LITERT_LM
                    }
                    onLoadModel(model.id, wrongBackend)
                },
            )
        }
    }
}

@Composable
private fun ModelCatalogCard(
    model: LocalModelSpec,
    onDownload: () -> Unit,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onTestIncompatibleLoad: () -> Unit,
) {
    val fitStatus = model.evaluateRamFit()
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
                    text = "${model.parameterCount} · ${model.quantization.label} · ${model.format.extension}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (model.isLoaded) {
                TelemetryPill(label = "ACTIVE IN RAM", accentColor = NominalGreen)
            } else {
                TelemetryPill(label = model.compatibleBackend.displayName)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = model.notes,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TelemetryPill(label = fitStatus.label, accentColor = fitColor)
            Text(
                text = "Disk ${model.fileSizeGb}G · RAM ~${model.estimatedRamGb}G · ${model.tpsEstimateMi10T} tok/s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!model.isDownloaded && model.downloadProgress > 0f && model.downloadProgress < 1f) {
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
                }
                model.isDownloaded -> {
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
                        onClick = onTestIncompatibleLoad,
                        modifier = Modifier.testTag("mismatch_check_${model.id}"),
                    ) {
                        Text("Verify Guard")
                    }
                }
                else -> {
                    Button(
                        onClick = onDownload,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("download_${model.id}"),
                    ) {
                        Text("Simulate Download (${model.fileSizeGb} GB)")
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                }
            }
        }
    }
}
