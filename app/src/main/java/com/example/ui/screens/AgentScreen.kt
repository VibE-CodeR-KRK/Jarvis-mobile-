package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.ScreenshotMonitor
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStepStatus
import com.example.ui.JarvisUiState
import com.example.ui.components.ActionConfirmationDialog
import com.example.ui.components.HairlineCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.AlertRed
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen

@Composable
fun AgentScreen(
    state: JarvisUiState,
    createMediaProjectionIntent: () -> Intent,
    onMediaProjectionResult: (Int, Intent?) -> Unit,
    onStopScreenCapture: () -> Unit,
    onClearScreenCapture: () -> Unit,
    onAskAboutScreenInChat: () -> Unit,
    onApproveAction: (AgentActionLog) -> Unit,
    onDenyAction: (String) -> Unit,
    onRefreshPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dialogAction by remember { mutableStateOf<AgentActionLog?>(null) }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        onMediaProjectionResult(result.resultCode, result.data)
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onRefreshPermissions()
    }

    dialogAction?.let { pending ->
        ActionConfirmationDialog(
            title = pending.title,
            prompt = pending.confirmationPrompt
                ?: "Record your decision for this local audit entry? PALM V1 does not launch apps or control your device.",
            targetApp = pending.targetApp,
            onApprove = {
                onApproveAction(pending)
                dialogAction = null
            },
            onDeny = {
                onDenyAction(pending.id)
                dialogAction = null
            },
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            SectionHeader(
                title = "Screen & Privacy",
                subtitle = "View-only MediaProjection · Basic metadata only · No visual AI or device control",
            )
        }

        // View-only MediaProjection Screen Understanding Card
        item {
            HairlineCard(highlighted = state.isScreenSessionActive || state.screenCapture.isExplicitVisibleSession) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.ScreenshotMonitor,
                            contentDescription = "View-only screen capture",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Screen Frame Capture (MediaProjection)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    TelemetryPill(
                        label = when {
                            state.isScreenSessionActive -> "SHARING ACTIVE"
                            state.screenCapture.isExplicitVisibleSession -> "METADATA READY"
                            else -> "IDLE"
                        },
                        accentColor = when {
                            state.isScreenSessionActive -> CautionAmber
                            state.screenCapture.isExplicitVisibleSession -> NominalGreen
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "${state.screenCapture.sourceApp} · ${state.screenCapture.resolution}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = state.screenCapture.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (!state.areNotificationsEnabled) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(1.dp, CautionAmber.copy(alpha = 0.5f), MaterialTheme.shapes.small)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Notifications are disabled. Android 13+ may hide the active-capture indicator and shade Stop button. Keep PALM open or enable notifications.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Spacer(modifier = Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                modifier = Modifier.testTag("screen_enable_notifications_button"),
                            ) {
                                Text("Enable")
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.isScreenSessionActive) {
                        Button(
                            onClick = onStopScreenCapture,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("screen_stop_sharing_button"),
                        ) {
                            Text("Stop Sharing")
                        }
                    } else {
                        Button(
                            onClick = { mediaProjectionLauncher.launch(createMediaProjectionIntent()) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("agent_toggle_capture_button"),
                        ) {
                            Text("Capture Screen")
                        }
                    }
                    if (state.screenCapture.isExplicitVisibleSession) {
                        OutlinedButton(
                            onClick = onAskAboutScreenInChat,
                            modifier = Modifier.testTag("agent_ask_screen_button"),
                        ) {
                            Text("Send Metadata")
                        }
                        OutlinedButton(
                            onClick = onClearScreenCapture,
                            modifier = Modifier.testTag("screen_clear_button"),
                        ) {
                            Text("Clear")
                        }
                    }
                }
            }
        }

        // Clear V1 Privacy & Scope Matrix Card
        item {
            HairlineCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "PALM V1 Scope & Safety",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    TelemetryPill(
                        label = "VIEW-ONLY",
                        accentColor = NominalGreen,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "• Accessibility device control (taps, swipes, typing, silent UI tree scraping), installed-app enumeration, and automatic app launching are removed from V1.\n" +
                        "• Screen capture is single-frame, per-session consent via Android MediaProjection with a foreground indicator and Stop controls. PALM V1 reports basic frame metadata only (resolution and FLAG_SECURE check) and disposes the bitmap immediately; visual AI analysis is not implemented.\n" +
                        "• Local inference is default; nothing leaves your device unless you explicitly start a download.\n" +
                        "• Full persistent memory edit/export controls are planned for future releases.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            SectionHeader(
                title = "Persisted Audit Log (${state.agentLogs.size})",
                subtitle = "Stored in Room SQLite across app restarts",
            )
        }

        if (state.agentLogs.isEmpty()) {
            item {
                HairlineCard {
                    Text(
                        text = "No agent actions recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(state.agentLogs, key = { it.id }) { log ->
                AgentLogCard(
                    log = log,
                    onReviewPending = { dialogAction = log },
                )
            }
        }
    }
}

@Composable
private fun AgentLogCard(
    log: AgentActionLog,
    onReviewPending: () -> Unit,
) {
    val statusColor = when (log.status) {
        AgentStepStatus.AWAITING_CONFIRMATION -> CautionAmber
        AgentStepStatus.COMPLETED -> NominalGreen
        AgentStepStatus.DENIED -> AlertRed
        AgentStepStatus.RUNNING, AgentStepStatus.QUEUED -> MaterialTheme.colorScheme.primary
    }

    HairlineCard(
        highlighted = log.status == AgentStepStatus.AWAITING_CONFIRMATION,
        modifier = Modifier.testTag("agent_log_${log.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TelemetryPill(label = log.status.label.uppercase(), accentColor = statusColor)
            Text(
                text = "${log.targetApp} · ${log.timestampLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = log.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = log.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Spacer(modifier = Modifier.height(10.dp))

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            log.steps.forEach { step ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = when {
                            step.isDone -> Icons.Outlined.CheckCircle
                            log.status == AgentStepStatus.AWAITING_CONFIRMATION -> Icons.Outlined.Lock
                            else -> Icons.Outlined.RadioButtonUnchecked
                        },
                        contentDescription = null,
                        tint = if (step.isDone) NominalGreen else statusColor,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${step.label} — ${step.detail}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        if (log.status == AgentStepStatus.AWAITING_CONFIRMATION) {
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = onReviewPending,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_review_${log.id}"),
            ) {
                Text("Review & Authorize")
            }
        }
    }
}
