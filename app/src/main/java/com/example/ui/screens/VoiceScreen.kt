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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.online.OnlineTtsLimits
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

@OptIn(ExperimentalLayoutApi::class)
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
    onSetWakeWordEnabled: (Boolean) -> Unit = {},
    onAcknowledgeWakeWordConsent: () -> Unit = {},
    onSetSpeechSpeedPercent: (Int) -> Unit = {},
    onSaveOnlineTtsConfig: (enabled: Boolean, baseUrl: String, model: String, voice: String, apiKey: String?) -> Unit = { _, _, _, _, _ -> },
    onDeleteOnlineTtsKey: () -> Unit = {},
    getMaskedOnlineTtsKey: () -> String? = { null },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val voice = state.voiceState
    var downloadDialogTarget by remember { mutableStateOf<PiperVoiceSpec?>(null) }
    var sha256Input by remember { mutableStateOf("") }
    var showWakeWordConsentDialog by remember { mutableStateOf(false) }
    var pendingWakeWordAfterMicPermission by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onPermissionChanged()
        val enableWakeWord = pendingWakeWordAfterMicPermission
        pendingWakeWordAfterMicPermission = false
        if (granted) {
            if (enableWakeWord) {
                onSetWakeWordEnabled(true)
            } else {
                onStartListening()
            }
        }
    }

    fun proceedWithWakeWordEnable() {
        if (!state.isOnDeviceSttAvailable) {
            onSetWakeWordEnabled(true)
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            onSetWakeWordEnabled(true)
        } else {
            pendingWakeWordAfterMicPermission = true
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    if (showWakeWordConsentDialog) {
        AlertDialog(
            onDismissRequest = { showWakeWordConsentDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Enable Wake-Word Detection?") },
            text = {
                Text(
                    text = "When enabled, the microphone listens on this device for the wake phrase ('Hey PALM'). No audio leaves this device. A persistent notification with a 'Stop' button is shown while it runs. To activate, grant Microphone permission through the normal system dialog.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWakeWordConsentDialog = false
                        onAcknowledgeWakeWordConsent()
                        proceedWithWakeWordEnable()
                    },
                    modifier = Modifier.testTag("voice_wakeword_consent_confirm"),
                ) {
                    Text("Accept & Continue")
                }
            },
            dismissButton = {
                TextButton(onClick = { showWakeWordConsentDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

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
                    val sttAvailable = state.isOnDeviceSttAvailable
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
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
                                        when {
                                            !sttAvailable -> MaterialTheme.colorScheme.surfaceContainerHigh
                                            voice.isListening -> MaterialTheme.colorScheme.errorContainer
                                            else -> MaterialTheme.colorScheme.primary
                                        }
                                    )
                                    .border(
                                        1.dp,
                                        when {
                                            !sttAvailable -> MaterialTheme.colorScheme.outline
                                            voice.isListening -> MaterialTheme.colorScheme.error
                                            else -> MaterialTheme.colorScheme.primary
                                        },
                                        CircleShape,
                                    )
                                    .clickable(enabled = sttAvailable) {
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
                                    contentDescription = when {
                                        !sttAvailable -> "Microphone not available on this device"
                                        voice.isListening -> "Stop listening"
                                        else -> "Push to talk"
                                    },
                                    tint = when {
                                        !sttAvailable -> MaterialTheme.colorScheme.onSurfaceVariant
                                        voice.isListening -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onPrimary
                                    },
                                )
                            }

                            Button(
                                onClick = { onSendTranscriptToChat(voice.lastTranscript) },
                                enabled = sttAvailable && !voice.isListening && voice.lastTranscript.isNotBlank(),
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
                        if (!sttAvailable) {
                            Text(
                                text = "Microphone not available on this device",
                                style = MaterialTheme.typography.labelSmall,
                                color = CautionAmber,
                                modifier = Modifier.testTag("voice_ptt_unavailable_label"),
                            )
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

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Speech speed (Android TTS, Piper & Online TTS)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${state.speechSpeedPercent}% (50%–200%)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("voice_speech_speed_label"),
                        )
                    }
                    Slider(
                        value = state.speechSpeedPercent.toFloat(),
                        onValueChange = { onSetSpeechSpeedPercent(it.toInt()) },
                        valueRange = 50f..200f,
                        steps = 14,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_speech_speed_slider"),
                    )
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
                            com.example.voice.PiperVoiceStatusLabels.RUNTIME_BUNDLED_LABEL
                        } else {
                            com.example.voice.PiperVoiceStatusLabels.RUNTIME_NOT_BUNDLED_LABEL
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
                val ttsCfg = state.onlineTtsConfig
                var ttsEnabled by remember(ttsCfg.enabled) { mutableStateOf(ttsCfg.enabled) }
                var ttsBaseUrl by remember(ttsCfg.baseUrl) { mutableStateOf(ttsCfg.baseUrl) }
                var ttsModel by remember(ttsCfg.model) { mutableStateOf(ttsCfg.model) }
                var ttsVoice by remember(ttsCfg.voice) { mutableStateOf(ttsCfg.voice) }
                var ttsKeyInput by remember { mutableStateOf("") }
                val maskedKey = remember(ttsCfg.hasApiKey) { getMaskedOnlineTtsKey() }

                HairlineCard(highlighted = ttsCfg.isReady && !state.offlineOnly) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Online TTS (Opt-in · HTTPS)",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Uses a separate API key stored in Android Keystore. Text is screened for secrets before leaving this device. Falls back to local voice if offline or blocked.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = ttsEnabled,
                            onCheckedChange = { checked ->
                                ttsEnabled = checked
                                onSaveOnlineTtsConfig(checked, ttsBaseUrl, ttsModel, ttsVoice, null)
                            },
                            modifier = Modifier.testTag("voice_online_tts_switch"),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = ttsBaseUrl,
                        onValueChange = { ttsBaseUrl = it },
                        label = { Text("TTS HTTPS base URL") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_online_tts_url"),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = ttsModel,
                        onValueChange = { ttsModel = it },
                        label = { Text("TTS model (e.g. tts-1)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_online_tts_model"),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Voice",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OnlineTtsLimits.SUPPORTED_VOICES.forEach { v ->
                            FilterChip(
                                selected = ttsVoice == v,
                                onClick = { ttsVoice = v },
                                label = { Text(v) },
                                modifier = Modifier.testTag("voice_online_tts_voice_$v"),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = ttsKeyInput,
                        onValueChange = { ttsKeyInput = it },
                        label = {
                            Text(
                                if (!maskedKey.isNullOrBlank()) {
                                    "Online TTS API key (saved: $maskedKey)"
                                } else {
                                    "Online TTS API key (encrypted)"
                                }
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_online_tts_key"),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = ttsBaseUrl.startsWith("https://") && ttsModel.isNotBlank(),
                            onClick = {
                                onSaveOnlineTtsConfig(
                                    ttsEnabled,
                                    ttsBaseUrl,
                                    ttsModel,
                                    ttsVoice,
                                    ttsKeyInput.takeIf { it.isNotBlank() },
                                )
                                ttsKeyInput = ""
                            },
                            modifier = Modifier.testTag("voice_online_tts_save"),
                        ) {
                            Text("Save TTS settings")
                        }
                        if (ttsCfg.hasApiKey) {
                            OutlinedButton(
                                onClick = {
                                    ttsEnabled = false
                                    ttsKeyInput = ""
                                    onDeleteOnlineTtsKey()
                                },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                                modifier = Modifier.testTag("voice_online_tts_delete_key"),
                            ) {
                                Text("Delete key")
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
                                text = state.wakeWordStatusNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = state.wakeWordEnabled,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    if (!state.wakeWordConsentAcknowledged) {
                                        showWakeWordConsentDialog = true
                                    } else {
                                        proceedWithWakeWordEnable()
                                    }
                                } else {
                                    onSetWakeWordEnabled(false)
                                }
                            },
                            modifier = Modifier.testTag("voice_wakeword_switch"),
                        )
                    }
                }
            }
        }
    }
}
