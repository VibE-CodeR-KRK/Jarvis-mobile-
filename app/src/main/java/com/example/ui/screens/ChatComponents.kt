package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.pdf.InlineSpanKind
import com.example.pdf.PdfMarkdownParser
import com.example.search.WebSearchTriggers
import com.example.ui.PendingFallbackOffer
import com.example.ui.components.TelemetryPill
import java.net.URI
import java.util.Locale

@Composable
fun StreamingReplyCard(
    streamingResponse: String,
    streamingTps: Float,
    isSearchingWeb: Boolean,
    routeChatOnline: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                MaterialTheme.shapes.medium,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("chat_streaming_card"),
    ) {
        TelemetryPill(
            label = when {
                isSearchingWeb -> "SEARCHING WEB"
                routeChatOnline && streamingResponse.isBlank() -> "CONNECTING ONLINE"
                routeChatOnline && streamingTps > 0f -> "ONLINE · ${String.format(Locale.US, "%.1f", streamingTps)} tok/s"
                routeChatOnline -> "ONLINE STREAM"
                else -> "THINKING · ${String.format(Locale.US, "%.1f", streamingTps)} tok/s"
            },
        )
        Spacer(modifier = Modifier.height(10.dp))
        val displayStreamingText = streamingResponse.ifBlank {
            if (isSearchingWeb) "Searching the web..." else "Thinking..."
        }
        val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
        val formattedStreamingText = remember(displayStreamingText, codeBackground) {
            formatInlineMarkdownAnnotated(displayStreamingText, codeBackground)
        }
        Text(
            text = formattedStreamingText,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

internal fun formatInlineMarkdownAnnotated(
    rawText: String,
    codeBackground: Color,
): AnnotatedString {
    val runs = PdfMarkdownParser.parseInlineMarkdownRuns(rawText)
    return buildAnnotatedString {
        for (run in runs) {
            when (run.kind) {
                InlineSpanKind.BOLD -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(run.text)
                }
                InlineSpanKind.ITALIC -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(run.text)
                }
                InlineSpanKind.CODE -> withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBackground,
                    )
                ) {
                    append(run.text)
                }
                InlineSpanKind.NORMAL -> append(run.text)
            }
        }
    }
}

@Composable
fun SourceLinksRow(
    sourceNote: String,
    modifier: Modifier = Modifier,
) {
    val urls = remember(sourceNote) { WebSearchTriggers.extractSafeHttpUrls(sourceNote) }
    if (urls.isEmpty()) return
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "Sources",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            urls.forEachIndexed { idx, url ->
                val hostLabel = remember(url) {
                    runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?: "Source ${idx + 1}"
                }
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable { runCatching { uriHandler.openUri(url) } }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("message_source_link_$idx"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Link,
                        contentDescription = "Open $hostLabel",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = hostLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun FallbackOfferCard(
    offer: PendingFallbackOffer,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f))
            .border(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
            .padding(14.dp)
            .testTag("chat_fallback_offer_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.SwapHoriz,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "${offer.failedProviderName} could not reply",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
        Text(
            text = offer.errorReason,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onAccept,
                modifier = Modifier.testTag("chat_fallback_accept_button"),
            ) {
                Text(
                    text = "Switch to ${offer.targetLabel}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("chat_fallback_dismiss_button"),
            ) {
                Text("Stay")
            }
        }
    }
}

