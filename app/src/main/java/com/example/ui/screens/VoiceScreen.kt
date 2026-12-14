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
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val voice = state.voiceState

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
                        Text(
                            text = voice.ttsVoiceLabel,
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
