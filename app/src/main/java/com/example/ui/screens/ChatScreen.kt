package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.attachments.AttachmentKind
import com.example.attachments.AttachmentLimits
import com.example.data.local.AttachmentEntity
import com.example.data.local.MessageEntity
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.ui.JarvisUiState
import com.example.ui.components.AllowDownloadDialog
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.CautionAmber
import java.util.Locale

@Composable
fun ChatScreen(
    state: JarvisUiState,
    onSelectConversation: (String) -> Unit,
    onNewConversation: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onToggleMemoryInjection: () -> Unit,
    onSetUseWebSearchForNextMessage: (Boolean) -> Unit,
    onOpenMemory: () -> Unit,
    onAttachDocument: (Uri) -> Unit,
    onAttachImageForOcr: (Uri) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onStartOneTapDownload: (modelId: String, allowThisDownloadOffline: Boolean, autoLoadAndOpenChat: Boolean) -> Unit,
    onCancelDownload: (String) -> Unit,
    onLoadModel: (String) -> Unit,
    onOpenModels: () -> Unit,
    onOpenVoice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var inputText by rememberSaveable { mutableStateOf("") }
    var showThreadMenu by rememberSaveable { mutableStateOf(false) }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var showAttachMenu by rememberSaveable { mutableStateOf(false) }
    var offlineConfirmTarget by remember { mutableStateOf<LocalModelSpec?>(null) }
    var inspectedAttachment by remember { mutableStateOf<AttachmentEntity?>(null) }
    var showChatFilesDialog by rememberSaveable { mutableStateOf(false) }
    var showWebSearchConfirmDialog by rememberSaveable { mutableStateOf(false) }
    val pendingAttachments = remember(state.activeAttachments, state.pendingAttachmentIds) {
        state.activeAttachments.filter { it.id in state.pendingAttachmentIds }
    }
    val listState = rememberLazyListState()

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onAttachDocument(uri)
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onAttachImageForOcr(uri)
    }

    val freeStorageBytes = (state.hardwareProfile.freeStorageGb * 1024f * 1024f * 1024f).toLong()
    val installedModels = remember(state.models) { state.models.filter { it.isInstalledOnDisk } }
    val activeDownload = remember(state.models) {
        state.models.firstOrNull {
            it.downloadState == ModelDownloadState.DOWNLOADING ||
                it.downloadState == ModelDownloadState.QUEUED ||
                it.downloadState == ModelDownloadState.VERIFYING_SHA256
        }
    }
    val recommendedModel = remember(
        state.models,
        state.hardwareProfile.availableRamGb,
        state.maxModelRamMb,
        freeStorageBytes,
    ) {
        JarvisSampleCatalog.recommendOneModel(
            models = state.models,
            availablePhysicalRamGb = state.hardwareProfile.availableRamGb,
            maxModelRamMb = state.maxModelRamMb,
            freeStorageBytes = freeStorageBytes,
        )
    }

    val activeTitle = state.conversations
        .firstOrNull { it.id == state.activeConversationId }
        ?.title ?: "New chat"

    val showFirstLaunchSetup = installedModels.isEmpty() &&
        state.activeModel == null &&
        state.activeMessages.isEmpty() &&
        state.streamingResponse == null

    offlineConfirmTarget?.let { target ->
        AllowDownloadDialog(
            modelLabel = JarvisSampleCatalog.friendlyNameFor(target),
            sizeLabel = formatModelSize(target.expectedBytes, target.fileSizeGb),
            licenseNote = JarvisSampleCatalog.licenseRestrictionFor(target),
            onAllow = {
                offlineConfirmTarget = null
                onStartOneTapDownload(target.id, true, true)
            },
            onDismiss = { offlineConfirmTarget = null },
        )
    }

    if (showWebSearchConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showWebSearchConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Search the web once?") },
            text = {
                Text(
                    text = buildString {
                        append("Only the question you type for your next message will be sent over HTTPS to DuckDuckGo or Google News.\n\n")
                        append("Your saved memories, chat history, and attached files stay on this phone.")
                        if (state.offlineOnly) {
                            append("\n\nOffline mode stays on after this lookup.")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWebSearchConfirmDialog = false
                        onSetUseWebSearchForNextMessage(true)
                    },
                    modifier = Modifier.testTag("chat_web_search_confirm_allow"),
                ) {
                    Text("Allow once")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showWebSearchConfirmDialog = false },
                    modifier = Modifier.testTag("chat_web_search_confirm_cancel"),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    inspectedAttachment?.let { att ->
        val kind = AttachmentKind.fromStorage(att.kind)
        AlertDialog(
            onDismissRequest = { inspectedAttachment = null },
            title = {
                Text(
                    text = att.displayName,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = kind.displayLabel + if (att.isPartiallyRead) " · Partly read" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (att.isPartiallyRead) CautionAmber else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = att.statusNote,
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
                    onClick = { inspectedAttachment = null },
                    modifier = Modifier.testTag("attachment_info_close"),
                ) {
                    Text("Close")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        inspectedAttachment = null
                        onRemoveAttachment(att.id)
                    },
                    modifier = Modifier.testTag("attachment_info_remove"),
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }

    if (showChatFilesDialog) {
        AlertDialog(
            onDismissRequest = { showChatFilesDialog = false },
            title = { Text("Files in this chat") },
            text = {
                if (state.activeAttachments.isEmpty()) {
                    Text(
                        text = "No files attached to this chat.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.activeAttachments.forEach { att ->
                            val kind = AttachmentKind.fromStorage(att.kind)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                                    .clickable {
                                        showChatFilesDialog = false
                                        inspectedAttachment = att
                                    }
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
                                    onClick = { onRemoveAttachment(att.id) },
                                    modifier = Modifier.size(40.dp),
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
                TextButton(onClick = { showChatFilesDialog = false }) {
                    Text("Done")
                }
            },
        )
    }

    LaunchedEffect(state.activeMessages.size, state.streamingResponse) {
        val totalItems = state.activeMessages.size + if (state.streamingResponse != null) 1 else 0
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Column(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .clickable { showThreadMenu = true }
                        .padding(vertical = 4.dp, horizontal = 4.dp)
                        .testTag("chat_thread_selector"),
                ) {
                    Text(
                        text = activeTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val currentModel = state.activeModel
                    Text(
                        text = when {
                            state.isSwitchingModel -> "Switching to ${state.switchingToModelName ?: "model"}..."
                            currentModel != null -> "${JarvisSampleCatalog.friendlyNameFor(currentModel)} · Ready offline"
                            !state.isNativeLlamaAvailable -> "On-device AI engine missing in this build"
                            activeDownload != null -> "Downloading ${JarvisSampleCatalog.friendlyNameFor(activeDownload)}..."
                            installedModels.isNotEmpty() -> "Choose a model to chat"
                            else -> "Set up a model to start"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                DropdownMenu(
                    expanded = showThreadMenu,
                    onDismissRequest = { showThreadMenu = false },
                ) {
                    state.conversations.forEach { conv ->
                        DropdownMenuItem(
                            text = { Text(conv.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = {
                                onSelectConversation(conv.id)
                                showThreadMenu = false
                            },
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (installedModels.isNotEmpty() && !showFirstLaunchSetup) {
                    val activeModel = state.activeModel
                    Box {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !state.isSwitchingModel) { showModelPicker = true }
                                .padding(vertical = 6.dp)
                                .testTag("chat_model_picker"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (state.isSwitchingModel) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 1.5.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    text = when {
                                        state.isSwitchingModel -> "Switching..."
                                        activeModel != null -> JarvisSampleCatalog.friendlyNameFor(activeModel)
                                        else -> "Model"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                                if (!state.isSwitchingModel) {
                                    Icon(
                                        imageVector = Icons.Outlined.ArrowDropDown,
                                        contentDescription = "Switch model",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }

                        DropdownMenu(
                            expanded = showModelPicker,
                            onDismissRequest = { showModelPicker = false },
                        ) {
                            installedModels.forEach { installed ->
                                val isCurrent = state.activeModel?.id == installed.id
                                val friendly = JarvisSampleCatalog.friendlyNameFor(installed)
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = friendly,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (isCurrent) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurface,
                                            )
                                            Text(
                                                text = if (isCurrent) {
                                                    "Active · ${String.format(Locale.US, "%.1f GB", installed.estimatedRamGb)} memory"
                                                } else {
                                                    "Needs ${String.format(Locale.US, "%.1f GB", installed.estimatedRamGb)} memory"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    trailingIcon = if (isCurrent) {
                                        {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = "Active model",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        showModelPicker = false
                                        if (!isCurrent) {
                                            onLoadModel(installed.id)
                                        }
                                    },
                                    modifier = Modifier.testTag("chat_model_option_${installed.id}"),
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Manage models",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                onClick = {
                                    showModelPicker = false
                                    onOpenModels()
                                },
                                modifier = Modifier.testTag("chat_model_picker_manage"),
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onNewConversation,
                    modifier = Modifier.testTag("chat_new_session_button"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "New chat",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        if (!showFirstLaunchSetup) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                            modifier = Modifier.size(16.dp),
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
                FilterChip(
                    selected = state.useWebSearchForNextMessage,
                    onClick = {
                        if (state.useWebSearchForNextMessage) {
                            onSetUseWebSearchForNextMessage(false)
                        } else if (state.offlineOnly || !state.webSearchEnabled) {
                            showWebSearchConfirmDialog = true
                        } else {
                            onSetUseWebSearchForNextMessage(true)
                        }
                    },
                    label = {
                        Text(if (state.useWebSearchForNextMessage) "Web (next)" else "Web")
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Language,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.testTag("chat_web_search_chip"),
                )
                if (state.activeAttachments.isNotEmpty()) {
                    FilterChip(
                        selected = true,
                        onClick = { showChatFilesDialog = true },
                        label = { Text("Files (${state.activeAttachments.size})") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.AttachFile,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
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
            Spacer(modifier = Modifier.height(6.dp))
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!state.isNativeLlamaAvailable) {
                item {
                    PrototypeDisclosureBanner(
                        text = "This app build is missing its on-device AI engine. Install the ARM64 native APK build to chat.",
                    )
                }
            }

            if (showFirstLaunchSetup) {
                item {
                    FirstLaunchSetupCard(
                        setupModel = activeDownload ?: recommendedModel,
                        fallbackFitReason = if (recommendedModel == null) {
                            state.models.firstOrNull { it.id == JarvisSampleCatalog.MODEL_ID_FAST }?.let { fast ->
                                JarvisSampleCatalog.evaluateFit(
                                    model = fast,
                                    availablePhysicalRamGb = state.hardwareProfile.availableRamGb,
                                    maxModelRamMb = state.maxModelRamMb,
                                    freeStorageBytes = freeStorageBytes,
                                ).reason
                            }
                        } else {
                            null
                        },
                        availableRamGb = state.hardwareProfile.availableRamGb,
                        freeStorageGb = state.hardwareProfile.freeStorageGb,
                        onPrimaryAction = { target ->
                            if (state.offlineOnly) {
                                offlineConfirmTarget = target
                            } else {
                                onStartOneTapDownload(target.id, false, true)
                            }
                        },
                        onCancelDownload = onCancelDownload,
                        onSeeAllModels = onOpenModels,
                    )
                }
            } else if (state.activeMessages.isEmpty() && state.streamingResponse == null) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = if (state.activeModel != null) {
                                "Private chat on your phone"
                            } else {
                                "Ready to start"
                            },
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = if (state.activeModel != null) {
                                "Messages stay on this device and run offline."
                            } else {
                                "Load an installed model to start chatting offline."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.activeModel == null && installedModels.isNotEmpty()) {
                            val firstInstalled = installedModels.first()
                            Button(
                                onClick = { onLoadModel(firstInstalled.id) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier.testTag("chat_load_ready_model_button"),
                            ) {
                                Text("Load ${JarvisSampleCatalog.friendlyNameFor(firstInstalled)}")
                            }
                        }
                    }
                }
            }

            items(state.activeMessages, key = { it.id }) { msg ->
                MessageItemRow(message = msg)
            }

            if (state.streamingResponse != null) {
                item(key = "streaming_active") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                MaterialTheme.shapes.medium,
                            )
                            .padding(14.dp),
                    ) {
                        TelemetryPill(
                            label = if (state.isSearchingWeb) {
                                "SEARCHING WEB"
                            } else {
                                "THINKING · ${String.format(Locale.US, "%.1f", state.streamingTps)} tok/s"
                            },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = state.streamingResponse.ifBlank {
                                if (state.isSearchingWeb) "Searching the web..." else "Thinking..."
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        if (!showFirstLaunchSetup) {
            if (state.isProcessingAttachment || pendingAttachments.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.isProcessingAttachment) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 4.dp),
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            pendingAttachments.forEach { att ->
                                AttachmentChip(
                                    attachment = att,
                                    isPending = true,
                                    onInspect = { inspectedAttachment = att },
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
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box {
                    IconButton(
                        onClick = { showAttachMenu = true },
                        enabled = !state.isProcessingAttachment,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("chat_attach_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AttachFile,
                            contentDescription = if (state.isVisionReady) {
                                "Attach file or image for visual chat"
                            } else {
                                "Attach file or read text from image"
                            },
                            tint = if (pendingAttachments.isNotEmpty() || state.activeAttachments.isNotEmpty()) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    DropdownMenu(
                        expanded = showAttachMenu,
                        onDismissRequest = { showAttachMenu = false },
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
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Description,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                showAttachMenu = false
                                documentPickerLauncher.launch(AttachmentLimits.SUPPORTED_DOCUMENT_MIME_TYPES)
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
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.ImageSearch,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                showAttachMenu = false
                                imagePickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier.testTag("chat_attach_image_ocr_option"),
                        )
                    }
                }

                IconButton(
                    onClick = onOpenVoice,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("chat_voice_shortcut"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Mic,
                        contentDescription = "Open voice console",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = when {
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
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_prompt_input"),
                )

                if (state.isGenerating) {
                    IconButton(
                        onClick = onStopGeneration,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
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
                        onClick = {
                            val toSend = inputText
                            if (toSend.isNotBlank() || pendingAttachments.isNotEmpty()) {
                                inputText = ""
                                onSendPrompt(toSend)
                            }
                        },
                        enabled = canSend,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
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
    }
}

@Composable
private fun FirstLaunchSetupCard(
    setupModel: LocalModelSpec?,
    fallbackFitReason: String?,
    availableRamGb: Float,
    freeStorageGb: Float,
    onPrimaryAction: (LocalModelSpec) -> Unit,
    onCancelDownload: (String) -> Unit,
    onSeeAllModels: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Run AI privately on this phone",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Download one compact model once, then chat completely offline.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (setupModel != null) {
            val friendlyName = JarvisSampleCatalog.friendlyNameFor(setupModel)
            val sizeLabel = formatModelSize(setupModel.expectedBytes, setupModel.fileSizeGb)
            val ramLabel = String.format(Locale.US, "%.1f GB", setupModel.estimatedRamGb)
            val licenseNote = JarvisSampleCatalog.licenseRestrictionFor(setupModel)
            val isDownloading = setupModel.downloadState == ModelDownloadState.DOWNLOADING ||
                setupModel.downloadState == ModelDownloadState.QUEUED ||
                setupModel.downloadState == ModelDownloadState.VERIFYING_SHA256

            HairlineCard(highlighted = true) {
                Text(
                    text = "Recommended for your phone",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = friendlyName,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = JarvisSampleCatalog.plainDescriptionFor(setupModel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Download $sizeLabel · Needs $ramLabel memory · ${setupModel.license}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!licenseNote.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = licenseNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = CautionAmber,
                    )
                }

                if (availableRamGb > 0f || freeStorageGb > 0f) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Available now: ${String.format(Locale.US, "%.1f GB", availableRamGb)} memory · ${String.format(Locale.US, "%.1f GB", freeStorageGb)} storage",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (!setupModel.errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = setupModel.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = CautionAmber,
                    )
                }

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(16.dp))
                    val pct = (setupModel.downloadProgress * 100).toInt().coerceIn(0, 100)
                    LinearProgressIndicator(
                        progress = { setupModel.downloadProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (setupModel.downloadState == ModelDownloadState.VERIFYING_SHA256) {
                            "Checking file integrity before opening Chat..."
                        } else {
                            "$pct% downloaded — Chat opens automatically when ready."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedButton(
                        onClick = { onCancelDownload(setupModel.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("first_launch_cancel_button"),
                    ) {
                        Text("Cancel download")
                    }
                } else {
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { onPrimaryAction(setupModel) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("first_launch_download_button"),
                    ) {
                        Text(
                            when (setupModel.downloadState) {
                                ModelDownloadState.CANCELLED -> "Resume download"
                                ModelDownloadState.FAILED -> "Try again"
                                else -> "Download and start"
                            }
                        )
                    }
                }
            }
        } else {
            HairlineCard {
                Text(
                    text = "Not enough space or memory right now",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = fallbackFitReason
                        ?: "Close other apps or free up storage, then check Models to choose one.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        TextButton(
            onClick = onSeeAllModels,
            modifier = Modifier.testTag("first_launch_see_all_models"),
        ) {
            Text("See all models")
        }
    }
}

@Composable
private fun MessageItemRow(message: MessageEntity) {
    val isUser = message.role == "USER"
    if (isUser) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 310.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = message.modelName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${String.format(Locale.US, "%.1f", message.tokensPerSec)} tok/s",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (message.sourceNote.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = message.sourceNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("message_source_note"),
                )
            }
        }
    }
}

@Composable
private fun AttachmentChip(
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
