package com.example.ui.screens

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
import com.example.domain.model.SensitivityLevel
import com.example.ui.JarvisUiState
import com.example.ui.components.ActionConfirmationDialog
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.SectionHeader
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.AlertRed
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen

@Composable
fun AgentScreen(
    state: JarvisUiState,
    onToggleScreenCapture: () -> Unit,
    onAskAboutScreenInChat: () -> Unit,
    onQueueWorkflow: (title: String, targetApp: String, sensitivity: SensitivityLevel) -> Unit,
    onApproveAction: (String) -> Unit,
    onDenyAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dialogAction by remember { mutableStateOf<AgentActionLog?>(null) }

    dialogAction?.let { pending ->
        ActionConfirmationDialog(
            title = pending.title,
            prompt = pending.confirmationPrompt ?: "Authorize this AccessibilityService step?",
            targetApp = pending.targetApp,
            onApprove = {
                onApproveAction(pending.id)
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
                title = "Agent & Screen",
                subtitle = "User-directed Accessibility workflows + explicit MediaProjection",
            )
        }

        item {
            PrototypeDisclosureBanner(
                text = "Prototype simulation: Real AccessibilityService & MediaProjection bindings require Android OS authorization on physical devices.",
            )
        }

        // Screen Intelligence Panel
        item {
            HairlineCard(highlighted = state.isScreenSessionActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.ScreenshotMonitor,
                            contentDescription = "Screen intelligence",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Screen Intelligence",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    TelemetryPill(
                        label = if (state.isScreenSessionActive) "VISIBLE CAPTURE ON" else "IDLE",
                        accentColor = if (state.isScreenSessionActive) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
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

                Spacer(modifier = Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Detected Accessible UI Nodes (Sample)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.screenCapture.detectedUiElements.forEach { node ->
                        Text(
                            text = "• [${node.role}] ${node.label} ${node.boundsSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onToggleScreenCapture,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("agent_toggle_capture_button"),
                    ) {
                        Text(if (state.isScreenSessionActive) "Stop Session" else "Capture Frame")
                    }
                    OutlinedButton(
                        onClick = onAskAboutScreenInChat,
                        modifier = Modifier.testTag("agent_ask_screen_button"),
                    ) {
                        Text("Ask in Chat")
                    }
                }
            }
        }

        // Quick dispatch prototype workflows
        item {
            SectionHeader(
                title = "Test Agent Guardrails",
                subtitle = "Compare read-only execution vs mandatory approval gates",
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        onQueueWorkflow(
                            "Read Battery Stats Screen",
                            "MIUI Security",
                            SensitivityLevel.READ_ONLY,
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("agent_queue_readonly"),
                ) {
                    Text("Run Read-Only")
                }
                OutlinedButton(
                    onClick = {
                        onQueueWorkflow(
                            "Toggle Airplane Mode",
                            "System Quick Settings",
                            SensitivityLevel.SENSITIVE_ACTION,
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("agent_queue_sensitive"),
                ) {
                    Text("Queue Sensitive")
                }
            }
        }

        item {
            SectionHeader(
                title = "Activity Log",
                subtitle = "Execution traces & human-in-the-loop checkpoints",
            )
        }

        items(state.agentLogs, key = { it.id }) { log ->
            AgentLogCard(
                log = log,
                onReviewPending = { dialogAction = log },
            )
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
