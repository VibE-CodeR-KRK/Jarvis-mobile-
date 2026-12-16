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
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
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
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.attachments.AttachmentKind
import com.example.attachments.AttachmentLimits
import com.example.data.local.AttachmentEntity
import com.example.data.local.MessageEntity
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.example.online.AiProviderConfig
import com.example.online.ModelPickerEntry
import com.example.online.OnlineApiLimits
import com.example.online.OnlineDisclosureFormatter
import com.example.online.OnlineImageStorage
import com.example.pdf.ChatPdfExporter
import com.example.pdf.PdfExportDocument
import com.example.pdf.PdfMarkdownParser
import com.example.ui.JarvisUiState
import com.example.ui.StreamingScrollPolicy
import com.example.ui.components.AllowDownloadDialog
import com.example.ui.components.HairlineCard
import com.example.ui.components.PrototypeDisclosureBanner
import com.example.ui.components.TelemetryPill
import com.example.ui.theme.CautionAmber
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    onSetRouteChatOnline: (Boolean) -> Unit = {},
    onAcknowledgeOnlineConsent: () -> Unit = {},
    onGenerateImage: (String) -> Unit = {},
    onShowNotice: (String) -> Unit = {},
    onSelectModelFromPicker: (ModelPickerEntry) -> Unit = {},
    onSaveProviderConfig: (AiProviderConfig, String?) -> Unit = { _, _ -> },
    onDeleteProviderKey: (String) -> Unit = {},
    onRemoveCustomProvider: (String) -> Unit = {},
    getMaskedProviderKey: (String) -> String? = { null },
    onSaveImageProviderConfig: (String, String, String?) -> Unit = { _, _, _ -> },
    getMaskedImageKey: () -> String? = { null },
    onSetPersonaPreset: (String, String) -> Unit = { _, _ -> },
    onExportChatAsMarkdown: () -> String = { "" },
    onExportChatAsJson: () -> String = { "" },
    onShareChatText: (content: String, filename: String, mimeType: String, chooserTitle: String) -> Unit = { _, _, _, _ -> },
    onAcceptFallbackOffer: () -> Unit = {},
    onDismissFallbackOffer: () -> Unit = {},
    onStopWakeWord: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var inputText by rememberSaveable { mutableStateOf("") }
    var showThreadMenu by rememberSaveable { mutableStateOf(false) }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var showAddProviderDialog by rememberSaveable { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<AiProviderConfig?>(null) }
    var showPersonaDialog by rememberSaveable { mutableStateOf(false) }
    var showAttachMenu by rememberSaveable { mutableStateOf(false) }
    var offlineConfirmTarget by remember { mutableStateOf<LocalModelSpec?>(null) }
    var inspectedAttachment by remember { mutableStateOf<AttachmentEntity?>(null) }
    var showChatFilesDialog by rememberSaveable { mutableStateOf(false) }
    var showWebSearchConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var showOnlineConsentDialog by rememberSaveable { mutableStateOf(false) }
    var pendingOnlinePromptAfterConsent by rememberSaveable { mutableStateOf<String?>(null) }
    var showGenerateImageDialog by rememberSaveable { mutableStateOf(false) }
    var imagePromptInput by rememberSaveable { mutableStateOf("") }
    var showSaveChatPdfMenu by rememberSaveable { mutableStateOf(false) }
    var isExportingPdf by rememberSaveable { mutableStateOf(false) }
    var pendingSavePdfDoc by remember { mutableStateOf<PdfExportDocument?>(null) }
    var pendingSaveImageAttachment by remember { mutableStateOf<AttachmentEntity?>(null) }
    val userAttachedFiles = remember(state.activeAttachments) {
        state.activeAttachments.filter { AttachmentKind.fromStorage(it.kind) != AttachmentKind.GENERATED_IMAGE }
    }
    val pendingAttachments = remember(userAttachedFiles, state.pendingAttachmentIds) {
        userAttachedFiles.filter { it.id in state.pendingAttachmentIds }
    }
    val listState = rememberLazyListState()
    val shareChooserTitle = stringResource(R.string.pdf_share_chooser_title)
    val exportingNotice = stringResource(R.string.pdf_exporting)

    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        val doc = pendingSavePdfDoc
        pendingSavePdfDoc = null
        if (uri == null || doc == null) return@rememberLauncherForActivityResult
        isExportingPdf = true
        onShowNotice(exportingNotice)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ChatPdfExporter.writeToUri(context, uri, doc) }
            }
            isExportingPdf = false
            result.onSuccess { pageCount ->
                val word = if (pageCount == 1) "page" else "pages"
                onShowNotice(context.getString(R.string.pdf_saved_notice, pageCount, word))
            }.onFailure { err ->
                onShowNotice(context.getString(R.string.pdf_save_failed_notice, err.message ?: "unknown error"))
            }
        }
    }

    fun requestSavePdf(doc: PdfExportDocument) {
        if (isExportingPdf) return
        pendingSavePdfDoc = doc
        createPdfLauncher.launch(doc.suggestedFilename)
    }

    fun requestSharePdf(doc: PdfExportDocument) {
        if (isExportingPdf) return
        isExportingPdf = true
        onShowNotice(exportingNotice)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ChatPdfExporter.writeToShareCacheFile(context, doc) }
            }
            isExportingPdf = false
            result.onSuccess { (file, _) ->
                runCatching {
                    ChatPdfExporter.sharePdfFile(context, file, shareChooserTitle)
                }.onFailure { err ->
                    onShowNotice(context.getString(R.string.pdf_save_failed_notice, err.message ?: "no share app available"))
                }
            }.onFailure { err ->
                onShowNotice(context.getString(R.string.pdf_save_failed_notice, err.message ?: "unknown error"))
            }
        }
    }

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

    val imageSaveFallbackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/*"),
    ) { uri ->
        val att = pendingSaveImageAttachment
        pendingSaveImageAttachment = null
        if (uri == null || att == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    val src = File(att.localFilePath)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { input -> input.copyTo(out) }
                        out.flush()
                    } ?: error("Could not open destination.")
                }
            }
            saved.onSuccess { onShowNotice("Saved image: ${att.displayName}") }
                .onFailure { err -> onShowNotice("Could not save image: ${err.message ?: "unknown error"}") }
        }
    }

    fun requestSaveGeneratedImage(att: AttachmentEntity) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    OnlineImageStorage.saveToMediaStoreIfSupported(
                        context = context,
                        sourceFile = File(att.localFilePath),
                        displayName = att.displayName,
                        mimeType = att.mimeType,
                    )
                }
            }
            result.onSuccess { savedViaMediaStore ->
                if (savedViaMediaStore) {
                    onShowNotice("Saved to Pictures/PALM: ${att.displayName}")
                } else {
                    pendingSaveImageAttachment = att
                    imageSaveFallbackLauncher.launch(att.displayName)
                }
            }.onFailure { err ->
                onShowNotice("Could not save image: ${err.message ?: "unknown error"}")
            }
        }
    }

    fun requestShareGeneratedImage(att: AttachmentEntity) {
        scope.launch {
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    OnlineImageStorage.shareGeneratedImage(
                        context = context,
                        sourceFile = File(att.localFilePath),
                        displayName = att.displayName,
                        mimeType = att.mimeType,
                    )
                }
            }
            copied.onFailure { err ->
                onShowNotice("Could not share image: ${err.message ?: "unknown error"}")
            }
        }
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
        !state.onlineConfig.isReadyForChat &&
        state.activeMessages.isEmpty() &&
        state.streamingResponse == null

    if (showOnlineConsentDialog) {
        val pendingText = pendingOnlinePromptAfterConsent ?: inputText
        val recentPairs = state.activeMessages.count { it.role == "ASSISTANT" }.coerceAtMost(OnlineApiLimits.MAX_RECENT_TURNS)
        AlertDialog(
            onDismissRequest = {
                showOnlineConsentDialog = false
                pendingOnlinePromptAfterConsent = null
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Send message online?") },
            text = {
                Text(
                    text = OnlineDisclosureFormatter.buildFirstSendDisclosure(
                        config = state.onlineConfig,
                        currentMessage = pendingText,
                        recentTurnCount = recentPairs,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toSend = pendingOnlinePromptAfterConsent
                        pendingOnlinePromptAfterConsent = null
                        showOnlineConsentDialog = false
                        onAcknowledgeOnlineConsent()
                        onSetRouteChatOnline(true)
                        if (!toSend.isNullOrBlank()) {
                            inputText = ""
                            onSendPrompt(toSend)
                        }
                    },
                    modifier = Modifier.testTag("chat_online_consent_confirm"),
                ) {
                    Text(if (pendingOnlinePromptAfterConsent != null) "Approve & send" else "Approve")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showOnlineConsentDialog = false
                        pendingOnlinePromptAfterConsent = null
                    },
                    modifier = Modifier.testTag("chat_online_consent_cancel"),
                ) {
                    Text("Stay offline")
                }
            },
        )
    }

    if (showGenerateImageDialog) {
        GenerateImageDialog(
            imageProviderConfig = state.imageProviderConfig,
            maskedExistingKey = getMaskedImageKey(),
            imagePromptInput = imagePromptInput,
            isGenerating = state.isGeneratingImage,
            onPromptChange = { imagePromptInput = it },
            onSaveImageProvider = onSaveImageProviderConfig,
            onGenerate = onGenerateImage,
            onDismiss = { showGenerateImageDialog = false },
        )
    }

    if (showModelPicker) {
        ModelPickerDialog(
            installedLocalModels = installedModels,
            activeLocalModelId = state.activeModel?.id,
            providers = state.providers,
            activeProviderId = state.activeProviderId,
            activeOnlineModel = state.onlineConfig.chatModel,
            routeChatOnline = state.routeChatOnline,
            onSelectModel = { entry ->
                showModelPicker = false
                if (!entry.isOffline && !state.onlineConfig.consentAcknowledged) {
                    onSelectModelFromPicker(entry)
                    showOnlineConsentDialog = true
                } else {
                    onSelectModelFromPicker(entry)
                }
            },
            onEditProvider = { prov ->
                showModelPicker = false
                editingProvider = prov
            },
            onAddProvider = {
                showModelPicker = false
                editingProvider = null
                showAddProviderDialog = true
            },
            onManageLocalModels = {
                showModelPicker = false
                onOpenModels()
            },
            onDismiss = { showModelPicker = false },
        )
    }

    if (showAddProviderDialog || editingProvider != null) {
        val target = editingProvider
        ProviderEditorDialog(
            initialProvider = target,
            maskedExistingKey = target?.let { getMaskedProviderKey(it.id) },
            onSave = onSaveProviderConfig,
            onDeleteKey = onDeleteProviderKey,
            onRemoveProvider = onRemoveCustomProvider,
            onDismiss = {
                showAddProviderDialog = false
                editingProvider = null
            },
        )
    }

    if (showPersonaDialog) {
        PersonaPickerDialog(
            currentPresetId = state.personaPreset,
            customInstructions = state.customSystemInstructions,
            onSelect = onSetPersonaPreset,
            onDismiss = { showPersonaDialog = false },
        )
    }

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
        AttachmentInfoDialog(
            attachment = att,
            onClose = { inspectedAttachment = null },
            onRemove = {
                inspectedAttachment = null
                onRemoveAttachment(att.id)
            },
        )
    }

    if (showChatFilesDialog) {
        ChatFilesDialog(
            userAttachedFiles = userAttachedFiles,
            onInspect = { att ->
                showChatFilesDialog = false
                inspectedAttachment = att
            },
            onRemove = onRemoveAttachment,
            onDismiss = { showChatFilesDialog = false },
        )
    }

    var autoFollowBottom by remember(state.activeConversationId) { mutableStateOf(true) }
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            StreamingScrollPolicy.isNearBottom(
                lastVisibleItemIndex = lastVisible,
                totalItemCount = info.totalItemsCount,
                thresholdItems = 1,
            )
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to isNearBottom }
            .collect { (scrolling, nearBottom) ->
                if (scrolling) {
                    autoFollowBottom = nearBottom
                }
            }
    }
    LaunchedEffect(state.activeMessages.size, state.streamingResponse) {
        val totalItems = listState.layoutInfo.totalItemsCount
        if (totalItems > 0 && StreamingScrollPolicy.shouldAutoScroll(autoFollowBottom, listState.isScrollInProgress)) {
            if (state.streamingResponse != null) {
                listState.scrollToItem(totalItems - 1)
            } else {
                listState.animateScrollToItem(totalItems - 1)
            }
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
                            state.routeChatOnline && state.onlineConfig.isReadyForChat ->
                                "Online · ${state.onlineConfig.chatModel} · HTTPS"
                            currentModel != null -> "${JarvisSampleCatalog.friendlyNameFor(currentModel)} · Ready offline"
                            !state.isNativeLlamaAvailable -> "On-device AI engine missing in this build"
                            activeDownload != null -> "Downloading ${JarvisSampleCatalog.friendlyNameFor(activeDownload)}..."
                            installedModels.isNotEmpty() -> "Choose a model to chat"
                            state.onlineConfig.isReadyForChat -> "Tap Offline mode chip to switch online"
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
                                        state.routeChatOnline && state.onlineConfig.isReadyForChat -> state.onlineConfig.chatModel
                                        activeModel != null -> JarvisSampleCatalog.friendlyNameFor(activeModel)
                                        else -> "Model"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (state.routeChatOnline && state.onlineConfig.isReadyForChat) {
                                        MaterialTheme.colorScheme.tertiary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 136.dp),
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
            ChatActionChipsRow(
                state = state,
                activeTitle = activeTitle,
                userAttachedFiles = userAttachedFiles,
                isExportingPdf = isExportingPdf,
                showSaveChatPdfMenu = showSaveChatPdfMenu,
                onShowSaveChatPdfMenuChange = { showSaveChatPdfMenu = it },
                onToggleMemoryInjection = onToggleMemoryInjection,
                onOpenMemory = onOpenMemory,
                onSetUseWebSearchForNextMessage = onSetUseWebSearchForNextMessage,
                onShowWebSearchConfirm = { showWebSearchConfirmDialog = true },
                onSetRouteChatOnline = onSetRouteChatOnline,
                onRequestOnlineConsent = {
                    pendingOnlinePromptAfterConsent = null
                    showOnlineConsentDialog = true
                },
                onOpenPersonaDialog = { showPersonaDialog = true },
                onOpenGenerateImageDialog = { showGenerateImageDialog = true },
                onOpenFilesDialog = { showChatFilesDialog = true },
                onSavePdf = ::requestSavePdf,
                onSharePdf = ::requestSharePdf,
                onExportChatAsMarkdown = onExportChatAsMarkdown,
                onExportChatAsJson = onExportChatAsJson,
                onShareChatText = onShareChatText,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
            if (!state.isNativeLlamaAvailable && !state.onlineConfig.isReadyForChat) {
                item {
                    PrototypeDisclosureBanner(
                        text = "This app build is missing its on-device AI engine. Install the ARM64 native APK build, or enable Online AI in Settings.",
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
                            text = when {
                                state.routeChatOnline && state.onlineConfig.isReadyForChat ->
                                    "Online mode active (${state.onlineConfig.chatModel})"
                                state.activeModel != null -> "Private chat on your phone"
                                else -> "Ready to start"
                            },
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = when {
                                state.routeChatOnline && state.onlineConfig.isReadyForChat ->
                                    "Messages go over HTTPS. Memories stay off unless enabled in Settings; files stay on phone."
                                state.activeModel != null -> "Messages stay on this device and run offline."
                                else -> "Load an installed model to chat offline, or switch on Online mode."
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
                val linkedImage = if (msg.role == "ASSISTANT" && msg.backendName == OnlineApiLimits.BACKEND_ONLINE_IMAGE) {
                    state.activeAttachments.firstOrNull { att ->
                        AttachmentKind.fromStorage(att.kind) == AttachmentKind.GENERATED_IMAGE &&
                            msg.sourceNote.contains(att.displayName)
                    }
                } else {
                    null
                }
                MessageItemRow(
                    message = msg,
                    generatedImage = linkedImage,
                    exportEnabled = !isExportingPdf,
                    onSaveGeneratedImage = ::requestSaveGeneratedImage,
                    onShareGeneratedImage = ::requestShareGeneratedImage,
                    onSaveReplyPdf = { targetMsg ->
                        requestSavePdf(
                            PdfMarkdownParser.buildSingleReplyDocument(
                                message = targetMsg,
                                conversationTitle = activeTitle,
                            )
                        )
                    },
                    onShareReplyPdf = { targetMsg ->
                        requestSharePdf(
                            PdfMarkdownParser.buildSingleReplyDocument(
                                message = targetMsg,
                                conversationTitle = activeTitle,
                            )
                        )
                    },
                )
            }

            if (state.streamingResponse != null) {
                item(key = "streaming_active") {
                    StreamingReplyCard(
                        streamingResponse = state.streamingResponse,
                        streamingTps = state.streamingTps,
                        isSearchingWeb = state.isSearchingWeb,
                        routeChatOnline = state.routeChatOnline,
                    )
                }
            }
        }

            if (StreamingScrollPolicy.shouldShowJumpToBottom(isNearBottom, listState.layoutInfo.totalItemsCount)) {
                SmallFloatingActionButton(
                    onClick = {
                        autoFollowBottom = true
                        scope.launch {
                            val lastIndex = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                            listState.animateScrollToItem(lastIndex)
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp)
                        .size(48.dp)
                        .testTag("chat_jump_to_bottom"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "Jump to bottom",
                    )
                }
            }
        }

        if (state.isWakeWordListening) {
            WakeWordActiveBanner(onStop = onStopWakeWord)
        }

        state.pendingFallbackOffer?.let { offer ->
            FallbackOfferCard(
                offer = offer,
                onAccept = onAcceptFallbackOffer,
                onDismiss = onDismissFallbackOffer,
            )
        }

        if (!showFirstLaunchSetup) {
            ChatComposerBar(
                state = state,
                inputText = inputText,
                onInputTextChange = { inputText = it },
                pendingAttachments = pendingAttachments,
                userAttachedFiles = userAttachedFiles,
                showAttachMenu = showAttachMenu,
                onShowAttachMenuChange = { showAttachMenu = it },
                onPickDocument = {
                    documentPickerLauncher.launch(AttachmentLimits.SUPPORTED_DOCUMENT_MIME_TYPES)
                },
                onPickImage = {
                    imagePickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onInspectAttachment = { inspectedAttachment = it },
                onRemoveAttachment = onRemoveAttachment,
                onOpenVoice = onOpenVoice,
                onStopGeneration = onStopGeneration,
                onSendClick = { toSend ->
                    if (toSend.isNotBlank() || pendingAttachments.isNotEmpty()) {
                        if (state.routeChatOnline && !state.onlineConfig.consentAcknowledged) {
                            pendingOnlinePromptAfterConsent = toSend
                            showOnlineConsentDialog = true
                        } else {
                            inputText = ""
                            onSendPrompt(toSend)
                        }
                    }
                },
            )
        }
    }
}

