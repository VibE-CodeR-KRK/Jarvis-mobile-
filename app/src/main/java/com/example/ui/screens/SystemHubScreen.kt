package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.PermissionStatus
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen

@Composable
fun SystemHubScreen(
    state: JarvisUiState,
    onOpenVoice: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenMonitor: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activePermissions = state.permissions.count { it.status == PermissionStatus.GRANTED }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SectionHeader(
                title = "System & Architecture",
                subtitle = "Local memory, voice pipeline, permissions, telemetry, and runtime policy",
            )
        }

        item {
            HairlineCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.hardwareProfile.deviceName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${"%.2f".format(state.hardwareProfile.availableRamGb)} / ${"%.1f".format(state.hardwareProfile.physicalRamGb)} GB physical RAM free · ${state.hardwareProfile.abi}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TelemetryPill(
                        label = if (state.offlineOnly) "AIR-GAPPED" else "LOCAL",
                        accentColor = if (state.offlineOnly) NominalGreen else CautionAmber,
                    )
                }
            }
        }

        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                SystemDirectoryRow(
                    icon = Icons.Outlined.Mic,
                    title = "Voice Assistant",
                    summary = "${state.voiceState.selectedSttEngine.label} · ${state.voiceState.ttsVoiceLabel}",
                    onClick = onOpenVoice,
                    testTag = "system_nav_voice",
                )
                SystemDirectoryRow(
                    icon = Icons.Outlined.Psychology,
                    title = "Memory Manager",
                    summary = "Deferred in V1 · ${state.memoryFacts.size} local notes · ${state.conversations.size} threads",
                    onClick = onOpenMemory,
                    testTag = "system_nav_memory",
                )
                SystemDirectoryRow(
                    icon = Icons.Outlined.Shield,
                    title = "Permissions Dashboard",
                    summary = "$activePermissions of ${state.permissions.size} OS permissions active",
                    onClick = onOpenPermissions,
                    testTag = "system_nav_permissions",
                )
                SystemDirectoryRow(
                    icon = Icons.Outlined.Speed,
                    title = "Device Performance Monitor",
                    summary = "${state.hardwareProfile.thermalState} · ${"%.1f".format(state.hardwareProfile.freeStorageGb)} GB free",
                    onClick = onOpenMonitor,
                    testTag = "system_nav_monitor",
                )
                SystemDirectoryRow(
                    icon = Icons.Outlined.Settings,
                    title = "Settings & Runtime Policy",
                    summary = "Max RAM ${state.maxModelRamMb} MB · Ctx ${state.contextWindow} · Unload ${state.autoUnloadMinutes}m",
                    onClick = onOpenSettings,
                    testTag = "system_nav_settings",
                )
            }
        }
    }
}

@Composable
private fun SystemDirectoryRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    }
}
