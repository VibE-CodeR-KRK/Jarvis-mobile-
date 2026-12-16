package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.ui.components.HairlineCard
import com.example.ui.theme.CautionAmber
import java.util.Locale

@Composable
internal fun FirstLaunchSetupCard(
    setupModel: LocalModelSpec?,
    fallbackFitReason: String?,
    availableRamGb: Float,
    freeStorageGb: Float,
    onPrimaryAction: (LocalModelSpec) -> Unit,
    onCancelDownload: (String) -> Unit,
    onSeeAllModels: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Run AI privately on this phone",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Download one compact model once, then chat completely offline.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (setupModel != null) {
            val friendlyName = JarvisSampleCatalog.friendlyNameFor(setupModel)
            val sizeLabel = formatModelSize(setupModel.expectedBytes, setupModel.fileSizeGb)
            val ramLabel = String.format(Locale.US, "%.1f GB", setupModel.estimatedRamGb)
            val licenseNote = JarvisSampleCatalog.licenseRestrictionFor(setupModel)
            val isDownloading = setupModel.downloadState == ModelDownloadState.DOWNLOADING ||
                setupModel.downloadState == ModelDownloadState.QUEUED ||
                setupModel.downloadState == ModelDownloadState.VERIFYING_SHA256

            HairlineCard(highlighted = true) {
                Text(
                    text = "Recommended for your phone",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = friendlyName,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = JarvisSampleCatalog.plainDescriptionFor(setupModel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Download $sizeLabel · Needs $ramLabel memory · ${setupModel.license}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!licenseNote.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = licenseNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = CautionAmber,
                    )
                }

                if (availableRamGb > 0f || freeStorageGb > 0f) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Available now: ${String.format(Locale.US, "%.1f GB", availableRamGb)} memory · ${String.format(Locale.US, "%.1f GB", freeStorageGb)} storage",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (!setupModel.errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = setupModel.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = CautionAmber,
                    )
                }

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(16.dp))
                    val pct = (setupModel.downloadProgress * 100).toInt().coerceIn(0, 100)
                    LinearProgressIndicator(
                        progress = { setupModel.downloadProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (setupModel.downloadState == ModelDownloadState.VERIFYING_SHA256) {
                            "Checking file integrity before opening Chat..."
                        } else {
                            "$pct% downloaded — Chat opens automatically when ready."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedButton(
                        onClick = { onCancelDownload(setupModel.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = ChatSpacing.MinTouchTarget)
                            .testTag("first_launch_cancel_button"),
                    ) {
                        Text("Cancel download")
                    }
                } else {
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { onPrimaryAction(setupModel) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("first_launch_download_button"),
                    ) {
                        Text(
                            when (setupModel.downloadState) {
                                ModelDownloadState.CANCELLED -> "Resume download"
                                ModelDownloadState.FAILED -> "Try again"
                                else -> "Download and start"
                            }
                        )
                    }
                }
            }
        } else {
            HairlineCard {
                Text(
                    text = "Not enough space or memory right now",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = fallbackFitReason
                        ?: "Close other apps or free up storage, then check Models to choose one.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        TextButton(
            onClick = onSeeAllModels,
            modifier = Modifier.testTag("first_launch_see_all_models"),
        ) {
            Text("See all models")
        }
    }
}
