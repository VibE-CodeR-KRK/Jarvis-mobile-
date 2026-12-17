package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.example.R
import com.example.data.local.AttachmentEntity
import com.example.pdf.PdfExportDocument
import com.example.pdf.PdfMarkdownParser
import com.example.ui.JarvisUiState

/**
 * Extracted horizontal chip bar for Memory, Web Search, Online/Offline mode,
 * Persona, Image generation, Chat Export (PDF, Markdown, JSON), and attached Files.
 */
@Composable
internal fun ChatActionChipsRow(
    state: JarvisUiState,
    activeTitle: String,
    userAttachedFiles: List<AttachmentEntity>,
    isExportingPdf: Boolean,
    showSaveChatPdfMenu: Boolean,
    onShowSaveChatPdfMenuChange: (Boolean) -> Unit,
    onToggleMemoryInjection: () -> Unit,
    onOpenMemory: () -> Unit,
    onSetUseWebSearchForNextMessage: (Boolean) -> Unit,
    onShowWebSearchConfirm: () -> Unit,
    onSetRouteChatOnline: (Boolean) -> Unit,
    onRequestOnlineConsent: () -> Unit,
    onOpenPersonaDialog: () -> Unit,
    onOpenFilesDialog: () -> Unit,
    onSavePdf: (PdfExportDocument) -> Unit,
    onSharePdf: (PdfExportDocument) -> Unit,
    onExportChatAsMarkdown: () -> String,
    onExportChatAsJson: () -> String,
    onShareChatText: (content: String, filename: String, mimeType: String, chooserTitle: String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = ChatSpacing.ScreenHorizontal),
        horizontalArrangement = Arrangement.spacedBy(ChatSpacing.ItemGap),
    ) {
        FilterChip(
            selected = state.memoryEnabled,
            onClick = onToggleMemoryInjection,
            label = {
                Text(
                    if (state.memoryEnabled) "Memory (${state.memoryProfile.totalUserFactCount})"
                    else "Memory off"
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Memory,
                    contentDescription = null,
                    modifier = Modifier.size(ChatSpacing.ActionIconSize),
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
            modifier = Modifier.testTag("chat_memory_toggle_chip"),
        )
        FilterChip(
            selected = false,
            onClick = onOpenMemory,
            label = { Text("Manage") },
            modifier = Modifier.testTag("chat_open_memory_chip"),
        )
        val isChatOffline = state.offlineOnly || !state.routeChatOnline
        FilterChip(
            selected = !isChatOffline && state.useWebSearchForNextMessage,
            enabled = !isChatOffline,
            onClick = {
                if (isChatOffline) return@FilterChip
                if (state.useWebSearchForNextMessage) {
                    onSetUseWebSearchForNextMessage(false)
                } else if (!state.webSearchEnabled) {
                    onShowWebSearchConfirm()
                } else {
                    onSetUseWebSearchForNextMessage(true)
                }
            },
            label = {
                Text(
                    when {
                        isChatOffline -> "Web off"
                        state.useWebSearchForNextMessage -> "Web (next)"
                        else -> "Web"
                    }
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = null,
                    modifier = Modifier.size(ChatSpacing.ActionIconSize),
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
            modifier = Modifier.testTag("chat_web_search_chip"),
        )
        if (state.onlineConfig.isReadyForChat) {
            FilterChip(
                selected = state.routeChatOnline,
                onClick = {
                    if (state.routeChatOnline) {
                        onSetRouteChatOnline(false)
                    } else if (!state.onlineConfig.consentAcknowledged) {
                        onRequestOnlineConsent()
                    } else {
                        onSetRouteChatOnline(true)
                    }
                },
                label = {
                    Text(if (state.routeChatOnline) "Online · ${state.onlineConfig.chatModel}" else "Offline mode")
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Cloud,
                        contentDescription = null,
                        modifier = Modifier.size(ChatSpacing.ActionIconSize),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer,
                ),
                modifier = Modifier.testTag("chat_online_mode_chip"),
            )
        }
        FilterChip(
            selected = state.personaPreset != "default",
            onClick = onOpenPersonaDialog,
            label = { Text("Persona") },
            modifier = Modifier.testTag("chat_persona_chip"),
        )
        if (state.activeMessages.isNotEmpty()) {
            Box {
                FilterChip(
                    selected = false,
                    enabled = !isExportingPdf,
                    onClick = { onShowSaveChatPdfMenuChange(true) },
                    label = { Text(stringResource(R.string.pdf_save_chat)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.PictureAsPdf,
                            contentDescription = null,
                            modifier = Modifier.size(ChatSpacing.ActionIconSize),
                        )
                    },
                    modifier = Modifier.testTag("chat_save_pdf_action"),
                )
                DropdownMenu(
                    expanded = showSaveChatPdfMenu,
                    onDismissRequest = { onShowSaveChatPdfMenuChange(false) },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.pdf_save_to_device)) },
                        leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, contentDescription = null) },
                        onClick = {
                            onShowSaveChatPdfMenuChange(false)
                            val doc = PdfMarkdownParser.buildConversationDocument(
                                title = activeTitle,
                                messages = state.activeMessages,
                            )
                            onSavePdf(doc)
                        },
                        modifier = Modifier.testTag("chat_save_pdf_save_option"),
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.pdf_share_via_sheet)) },
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                        onClick = {
                            onShowSaveChatPdfMenuChange(false)
                            val doc = PdfMarkdownParser.buildConversationDocument(
                                title = activeTitle,
                                messages = state.activeMessages,
                            )
                            onSharePdf(doc)
                        },
                        modifier = Modifier.testTag("chat_save_pdf_share_option"),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DropdownMenuItem(
                        text = { Text("Share Markdown (.md)") },
                        leadingIcon = { Icon(Icons.Outlined.Description, contentDescription = null) },
                        onClick = {
                            onShowSaveChatPdfMenuChange(false)
                            val md = onExportChatAsMarkdown()
                            if (md.isNotBlank()) {
                                onShareChatText(
                                    md,
                                    com.example.chat.ChatTextExporter.MARKDOWN_FILENAME,
                                    com.example.chat.ChatTextExporter.MARKDOWN_MIME_TYPE,
                                    "Share Markdown chat",
                                )
                            }
                        },
                        modifier = Modifier.testTag("chat_export_markdown_option"),
                    )
                    DropdownMenuItem(
                        text = { Text("Share JSON (.json)") },
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                        onClick = {
                            onShowSaveChatPdfMenuChange(false)
                            val json = onExportChatAsJson()
                            if (json.isNotBlank()) {
                                onShareChatText(
                                    json,
                                    com.example.chat.ChatTextExporter.JSON_FILENAME,
                                    com.example.chat.ChatTextExporter.JSON_MIME_TYPE,
                                    "Share JSON chat",
                                )
                            }
                        },
                        modifier = Modifier.testTag("chat_export_json_option"),
                    )
                }
            }
        }
        if (userAttachedFiles.isNotEmpty()) {
            val hasPendingFiles = userAttachedFiles.any { it.id in state.pendingAttachmentIds }
            FilterChip(
                selected = hasPendingFiles,
                onClick = onOpenFilesDialog,
                label = {
                    Text(
                        if (hasPendingFiles) "Files (${userAttachedFiles.size} pending)"
                        else "Files (${userAttachedFiles.size})"
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.AttachFile,
                        contentDescription = null,
                        modifier = Modifier.size(ChatSpacing.ActionIconSize),
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
                modifier = Modifier.testTag("chat_files_chip"),
            )
        }
    }
    Spacer(modifier = Modifier.height(ChatSpacing.ComposerGap))
}
