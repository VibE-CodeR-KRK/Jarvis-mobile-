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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.PermissionStatus
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.SubScreenTopBar
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen

@Composable
fun PermissionsScreen(
    state: JarvisUiState,
    onBack: () -> Unit,
    onTogglePermission: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Permissions Dashboard",
            subtitle = "Zero-hidden-access user-controlled scopes",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                PrototypeDisclosureBanner(
                    text = "Toggles below simulate permission states in the prototype. On physical Android 12+ devices, MediaProjection and AccessibilityService require explicit OS consent dialogs.",
                )
            }

            items(state.permissions, key = { it.id }) { perm ->
                val isGranted = perm.status == PermissionStatus.GRANTED_SIMULATED
                HairlineCard(highlighted = isGranted) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelemetryPill(
                            label = perm.status.label.uppercase(),
                            accentColor = when {
                                isGranted -> NominalGreen
                                perm.isSensitive -> CautionAmber
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Switch(
                            checked = isGranted,
                            onCheckedChange = { onTogglePermission(perm.id) },
                            modifier = Modifier.testTag("perm_switch_${perm.id}"),
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = perm.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = perm.androidApi,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = perm.purpose,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Scope: ${perm.scopeLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Policy: ${perm.playPolicyNote}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
