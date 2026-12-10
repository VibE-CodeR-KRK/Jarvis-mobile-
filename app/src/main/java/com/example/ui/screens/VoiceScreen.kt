package com.example.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.OfflineSpeechEngine
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.SectionHeader
import com.example.ui.components.SubScreenTopBar
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.NominalGreen
import kotlin.math.sin

@Composable
fun VoiceScreen(
    state: JarvisUiState,
    onBack: () -> Unit,
    onTogglePushToTalk: () -> Unit,
    onToggleWakeWord: () -> Unit,
    onSelectSttEngine: (OfflineSpeechEngine) -> Unit,
    onSendTranscriptToChat: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val voice = state.voiceState
    val infiniteTransition = rememberInfiniteTransition(label = "voice_wave")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wave_phase",
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val mutedColor = MaterialTheme.colorScheme.outlineVariant

    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Voice Assistant",
            subtitle = "Offline STT / TTS Pipeline",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                PrototypeDisclosureBanner(
                    text = "Simulated audio pipeline: Native AudioRecord + whisper.cpp / Sherpa-ONNX JNI bindings execute completely offline on Android hardware.",
                )
            }

            item {
                HairlineCard(highlighted = voice.isListening) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelemetryPill(
                            label = if (voice.isListening) "LISTENING (SIMULATED)" else "PTT STANDBY",
                            accentColor = if (voice.isListening) NominalGreen else primaryColor,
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
                                (0.25f + 0.7f * kotlin.math.abs(sin(wavePhase + i * 0.42f)))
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
                        text = voice.lastTranscript,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )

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
                                .clickable(onClick = onTogglePushToTalk)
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
                            Text("Dispatch to Chat")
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
                                text = "Optional Wake-Word Detection",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Runs a ~2 MB openWakeWord / Porcupine-style DSP loop; disabled by default to save Mi 10T battery.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = voice.wakeWordEnabled,
                            onCheckedChange = { onToggleWakeWord() },
                            modifier = Modifier.testTag("voice_wakeword_switch"),
                        )
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Offline Speech Engine",
                    subtitle = "Select local STT runtime footprint",
                )
                Spacer(modifier = Modifier.height(10.dp))
                HairlineCard {
                    OfflineSpeechEngine.entries.forEach { engine ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSttEngine(engine) }
                                .padding(vertical = 8.dp)
                                .testTag("voice_engine_${engine.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = voice.selectedSttEngine == engine,
                                onClick = { onSelectSttEngine(engine) },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = engine.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = if (engine.footprintMb > 0) "Local model footprint: ${engine.footprintMb} MB RAM"
                                    else "Uses system offline language pack",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
