package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    onRefreshPermissions: () -> Unit,
    createMediaProjectionIntent: () -> Intent,
    onMediaProjectionResult: (Int, Intent?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { onRefreshPermissions() }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { onRefreshPermissions() }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        onMediaProjectionResult(res.resultCode, res.data)
        onRefreshPermissions()
    }

    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Permissions Dashboard",
            subtitle = "Real Android OS permission & service status",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                PrototypeDisclosureBanner(
                    text = "Status reflects actual OS grants. Sensitive permissions are requested only when you tap an action.",
                )
            }

            if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
                item {
                    HairlineCard {
                        Text(
                            text = "MIUI / Xiaomi Background Reliability",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "MIUI battery optimization may suspend long GGUF downloads. Set PALM Battery Saver to 'No restrictions' in App Info if needed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            },
                        ) {
                            Text("Open App Info")
                        }
                    }
                }
            }

            items(state.permissions, key = { it.id }) { perm ->
                val isGranted = perm.status == PermissionStatus.GRANTED
                val statusLabel = when (perm.id) {
                    "perm_mediaprojection" -> if (isGranted) "SESSION ACTIVE" else "PER-SESSION CONSENT"
                    else -> if (isGranted) "GRANTED" else "NOT GRANTED"
                }

                HairlineCard(highlighted = isGranted) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelemetryPill(
                            label = statusLabel,
                            accentColor = when {
                                isGranted -> NominalGreen
                                perm.isSensitive -> CautionAmber
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )

                        OutlinedButton(
                            onClick = {
                                when (perm.id) {
                                    "perm_mic" -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    "perm_notifications" -> {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = Uri.fromParts("package", context.packageName, null)
                                            }
                                            context.startActivity(intent)
                                        }
                                    }
                                    "perm_mediaprojection" -> projectionLauncher.launch(createMediaProjectionIntent())
                                }
                            },
                            enabled = when (perm.id) {
                                "perm_notifications" -> !isGranted
                                else -> true
                            },
                            modifier = Modifier.testTag("perm_action_${perm.id}"),
                        ) {
                            Text(
                                when (perm.id) {
                                    "perm_mediaprojection" -> "Request View"
                                    "perm_notifications" -> if (isGranted) {
                                        "Enabled"
                                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        "Grant"
                                    } else {
                                        "App Info"
                                    }
                                    else -> if (isGranted) "Granted" else "Grant"
                                }
                            )
                        }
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
