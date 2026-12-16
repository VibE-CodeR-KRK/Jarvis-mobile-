package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.AttachmentEntity
import com.example.ui.JarvisUiState
import com.example.ui.StreamingScrollPolicy

/**
 * Extracted chat composer bar (pending attachment strip, attach menu, voice shortcut,
 * prompt text box, and Send/Stop swap) using shared [ChatSpacing] tokens.
 */
@Composable
internal fun ChatComposerBar(
    state: JarvisUiState,
    inputText: String,
    onInputTextChange: (String) -> Unit,
    pendingAttachments: List<AttachmentEntity>,
    userAttachedFiles: List<AttachmentEntity>,
    showAttachMenu: Boolean,
    onShowAttachMenuChange: (Boolean) -> Unit,
    onPickDocument: () -> Unit,
    onPickImage: () -> Unit,
    onInspectAttachment: (AttachmentEntity) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onOpenVoice: () -> Unit,
    onStopGeneration: () -> Unit,
    onSendClick: (String) -> Unit,
) {
    if (pendingAttachments.isNotEmpty() || state.isProcessingAttachment) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = ChatSpacing.ComposerPaddingHorizontal, vertical = ChatSpacing.SectionGap),
            verticalArrangement = Arrangement.spacedBy(ChatSpacing.ComposerGap),
        ) {
            if (state.isProcessingAttachment) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ChatSpacing.ItemGap),
                    modifier = Modifier.padding(horizontal = ChatSpacing.TightGap),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Reading file locally...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (pendingAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(ChatSpacing.ItemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    pendingAttachments.forEach { att ->
                        AttachmentChip(
                            attachment = att,
                            isPending = true,
                            onInspect = { onInspectAttachment(att) },
                            onRemove = { onRemoveAttachment(att.id) },
                        )
                    }
                }
            }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = ChatSpacing.SectionGap, vertical = ChatSpacing.ComposerPaddingVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ChatSpacing.TightGap),
    ) {
        Box {
            IconButton(
                onClick = { onShowAttachMenuChange(true) },
                enabled = !state.isProcessingAttachment,
                modifier = Modifier
                    .size(ChatSpacing.MinTouchTarget)
                    .testTag("chat_attach_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.AttachFile,
                    contentDescription = if (state.isVisionReady) {
                        "Attach file or image for visual chat"
                    } else {
                        "Attach file or read text from image"
                    },
                    tint = if (pendingAttachments.isNotEmpty() || userAttachedFiles.isNotEmpty()) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            DropdownMenu(
                expanded = showAttachMenu,
                onDismissRequest = { onShowAttachMenuChange(false) },
            ) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text("Attach file", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "TXT, MD, CSV, code, PDF, DOCX",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = { Icon(Icons.Outlined.Description, contentDescription = null) },
                    onClick = {
                        onShowAttachMenuChange(false)
                        onPickDocument()
                    },
                    modifier = Modifier.testTag("chat_attach_document_option"),
                )
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                if (state.isVisionReady) "Attach image" else "Read text from image",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                if (state.isVisionReady) {
                                    "Vision active · sees images & reads text"
                                } else {
                                    "Offline OCR · reads text in images"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = { Icon(Icons.Outlined.ImageSearch, contentDescription = null) },
                    onClick = {
                        onShowAttachMenuChange(false)
                        onPickImage()
                    },
                    modifier = Modifier.testTag("chat_attach_image_ocr_option"),
                )
            }
        }

        IconButton(
            onClick = onOpenVoice,
            modifier = Modifier
                .size(ChatSpacing.MinTouchTarget)
                .testTag("chat_voice_shortcut"),
        ) {
            Icon(
                imageVector = Icons.Outlined.Mic,
                contentDescription = "Open voice console",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val isReplyActive = StreamingScrollPolicy.isReplyActive(
            isGenerating = state.isGenerating,
            streamingResponse = state.streamingResponse,
        )
        OutlinedTextField(
            value = inputText,
            onValueChange = onInputTextChange,
            enabled = !isReplyActive,
            placeholder = {
                Text(
                    text = when {
                        state.routeChatOnline && state.onlineConfig.isReadyForChat ->
                            "Ask ${state.onlineConfig.chatModel} online..."
                        state.activeModel == null -> "Choose a model first..."
                        state.useWebSearchForNextMessage -> "Ask a question to search the web..."
                        pendingAttachments.isNotEmpty() -> "Ask about attached file..."
                        else -> "Ask PALM..."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            maxLines = 4,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            ),
            shape = RoundedCornerShape(ChatSpacing.InputCornerRadius),
            modifier = Modifier
                .weight(1f)
                .testTag("chat_prompt_input"),
        )

        if (isReplyActive) {
            IconButton(
                onClick = onStopGeneration,
                modifier = Modifier
                    .size(ChatSpacing.MinTouchTarget)
                    .clip(RoundedCornerShape(ChatSpacing.ControlCornerRadius))
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .testTag("chat_stop_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Stop,
                    contentDescription = "Stop reply",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        } else {
            val canSend = (inputText.isNotBlank() || pendingAttachments.isNotEmpty()) && !state.isSwitchingModel
            IconButton(
                onClick = { onSendClick(inputText) },
                enabled = canSend,
                modifier = Modifier
                    .size(ChatSpacing.MinTouchTarget)
                    .clip(RoundedCornerShape(ChatSpacing.ControlCornerRadius))
                    .background(
                        if (canSend) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                    .testTag("chat_send_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "Send message",
                    tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
