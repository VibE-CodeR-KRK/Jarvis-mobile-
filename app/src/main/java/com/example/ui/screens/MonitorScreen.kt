package com.example.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.RamAllocationBar
import com.example.ui.components.SectionHeader
import com.example.ui.components.SubScreenTopBar
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.CautionAmber
import com.example.ui.theme.NominalGreen

@Composable
fun MonitorScreen(
    state: JarvisUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hw = state.hardwareProfile
    val primaryColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outline

    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Performance Monitor",
            subtitle = hw.telemetrySourceLabel,
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                HairlineCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = hw.deviceName,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${hw.androidVersion} · ${hw.abi}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        TelemetryPill(
                            label = "${hw.batteryTempC}°C · ${hw.thermalState}",
                            accentColor = if (hw.batteryTempC < 40f) NominalGreen else CautionAmber,
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    HardwareSpecRow("Board / Hardware", hw.soc)
                    HardwareSpecRow("Available Physical RAM", "${"%.2f".format(hw.availableRamGb)} GB / ${"%.1f".format(hw.physicalRamGb)} GB")
                    HardwareSpecRow("OS Low-Memory Threshold", "${hw.lowMemoryThresholdMb} MB (isLowMemory=${hw.isLowMemory})")
                    HardwareSpecRow("Configured Model Cap", "${state.maxModelRamMb} MB (virtual swap excluded)")
                    HardwareSpecRow("Process CPU Time", "${hw.processCpuElapsedMs} ms")
                    HardwareSpecRow(
                        "App-Private Storage",
                        "${"%.1f".format(hw.freeStorageGb)} GB free / ${"%.1f".format(hw.totalStorageGb)} GB total",
                    )
                    HardwareSpecRow("GPU / DSP", hw.gpu)
                }
            }

            item {
                HairlineCard {
                    RamAllocationBar(budget = state.ramBudget)
                }
            }

            item {
                SectionHeader(
                    title = "Measured Decode Throughput (tok/s)",
                    subtitle = if (state.metricsTimeline.isEmpty()) {
                        "Run a native llama.cpp inference turn to record real device tok/s"
                    } else {
                        "Measured on-device during this session"
                    },
                )
                Spacer(modifier = Modifier.height(10.dp))
                HairlineCard {
                    val points = state.metricsTimeline
                    if (points.size >= 2) {
                        val maxTps = (points.maxOf { it.tokensPerSecond } * 1.2f).coerceAtLeast(5f)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(130.dp),
                        ) {
                            val stepX = size.width / (points.size - 1).coerceAtLeast(1)
                            for (i in 0..2) {
                                val y = size.height * (i / 2f)
                                drawLine(
                                    color = gridColor,
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = 1f,
                                )
                            }
                            val path = Path()
                            points.forEachIndexed { idx, snap ->
                                val x = idx * stepX
                                val y = size.height - ((snap.tokensPerSecond / maxTps) * size.height)
                                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(
                                path = path,
                                color = primaryColor,
                                style = Stroke(width = 4f, cap = StrokeCap.Round),
                            )
                            points.forEachIndexed { idx, snap ->
                                val x = idx * stepX
                                val y = size.height - ((snap.tokensPerSecond / maxTps) * size.height)
                                drawCircle(
                                    color = primaryColor,
                                    radius = 7f,
                                    center = Offset(x, y),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            points.forEach { snap ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "${"%.1f".format(snap.tokensPerSecond)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "${snap.ttftMs}ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "No measured inference samples recorded yet. Native llama.cpp turns will populate real tok/s and TTFT.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HardwareSpecRow(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    }
}
