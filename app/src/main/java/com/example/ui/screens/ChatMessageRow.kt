package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.attachments.AttachmentKind
import com.example.data.local.AttachmentEntity
import com.example.data.local.MessageEntity
import com.example.online.OnlineApiLimits
import com.example.online.OnlineDisclosureFormatter
import com.example.online.OnlineImageStorage
import com.example.ui.theme.CautionAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
internal fun MessageItemRow(
    message: MessageEntity,
    generatedImage: AttachmentEntity? = null,
    exportEnabled: Boolean = true,
    onSaveGeneratedImage: (AttachmentEntity) -> Unit = {},
    onShareGeneratedImage: (AttachmentEntity) -> Unit = {},
    onSaveReplyPdf: (MessageEntity) -> Unit = {},
    onShareReplyPdf: (MessageEntity) -> Unit = {},
) {
    val isUser = message.role == "USER"
    if (isUser) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 310.dp)
                    .clip(RoundedCornerShape(ChatSpacing.BubbleCornerRadius))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(ChatSpacing.BubbleCornerRadius))
                    .padding(horizontal = ChatSpacing.BubblePaddingHorizontal, vertical = ChatSpacing.BubblePaddingVertical),
                verticalArrangement = Arrangement.spacedBy(ChatSpacing.ComposerGap),
            ) {
                if (message.sourceNote.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AttachFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = message.sourceNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("user_message_attachment_note"),
                        )
                    }
                }
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    } else {
        var showExportMenu by remember(message.id) { mutableStateOf(false) }
        val originLabel = remember(message.modelName, message.backendName) {
            OnlineDisclosureFormatter.formatMessageOriginLabel(message.modelName, message.backendName)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(ChatSpacing.BubbleCornerRadius))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(ChatSpacing.BubbleCornerRadius))
                .padding(
                    start = ChatSpacing.BubblePaddingHorizontal,
                    end = ChatSpacing.BubblePaddingHorizontal,
                    top = ChatSpacing.BubblePaddingVertical,
                    bottom = ChatSpacing.ComposerGap,
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = originLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (message.backendName == OnlineApiLimits.BACKEND_ONLINE_CHAT ||
                        message.backendName == OnlineApiLimits.BACKEND_ONLINE_IMAGE
                    ) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (message.tokensPerSec > 0f) {
                    Text(
                        text = "${String.format(Locale.US, "%.1f", message.tokensPerSec)} tok/s",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (generatedImage != null) {
                val bitmap by produceState<Bitmap?>(initialValue = null, generatedImage.localFilePath) {
                    value = withContext(Dispatchers.IO) {
                        OnlineImageStorage.decodePreviewBitmap(File(generatedImage.localFilePath))
                    }
                }
                bitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = message.content,
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                            .testTag("generated_image_preview_${generatedImage.id}"),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { onSaveGeneratedImage(generatedImage) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("generated_image_save_${generatedImage.id}"),
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Save", style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(
                            onClick = { onShareGeneratedImage(generatedImage) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("generated_image_share_${generatedImage.id}"),
                        ) {
                            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.size(4.dp))
                            Text("Share", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (message.sourceNote.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                SourceLinksRow(sourceNote = message.sourceNote)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (message.sourceNote.isNotBlank()) {
                    Text(
                        text = message.sourceNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                            .testTag("message_source_note"),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                Box {
                    TextButton(
                        onClick = { showExportMenu = true },
                        enabled = exportEnabled,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("message_export_pdf_${message.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PictureAsPdf,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(4.dp))
                        Text(
                            text = stringResource(R.string.pdf_export_reply),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    DropdownMenu(
                        expanded = showExportMenu,
                        onDismissRequest = { showExportMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.pdf_save_to_device)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.PictureAsPdf,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                showExportMenu = false
                                onSaveReplyPdf(message)
                            },
                            modifier = Modifier.testTag("message_export_pdf_save_${message.id}"),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.pdf_share_via_sheet)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                showExportMenu = false
                                onShareReplyPdf(message)
                            },
                            modifier = Modifier.testTag("message_export_pdf_share_${message.id}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AttachmentChip(
    attachment: AttachmentEntity,
    isPending: Boolean = false,
    onInspect: () -> Unit,
    onRemove: () -> Unit,
) {
    val kind = AttachmentKind.fromStorage(attachment.kind)
    val borderColor = if (attachment.isPartiallyRead) CautionAmber.copy(alpha = 0.7f)
    else MaterialTheme.colorScheme.outline

    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(onClick = onInspect)
            .padding(start = 10.dp, end = 2.dp)
            .testTag("attachment_chip_${attachment.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = if (kind == AttachmentKind.IMAGE_OCR || kind == AttachmentKind.IMAGE_VISION) {
                Icons.Outlined.ImageSearch
            } else {
                Icons.Outlined.Description
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Column(modifier = Modifier.widthIn(max = 180.dp)) {
            Text(
                text = attachment.displayName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append(kind.displayLabel)
                    if (attachment.isPartiallyRead) append(" · Partly read")
                    if (isPending) append(" · Ready to send")
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (attachment.isPartiallyRead) CautionAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .size(48.dp)
                .testTag("attachment_remove_${attachment.id}"),
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Remove ${attachment.displayName}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
