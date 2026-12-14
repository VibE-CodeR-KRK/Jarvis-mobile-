package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ScreenshotMonitor
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.PermissionStatus
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.RamAllocationBar
import com.example.ui.components.SectionHeader
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen

@Composable
fun HomeScreen(
    state: JarvisUiState,
    onOpenChat: (String?) -> Unit,
    onOpenModels: () -> Unit,
    onOpenAgent: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenMonitor: () -> Unit,
    onOpenPermissions: () -> Unit,
    onUnloadModel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeModel = state.activeModel

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "PALM",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "The Power of AI in Your Palm",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TelemetryPill(
                        label = if (state.offlineOnly) "OFFLINE DEFAULT" else "DOWNLOADS ON",
                        accentColor = if (state.offlineOnly) NominalGreen else CautionAmber,
                    )
                }

                Text(
                    text = if (activeModel != null) {
                        "${activeModel.displayName} active in llama.cpp."
                    } else {
                        "Local runtime idle. Load a verified GGUF model."
                    },
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )

                Text(
                    text = "${state.hardwareProfile.deviceName} · ${state.hardwareProfile.androidVersion} · ${state.hardwareProfile.abi}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!state.isNativeLlamaAvailable) {
            item {
                PrototypeDisclosureBanner(
                    text = "Native libjarvis_llama.so is not packaged in this build (Android NDK + third_party/llama.cpp required). Local storage, verified downloads, hardware probes, view-only MediaProjection, and on-device Voice APIs are active.",
                )
            }
        }

        item {
            HairlineCard(highlighted = activeModel != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Memory,
                            contentDescription = "Active runtime",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = activeModel?.compatibleBackend?.displayName
                                ?: if (state.isNativeLlamaAvailable) "llama.cpp Ready (Idle)" else "llama.cpp (NDK Build Pending)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (activeModel != null) {
                        TelemetryPill(
                            label = "${activeModel.quantization.label} · ${state.contextWindow} ctx",
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                RamAllocationBar(budget = state.ramBudget)
                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { onOpenChat(state.activeConversationId) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_open_chat_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Chat,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open Chat")
                    }
                    if (activeModel != null) {
                        OutlinedButton(
                            onClick = onUnloadModel,
                            modifier = Modifier.testTag("home_unload_model_button"),
                        ) {
                            Text("Unload")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onOpenModels,
                            modifier = Modifier.testTag("home_load_model_button"),
                        ) {
                            Text("Models")
                        }
                    }
                }
            }
        }

        if (state.pendingConfirmationCount > 0) {
            item {
                HairlineCard(
                    onClick = onOpenAgent,
                    modifier = Modifier.testTag("home_pending_agent_card"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            TelemetryPill(
                                label = "${state.pendingConfirmationCount} AGENT ACTION AWAITING APPROVAL",
                                accentColor = CautionAmber,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Pending audit entries stay paused until you review them. PALM V1 does not launch apps or control your device.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                            contentDescription = "Inspect agent queue",
                            tint = CautionAmber,
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(
                title = "Subsystems",
                subtitle = "Direct entry to voice, screen context, and live telemetry",
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HairlineCard(
                    onClick = onOpenVoice,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_voice_tile"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Mic,
                        contentDescription = "Voice Assistant",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Voice Console",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (state.isOnDeviceSttAvailable) "On-device STT ready" else "Check device pack",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = state.voiceState.ttsVoiceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CompactSubsystemRow(
                        icon = Icons.Outlined.ScreenshotMonitor,
                        title = "Screen View",
                        meta = if (state.screenCapture.isExplicitVisibleSession) "Metadata ready" else "View-only idle",
                        onClick = onOpenAgent,
                        testTag = "home_screen_tile",
                    )
                    CompactSubsystemRow(
                        icon = Icons.Outlined.Speed,
                        title = "Hardware Monitor",
                        meta = "${"%.1f".format(state.hardwareProfile.freeStorageGb)} GB free · ${state.hardwareProfile.batteryTempC}°C",
                        onClick = onOpenMonitor,
                        testTag = "home_monitor_tile",
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                    .clickable(onClick = onOpenPermissions)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag("home_permissions_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = "Permissions",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Permissions Dashboard",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                val grantedCount = state.permissions.count { it.status == PermissionStatus.GRANTED }
                Text(
                    text = "$grantedCount / ${state.permissions.size} granted",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SectionHeader(
                title = "Local Threads",
                subtitle = "Persisted on-device in Room SQLite (${state.conversations.size})",
            )
        }

        if (state.conversations.isEmpty()) {
            item {
                HairlineCard {
                    Text(
                        text = "No local threads yet. Start a conversation once a GGUF model is loaded.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(state.conversations.take(5), key = { it.id }) { conv ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .clickable { onOpenChat(conv.id) }
                        .padding(vertical = 10.dp, horizontal = 4.dp)
                        .testTag("home_thread_${conv.id}"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = conv.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = conv.modelId,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
private fun CompactSubsystemRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    meta: String,
    onClick: () -> Unit,
    testTag: String,
) {
    HairlineCard(
        onClick = onClick,
        modifier = Modifier.testTag(testTag),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = meta,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
