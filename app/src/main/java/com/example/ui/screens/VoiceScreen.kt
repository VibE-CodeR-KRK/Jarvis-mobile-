package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.ui.JarvisUiState
import com.example.voice.PiperSha256Validator
import com.example.voice.PiperVoiceCatalog
import com.example.voice.PiperVoiceDownloadState
import com.example.voice.PiperVoiceSpec
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.SubScreenTopBar
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun VoiceScreen(
    state: JarvisUiState,
    onBack: () -> Unit,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onPermissionChanged: () -> Unit,
    onSpeakOffline: () -> Unit,
    onStopSpeaking: () -> Unit,
    onWakeWordClick: () -> Unit,
    onSendTranscriptToChat: (String) -> Unit,
    onSelectTtsVoice: (String) -> Unit = {},
    onDownloadPiperVoice: (voiceId: String, expectedSha256: String, allowThisDownloadOffline: Boolean) -> Unit = { _, _, _ -> },
    onDeletePiperVoice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val voice = state.voiceState
    var downloadDialogTarget by remember { mutableStateOf<PiperVoiceSpec?>(null) }
    var sha256Input by remember { mutableStateOf("") }

    downloadDialogTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { downloadDialogTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Download ${target.displayName}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = buildString {
                            append("Downloads ~${target.estimatedSizeMb} MB over HTTPS from k2-fsa/sherpa-onnx releases into app-private storage. ")
                            append("Estimated RAM when speaking: ~${target.estimatedRamMb} MB (released immediately after speaking).\n\n")
                            append("Enter the verified 64-character SHA-256 checksum for this archive so PALM can verify integrity before saving.")
                            if (state.offlineOnly) append("\n\nOffline mode stays ON after this download.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = sha256Input,
                        onValueChange = { sha256Input = it },
                        label = { Text("SHA-256 checksum (64 hex chars)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_piper_sha256_input"),
                    )
                    val trimmedSha = sha256Input.trim()
                    val isShaValid = PiperSha256Validator.isValidSha256Hex(trimmedSha)
                    if (trimmedSha.isNotEmpty() && !isShaValid) {
                        Text(
                            text = "Must be exactly 64 hexadecimal characters (0–9, a–f).",
                            style = MaterialTheme.typography.labelSmall,
                            color = CautionAmber,
                        )
                    }
                    Text(
                        text = target.licenseNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = PiperSha256Validator.isValidSha256Hex(sha256Input),
                    onClick = {
                        val sha = sha256Input.trim()
                        downloadDialogTarget = null
                        sha256Input = ""
                        onDownloadPiperVoice(target.id, sha, state.offlineOnly)
                    },
                    modifier = Modifier.testTag("voice_piper_confirm_download"),
                ) {
                    Text("Verify & download")
                }
            },
            dismissButton = {
                TextButton(onClick = { downloadDialogTarget = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onPermissionChanged()
        if (granted) {
            onStartListening()
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val mutedColor = MaterialTheme.colorScheme.outlineVariant

    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Voice Assistant",
            subtitle = "Android On-Device SpeechRecognizer + Offline TTS",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                PrototypeDisclosureBanner(
                    text = if (state.isOnDeviceSttAvailable) {
                        "Android 12+ On-Device SpeechRecognizer detected. Audio stays offline and never falls back to cloud STT."
                    } else {
                        "Android On-Device SpeechRecognizer is not available on this device/ROM. Cloud fallback is strictly blocked."
                    },
                )
            }

            item {
                HairlineCard(highlighted = voice.isListening || voice.isSpeaking) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelemetryPill(
                            label = when {
                                voice.isListening -> "ON-DEVICE STT ACTIVE"
                                voice.isSpeaking -> "SPEAKING OFFLINE"
                                state.isOnDeviceSttAvailable -> "STT READY"
                                else -> "STT PACK MISSING"
                            },
                            accentColor = when {
                                voice.isListening || voice.isSpeaking -> NominalGreen
                                state.isOnDeviceSttAvailable -> primaryColor
                                else -> CautionAmber
                            },
                        )
                        val selectedVoiceLabel = if (state.selectedTtsVoiceId == PiperVoiceCatalog.VOICE_ID_SYSTEM_TTS) {
                            voice.ttsVoiceLabel
                        } else {
                            state.piperVoices.firstOrNull { it.id == state.selectedTtsVoiceId }?.displayName
                                ?: voice.ttsVoiceLabel
                        }
                        Text(
                            text = selectedVoiceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                    ) {
                        val bars = 32
                        val stepX = size.width / bars
                        val centerY = size.height / 2f
                        for (i in 0 until bars) {
                            val amp = if (voice.isListening) {
                                (0.2f + 0.75f * voice.waveformPhase * abs(sin((i + 1) * 0.45f)))
                                    .coerceIn(0.15f, 1.0f)
                            } else {
                                0.14f
                            }
                            val halfH = (size.height * 0.45f) * amp
                            val x = i * stepX + stepX / 2f
                            drawLine(
                                color = if (voice.isListening) primaryColor else mutedColor,
                                start = Offset(x, centerY - halfH),
                                end = Offset(x, centerY + halfH),
                                strokeWidth = 5f,
                                cap = StrokeCap.Round,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = voice.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (voice.lastTranscript.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = voice.lastTranscript,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(
                                    if (voice.isListening) MaterialTheme.colorScheme.errorContainer
                                    else MaterialTheme.colorScheme.primary
                                )
                                .border(
                                    1.dp,
                                    if (voice.isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    CircleShape,
                                )
                                .clickable {
                                    if (voice.isListening) {
                                        onStopListening()
                                    } else {
                                        val hasMic = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO,
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (hasMic) {
                                            onStartListening()
                                        } else {
                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                }
                                .testTag("voice_ptt_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (voice.isListening) Icons.Outlined.Stop else Icons.Outlined.Mic,
                                contentDescription = if (voice.isListening) "Stop listening" else "Push to talk",
                                tint = if (voice.isListening) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onPrimary,
                            )
                        }

                        Button(
                            onClick = { onSendTranscriptToChat(voice.lastTranscript) },
                            enabled = !voice.isListening && voice.lastTranscript.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_send_to_chat"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Send to Chat")
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = if (voice.isSpeaking) onStopSpeaking else onSpeakOffline,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.VolumeUp,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (voice.isSpeaking) "Stop TTS" else "Speak Offline")
                        }
                    }
                }
            }

            item {
                HairlineCard {
                    Text(
                        text = "Offline Voices (Piper / sherpa-onnx)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (state.isSherpaRuntimeBundled) {
                            "sherpa-onnx runtime detected (Apache-2.0). Voices load only while speaking and are released immediately afterwards."
                        } else {
                            "Optional downloads keep the base APK small. The sherpa-onnx AAR (Apache-2.0) is not bundled in this build, so Android TTS stays active as the fallback."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    val isSystemSelected = state.selectedTtsVoiceId == PiperVoiceCatalog.VOICE_ID_SYSTEM_TTS
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectTtsVoice(PiperVoiceCatalog.VOICE_ID_SYSTEM_TTS) }
                            .padding(vertical = 8.dp)
                            .testTag("voice_picker_system_tts"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Android built-in TextToSpeech (fallback)",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isSystemSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Uses zero extra APK space and works out of the box.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (isSystemSelected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected voice",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    state.piperVoices.forEach { spec ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        val isSelected = state.selectedTtsVoiceId == spec.id
                        val isBusy = spec.downloadState == PiperVoiceDownloadState.DOWNLOADING ||
                            spec.downloadState == PiperVoiceDownloadState.VERIFYING_SHA256
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = spec.isInstalled) { onSelectTtsVoice(spec.id) },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = spec.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                    val sizeLabel = if (spec.measuredSizeBytes > 0L) {
                                        "Saved ${"%.1f".format(spec.measuredSizeBytes / (1024f * 1024f))} MB"
                                    } else {
                                        "~${spec.estimatedSizeMb} MB download"
                                    }
                                    val ramLabel = spec.measuredPeakRamMb?.let { " · Peak ~${it} MB RAM" }
                                        ?: " · Est. ~${spec.estimatedRamMb} MB RAM"
                                    Text(
                                        text = "${spec.languageLabel} · ${spec.qualityLabel} · $sizeLabel$ramLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = "Selected voice",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            if (isBusy) {
                                if (spec.downloadState == PiperVoiceDownloadState.VERIFYING_SHA256 || spec.downloadProgress <= 0f) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(
                                        progress = { spec.downloadProgress },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                Text(
                                    text = when {
                                        spec.downloadState == PiperVoiceDownloadState.VERIFYING_SHA256 ->
                                            "Verifying SHA-256 checksum..."
                                        spec.downloadProgress <= 0f ->
                                            "Downloading voice pack..."
                                        else ->
                                            "Downloading ${(spec.downloadProgress * 100).toInt()}%..."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!spec.errorMessage.isNullOrBlank()) {
                                Text(
                                    text = spec.errorMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CautionAmber,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (spec.isInstalled) {
                                    OutlinedButton(
                                        onClick = { onSelectTtsVoice(spec.id) },
                                        enabled = !isSelected,
                                        modifier = Modifier.testTag("voice_piper_select_${spec.id}"),
                                    ) {
                                        Text(if (isSelected) "Active" else "Use voice")
                                    }
                                    OutlinedButton(
                                        onClick = { onDeletePiperVoice(spec.id) },
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                        modifier = Modifier.testTag("voice_piper_delete_${spec.id}"),
                                    ) {
                                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Delete")
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = {
                                            sha256Input = spec.expectedSha256
                                            downloadDialogTarget = spec
                                        },
                                        enabled = !isBusy,
                                        modifier = Modifier.testTag("voice_piper_download_${spec.id}"),
                                    ) {
                                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Download")
                                    }
                                }
                            }
                        }
                    }
                }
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
                                text = "Wake-Word Detection",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Requires custom native Sherpa-ONNX KWS integration (not active in v1). Use Push-to-Talk.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = false,
                            onCheckedChange = { onWakeWordClick() },
                            modifier = Modifier.testTag("voice_wakeword_switch"),
                        )
                    }
                }
            }
        }
    }
}
