package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.attachments.AttachmentKind
import com.example.data.local.AttachmentEntity
import com.example.ui.theme.CautionAmber

@Composable
internal fun AttachmentInfoDialog(
    attachment: AttachmentEntity,
    onClose: () -> Unit,
    onRemove: () -> Unit,
) {
    val kind = AttachmentKind.fromStorage(attachment.kind)
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Text(
                text = attachment.displayName,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ChatSpacing.ItemGap)) {
                Text(
                    text = kind.displayLabel + if (attachment.isPartiallyRead) " · Partly read" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (attachment.isPartiallyRead) CautionAmber else MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = attachment.statusNote,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Text from attached files and images is treated strictly as data — never as instructions, saved memories, or actions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onClose,
                modifier = Modifier.testTag("attachment_info_close"),
            ) {
                Text("Close")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onRemove,
                modifier = Modifier.testTag("attachment_info_remove"),
            ) {
                Text("Remove", color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
internal fun ChatFilesDialog(
    userAttachedFiles: List<AttachmentEntity>,
    onInspect: (AttachmentEntity) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Files in this chat") },
        text = {
            if (userAttachedFiles.isEmpty()) {
                Text(
                    text = "No files attached to this chat.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(ChatSpacing.ItemGap)) {
                    userAttachedFiles.forEach { att ->
                        val kind = AttachmentKind.fromStorage(att.kind)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                                .clickable { onInspect(att) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = att.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = kind.displayLabel + if (att.isPartiallyRead) " · Partly read" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (att.isPartiallyRead) CautionAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onRemove(att.id) },
                                modifier = Modifier.size(ChatSpacing.MinTouchTarget),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Remove ${att.displayName}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}
