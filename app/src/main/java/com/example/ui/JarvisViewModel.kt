package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.JarvisApplication
import com.example.attachments.AttachmentKind
import com.example.attachments.DocumentChunker
import com.example.data.local.AttachmentEntity
import com.example.runtime.ChatHistory
import com.example.data.local.ConversationEntity
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.example.data.repository.DownloadPreflightResult
import com.example.data.repository.JarvisSampleCatalog
import com.example.data.repository.MemoryRepository
import com.example.data.repository.MemorySaveUndoToken
import com.example.memory.MemoryContextBuilder
import com.example.memory.MemoryProfileSummary
import com.example.memory.UserMemoryExtractor
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.HardwareProfile
import com.example.domain.model.InferenceMetricsSnapshot
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.PermissionModule
import com.example.domain.model.PermissionStatus
import com.example.domain.model.QuantizationLevel
import com.example.domain.model.RamBudget
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import com.example.domain.model.VoiceAssistantState
import com.example.runtime.InferenceConfig
import com.example.runtime.ModelLoadResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class JarvisUiState(
    val models: List<LocalModelSpec> = emptyList(),
    val selectedBackendFilter: RuntimeBackend? = null,
    val isNativeLlamaAvailable: Boolean = false,
    val ramBudget: RamBudget = RamBudget(0, 0, 0, false, 0, 0, 3800),
    val runtimeNotice: String? = null,
    val conversations: List<ConversationEntity> = emptyList(),
    val activeConversationId: String? = null,
    val activeMessages: List<MessageEntity> = emptyList(),
    val activeAttachments: List<AttachmentEntity> = emptyList(),
    val pendingAttachmentIds: Set<String> = emptySet(),
    val isProcessingAttachment: Boolean = false,
    val isVisionReady: Boolean = false,
    val visionMmprojName: String? = null,
    val visionMmprojPath: String? = null,
    val streamingResponse: String? = null,
    val streamingTps: Float = 0f,
    val isGenerating: Boolean = false,
    val isSwitchingModel: Boolean = false,
    val switchingToModelName: String? = null,
    val injectMemoryContext: Boolean = true,
    val memoryEnabled: Boolean = true,
    val attachScreenContext: Boolean = false,
    val memoryFacts: List<MemoryFactEntity> = emptyList(),
    val allMemoryFacts: List<MemoryFactEntity> = emptyList(),
    val memoryProfile: MemoryProfileSummary = MemoryProfileSummary(),
    val memorySearchQuery: String = "",
    val memoryCategoryFilter: String = "ALL",
    val agentLogs: List<AgentActionLog> = emptyList(),
    val screenCapture: ScreenCaptureContext = JarvisSampleCatalog.initialEmptyScreenCapture(),
    val isScreenSessionActive: Boolean = false,
    val areNotificationsEnabled: Boolean = true,
    val permissions: List<PermissionModule> = emptyList(),
    val voiceState: VoiceAssistantState = VoiceAssistantState(),
    val isOnDeviceSttAvailable: Boolean = false,
    val hardwareProfile: HardwareProfile,
    val metricsTimeline: List<InferenceMetricsSnapshot> = emptyList(),
    val offlineOnly: Boolean = true,
    val webSearchEnabled: Boolean = false,
    val useWebSearchForNextMessage: Boolean = false,
    val isSearchingWeb: Boolean = false,
    val autoUnloadMinutes: Int = 10,
    val contextWindow: Int = 4096,
    val maxModelRamMb: Int = 3800,
    val requireAgentConfirmation: Boolean = true,
    val darkTheme: Boolean = true,
    val kvQuant: String = "Q8_0",
    val onlineConfig: com.example.online.OnlineApiConfig = com.example.online.OnlineApiConfig(),
    val routeChatOnline: Boolean = false,
    val isTestingOnlineConnection: Boolean = false,
    val onlineTestStatus: String? = null,
    val isGeneratingImage: Boolean = false,
    val piperVoices: List<com.example.voice.PiperVoiceSpec> = emptyList(),
    val selectedTtsVoiceId: String = com.example.voice.PiperVoiceCatalog.VOICE_ID_SYSTEM_TTS,
    val isSherpaRuntimeBundled: Boolean = false,
    val providers: List<com.example.online.AiProviderConfig> = emptyList(),
    val activeProviderId: String = "provider_openai",
    val imageProviderConfig: com.example.online.ImageProviderConfig = com.example.online.ImageProviderConfig(),
    val personaPreset: String = "default",
    val customSystemInstructions: String = "",
    val wakeWordEnabled: Boolean = false,
    val isWakeWordListening: Boolean = false,
    val wakeWordStatusNote: String = "Off. Requires explicit consent and on-device speech recognition.",
    val speechSpeedPercent: Int = 100,
    val onlineTtsConfig: com.example.online.OnlineTtsConfig = com.example.online.OnlineTtsConfig(),
    val pendingFallbackOffer: PendingFallbackOffer? = null,
) {
    val activeModel: LocalModelSpec? get() = models.firstOrNull { it.isLoaded }
    val pendingConfirmationCount: Int get() = agentLogs.count { it.status == AgentStepStatus.AWAITING_CONFIRMATION }
}

private data class StreamingSlice(
    val streamingResponse: String? = null,
    val streamingTps: Float = 0f,
)

data class MemorySavedNotice(
    val message: String,
    val undoTokens: List<MemorySaveUndoToken>,
)

private data class ChatAndFilterSlice(
    val selectedBackendFilter: RuntimeBackend? = null,
    val runtimeNotice: String? = null,
    val activeConversationId: String? = null,
    val attachScreenContext: Boolean = false,
    val memorySearchQuery: String = "",
    val memoryCategoryFilter: String = "ALL",
    val metricsTimeline: List<InferenceMetricsSnapshot> = emptyList(),
    val isSwitchingModel: Boolean = false,
    val switchingToModelName: String? = null,
    val isProcessingAttachment: Boolean = false,
    val pendingAttachmentIds: Set<String> = emptySet(),
    val useWebSearchForNextMessage: Boolean = false,
    val isSearchingWeb: Boolean = false,
    val routeChatOnline: Boolean = false,
    val isTestingOnlineConnection: Boolean = false,
    val onlineTestStatus: String? = null,
    val isGeneratingImage: Boolean = false,
    val isOnlineGenerating: Boolean = false,
    val activeProviderIdOverride: String? = null,
    val wakeWordEnabled: Boolean = false,
    val wakeWordStatusNote: String = "Off. Requires explicit consent and on-device speech recognition.",
    val pendingFallbackOffer: PendingFallbackOffer? = null,
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as JarvisApplication
    private val memoryRepository = app.memoryRepository
    private val attachmentRepository = app.attachmentRepository
    private val modelStorageRepository = app.modelStorageRepository
    private val telemetryProvider = app.telemetryProvider
    private val runtimeManager = app.runtimeManager
    private val voiceController = app.voiceController
    private val screenController = app.screenController
    private val agentController = app.agentController
    private val webSearchClient = app.webSearchClient
    private val apiKeyVault = app.apiKeyVault
    private val onlineApiClient = app.onlineApiClient
    private val piperVoiceManager = app.piperVoiceManager
    private val onlineTtsPlayer = com.example.voice.OnlineTtsPlayer(app)
    private val wakeWordController = com.example.voice.WakeWordListenerController()

    private val uiSlice = MutableStateFlow(ChatAndFilterSlice())
    private val streamingSlice = MutableStateFlow(StreamingSlice())
    private val permissionTick = MutableStateFlow(0)
    private val apiKeyTick = MutableStateFlow(0)
    private val pendingAutoLoadModelId = MutableStateFlow<String?>(null)
    private val _openChatEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val openChatEvents: SharedFlow<Unit> = _openChatEvents.asSharedFlow()
    private val _memorySavedEvents = MutableSharedFlow<MemorySavedNotice>(extraBufferCapacity = 4)
    val memorySavedEvents: SharedFlow<MemorySavedNotice> = _memorySavedEvents.asSharedFlow()

    private val attemptedStartupAutoReload = java.util.concurrent.atomic.AtomicBoolean(false)
    private var generationJob: Job? = null
    private var stopJob: Job? = null

    private val resolvedActiveConversationIdFlow = combine(
        uiSlice.map { it.activeConversationId }.distinctUntilChanged(),
        memoryRepository.conversations.map { it.firstOrNull()?.id }.distinctUntilChanged(),
    ) { selectedId, firstConvId ->
        selectedId ?: firstConvId
    }.distinctUntilChanged()

    private val activeMessagesFlow = resolvedActiveConversationIdFlow
        .flatMapLatest { convId ->
            if (convId == null) flowOf(emptyList())
            else memoryRepository.observeMessages(convId)
        }

    private val activeAttachmentsFlow = resolvedActiveConversationIdFlow
        .flatMapLatest { convId ->
            if (convId == null) flowOf(emptyList())
            else attachmentRepository.observeAttachments(convId)
        }

    private val activeConversationContentFlow = combine(
        activeMessagesFlow,
        activeAttachmentsFlow,
    ) { messages, attachments ->
        messages to attachments
    }

    private val filteredMemoriesFlow = uiSlice
        .map { it.memorySearchQuery }
        .distinctUntilChanged()
        .flatMapLatest { query ->
            memoryRepository.searchMemories(query)
        }

    private val memoryListsFlow = combine(
        filteredMemoriesFlow,
        memoryRepository.memoryFacts,
    ) { filtered, all ->
        filtered to all
    }

    private val coreDataFlow = combine(
        uiSlice,
        modelStorageRepository.models,
        runtimeManager.activeModel,
        runtimeManager.isGenerating,
        memoryRepository.conversations,
        activeConversationContentFlow,
        memoryListsFlow,
        memoryRepository.preferencesMap,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val contentPair = values[5] as Pair<List<MessageEntity>, List<AttachmentEntity>>
        @Suppress("UNCHECKED_CAST")
        val memPair = values[6] as Pair<List<MemoryFactEntity>, List<MemoryFactEntity>>
        CoreStateBundle(
            slice = values[0] as ChatAndFilterSlice,
            models = values[1] as List<LocalModelSpec>,
            activeModel = values[2] as LocalModelSpec?,
            isGenerating = values[3] as Boolean,
            conversations = values[4] as List<ConversationEntity>,
            messages = contentPair.first,
            attachments = contentPair.second,
            memories = memPair.first,
            allMemories = memPair.second,
            prefs = values[7] as Map<String, String>,
        )
    }

    private val permissionSnapshotFlow = combine(
        permissionTick,
        screenController.isSessionActive,
    ) { _, captureActive ->
        val notificationsEnabled = areSystemNotificationsEnabled()
        PermissionSnapshot(
            notificationsEnabled = notificationsEnabled,
            permissions = buildLivePermissionModules(
                notificationsEnabled = notificationsEnabled,
                captureActive = captureActive,
            ),
            isOnDeviceSttAvailable = voiceController.isOnDeviceSttAvailable(),
        )
    }

    private val systemStateFlow = combine(
        telemetryProvider.observeHardwareProfile(),
        memoryRepository.agentAudits,
        screenController.captureContext,
        screenController.isSessionActive,
        voiceController.state,
    ) { hardware, audits, capture, captureActive, voice ->
        SystemStateBundle(
            hardware = hardware,
            audits = audits,
            capture = capture,
            captureActive = captureActive,
            voice = voice,
        )
    }

    private val runtimeAndVaultFlow = combine(
        runtimeManager.isVisionReady,
        apiKeyTick,
        piperVoiceManager.voices,
    ) { isVisionReady, _, piperVoices ->
        Triple(isVisionReady, apiKeyVault.hasApiKey(), piperVoices)
    }

    private val stableUiStateFlow = combine(
        coreDataFlow,
        systemStateFlow,
        permissionSnapshotFlow,
        runtimeAndVaultFlow,
    ) { core, sys, perm, visionKeyVoices ->
        val (isVisionReady, hasOnlineApiKey, piperVoices) = visionKeyVoices
        val slice = core.slice
        val prefs = core.prefs
        val offlineOnly = prefs[MemoryRepository.PREF_OFFLINE_ONLY]?.toBooleanStrictOrNull() ?: true
        val webSearchEnabled = prefs[MemoryRepository.PREF_WEB_SEARCH_ENABLED]?.toBooleanStrictOrNull() ?: false
        val autoUnloadMinutes = prefs[MemoryRepository.PREF_AUTO_UNLOAD_MINUTES]?.toIntOrNull() ?: 10
        val contextWindow = prefs[MemoryRepository.PREF_CONTEXT_WINDOW]?.toIntOrNull() ?: 4096
        val maxModelRamMb = prefs[MemoryRepository.PREF_MAX_MODEL_RAM_MB]?.toIntOrNull() ?: 3800
        val requireConfirm = prefs[MemoryRepository.PREF_REQUIRE_AGENT_CONFIRM]?.toBooleanStrictOrNull() ?: true
        val darkTheme = prefs[MemoryRepository.PREF_DARK_THEME]?.toBooleanStrictOrNull() ?: true
        val kvQuant = prefs[MemoryRepository.PREF_KV_QUANT] ?: "Q8_0"
        val memoryEnabled = prefs[MemoryRepository.PREF_MEMORY_ENABLED]?.toBooleanStrictOrNull() ?: true
        val visionMmprojPath = prefs[MemoryRepository.PREF_VISION_MMPROJ_PATH]?.takeIf { it.isNotBlank() }
        val visionMmprojName = prefs[MemoryRepository.PREF_VISION_MMPROJ_NAME]?.takeIf { it.isNotBlank() }
        val activeProviderId = slice.activeProviderIdOverride
            ?: prefs[MemoryRepository.PREF_ONLINE_ACTIVE_PROVIDER_ID]
            ?: "provider_openai"
        val rawProviders = prefs[MemoryRepository.PREF_ONLINE_PROVIDERS_JSON]?.let {
            com.example.online.OnlineProviderCatalog.decodeProvidersJson(it)
        } ?: com.example.online.OnlineProviderCatalog.DEFAULT_PROVIDERS
        val providers = rawProviders.map { prov ->
            val hasKey = apiKeyVault.hasApiKey(prov.id) || (prov.id == "provider_openai" && hasOnlineApiKey)
            prov.copy(hasApiKey = hasKey)
        }
        val activeProv = providers.firstOrNull { it.id == activeProviderId } ?: providers.first()

        val personaPreset = prefs[MemoryRepository.PREF_PERSONA_PRESET] ?: com.example.domain.model.PersonaCatalog.PRESET_DEFAULT
        val customInstructions = prefs[MemoryRepository.PREF_CUSTOM_SYSTEM_INSTRUCTIONS].orEmpty()
        val speechSpeedPercent = (prefs[MemoryRepository.PREF_SPEECH_SPEED_PERCENT]?.toIntOrNull() ?: 100).coerceIn(50, 200)

        val imageProviderConfig = com.example.online.ImageProviderConfig(
            baseUrl = prefs[MemoryRepository.PREF_IMAGE_GEN_BASE_URL]?.takeIf { it.isNotBlank() }
                ?: com.example.online.OnlineApiLimits.DEFAULT_BASE_URL,
            model = prefs[MemoryRepository.PREF_IMAGE_GEN_MODEL]?.takeIf { it.isNotBlank() }
                ?: com.example.online.OnlineApiLimits.DEFAULT_IMAGE_MODEL,
            hasApiKey = apiKeyVault.hasApiKey(com.example.online.ApiKeyVault.IMAGE_SLOT) || hasOnlineApiKey,
        )

        val onlineTtsConfig = com.example.online.OnlineTtsConfig(
            enabled = prefs[MemoryRepository.PREF_ONLINE_TTS_ENABLED]?.toBooleanStrictOrNull() ?: false,
            baseUrl = prefs[MemoryRepository.PREF_ONLINE_TTS_BASE_URL]?.takeIf { it.isNotBlank() }
                ?: com.example.online.OnlineApiLimits.DEFAULT_BASE_URL,
            model = prefs[MemoryRepository.PREF_ONLINE_TTS_MODEL]?.takeIf { it.isNotBlank() }
                ?: com.example.online.OnlineTtsLimits.DEFAULT_TTS_MODEL,
            voice = prefs[MemoryRepository.PREF_ONLINE_TTS_VOICE]?.takeIf { it.isNotBlank() }
                ?: com.example.online.OnlineTtsLimits.DEFAULT_TTS_VOICE,
            hasApiKey = apiKeyVault.hasApiKey(com.example.online.ApiKeyVault.TTS_SLOT),
        )

        val onlineConfig = com.example.online.OnlineApiConfig(
            enabled = prefs[MemoryRepository.PREF_ONLINE_AI_ENABLED]?.toBooleanStrictOrNull() ?: false,
            baseUrl = activeProv.baseUrl,
            chatModel = prefs[MemoryRepository.PREF_ONLINE_CHAT_MODEL]?.takeIf { it.isNotBlank() }
                ?: activeProv.defaultChatModel,
            imageModel = imageProviderConfig.model,
            hasApiKey = activeProv.hasApiKey,
            includeMemoriesApproved = prefs[MemoryRepository.PREF_ONLINE_INCLUDE_MEMORIES]?.toBooleanStrictOrNull() ?: false,
            consentAcknowledged = prefs[MemoryRepository.PREF_ONLINE_CONSENT_ACK]?.toBooleanStrictOrNull() ?: false,
        )

        val resolvedModels = core.models.map { spec ->
            spec.copy(isLoaded = core.activeModel?.id == spec.id)
        }
        val loadedSpec = resolvedModels.firstOrNull { it.isLoaded }
        val modelMb = loadedSpec?.let { (it.estimatedRamGb * 1024f).toInt() } ?: 0
        val kvMb = if (loadedSpec != null) ((contextWindow / 4096f) * 280).toInt() else 0

        val totalPhysMb = (sys.hardware.physicalRamGb * 1024f).toInt()
        val availPhysMb = (sys.hardware.availableRamGb * 1024f).toInt()
        val resolvedConvId = slice.activeConversationId ?: core.conversations.firstOrNull()?.id

        val filteredMemories = core.memories.filter { fact ->
            slice.memoryCategoryFilter == "ALL" || fact.category == slice.memoryCategoryFilter
        }
        val memoryProfile = MemoryContextBuilder.buildProfileSummary(core.allMemories)

        JarvisUiState(
            models = resolvedModels,
            selectedBackendFilter = slice.selectedBackendFilter,
            isNativeLlamaAvailable = runtimeManager.isNativeLlamaAvailable(),
            ramBudget = RamBudget(
                totalPhysicalMb = totalPhysMb,
                availablePhysicalMb = availPhysMb,
                lowMemoryThresholdMb = sys.hardware.lowMemoryThresholdMb,
                isLowMemory = sys.hardware.isLowMemory,
                modelLoadedMb = modelMb,
                kvCacheMb = kvMb,
                maxModelRamMb = maxModelRamMb,
            ),
            runtimeNotice = slice.runtimeNotice,
            conversations = core.conversations,
            activeConversationId = resolvedConvId,
            activeMessages = core.messages,
            activeAttachments = core.attachments,
            pendingAttachmentIds = slice.pendingAttachmentIds.intersect(core.attachments.mapTo(HashSet()) { it.id }),
            isProcessingAttachment = slice.isProcessingAttachment,
            isVisionReady = isVisionReady,
            visionMmprojName = visionMmprojName,
            visionMmprojPath = visionMmprojPath,
            isGenerating = core.isGenerating || slice.isOnlineGenerating,
            isSwitchingModel = slice.isSwitchingModel,
            switchingToModelName = slice.switchingToModelName,
            injectMemoryContext = memoryEnabled,
            memoryEnabled = memoryEnabled,
            attachScreenContext = slice.attachScreenContext,
            memoryFacts = filteredMemories,
            allMemoryFacts = core.allMemories,
            memoryProfile = memoryProfile,
            memorySearchQuery = slice.memorySearchQuery,
            memoryCategoryFilter = slice.memoryCategoryFilter,
            agentLogs = sys.audits,
            screenCapture = sys.capture,
            isScreenSessionActive = sys.captureActive,
            areNotificationsEnabled = perm.notificationsEnabled,
            permissions = perm.permissions,
            voiceState = sys.voice,
            isOnDeviceSttAvailable = perm.isOnDeviceSttAvailable,
            hardwareProfile = sys.hardware,
            metricsTimeline = slice.metricsTimeline,
            offlineOnly = offlineOnly,
            webSearchEnabled = webSearchEnabled,
            useWebSearchForNextMessage = slice.useWebSearchForNextMessage,
            isSearchingWeb = slice.isSearchingWeb,
            autoUnloadMinutes = autoUnloadMinutes,
            contextWindow = contextWindow,
            maxModelRamMb = maxModelRamMb,
            requireAgentConfirmation = requireConfirm,
            darkTheme = darkTheme,
            kvQuant = kvQuant,
            onlineConfig = onlineConfig,
            routeChatOnline = slice.routeChatOnline && onlineConfig.isReadyForChat,
            isTestingOnlineConnection = slice.isTestingOnlineConnection,
            onlineTestStatus = slice.onlineTestStatus,
            isGeneratingImage = slice.isGeneratingImage,
            piperVoices = piperVoices,
            selectedTtsVoiceId = prefs[MemoryRepository.PREF_SELECTED_TTS_VOICE]?.takeIf { it.isNotBlank() }
                ?: com.example.voice.PiperVoiceCatalog.VOICE_ID_SYSTEM_TTS,
            isSherpaRuntimeBundled = piperVoiceManager.isSherpaRuntimeBundled,
            providers = providers,
            activeProviderId = activeProv.id,
            imageProviderConfig = imageProviderConfig,
            personaPreset = personaPreset,
            customSystemInstructions = customInstructions,
            wakeWordEnabled = slice.wakeWordEnabled || com.example.voice.WakeWordService.isRunning.value,
            isWakeWordListening = wakeWordController.state.value.isActivelyListening || com.example.voice.WakeWordService.isRunning.value,
            wakeWordStatusNote = slice.wakeWordStatusNote,
            speechSpeedPercent = speechSpeedPercent,
            onlineTtsConfig = onlineTtsConfig,
            pendingFallbackOffer = slice.pendingFallbackOffer,
        )
    }

    // Streaming updates attach at the outermost layer so tokens never trigger DB queries,
    // permission IPC checks, or runtime policy updates.
    val uiState: StateFlow<JarvisUiState> = combine(
        stableUiStateFlow,
        streamingSlice,
    ) { base, streaming ->
        base.copy(
            streamingResponse = streaming.streamingResponse,
            streamingTps = streaming.streamingTps,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = JarvisUiState(
            isNativeLlamaAvailable = runtimeManager.isNativeLlamaAvailable(),
            hardwareProfile = telemetryProvider.readHardwareProfile(),
            permissions = buildLivePermissionModules(
                notificationsEnabled = areSystemNotificationsEnabled(),
                captureActive = false,
            ),
        ),
    )

    init {
        viewModelScope.launch {
            memoryRepository.ensureSeeded()
            modelStorageRepository.ensureCatalogSeededAndReconciled()
            runCatching { attachmentRepository.reconcileOrphanedFiles() }
            maybeAutoReloadLastModel()
        }
        viewModelScope.launch {
            memoryRepository.preferencesMap
                .map { prefs ->
                    Triple(
                        prefs[MemoryRepository.PREF_AUTO_UNLOAD_MINUTES]?.toIntOrNull() ?: 10,
                        InferenceConfig(
                            contextWindow = prefs[MemoryRepository.PREF_CONTEXT_WINDOW]?.toIntOrNull() ?: 4096,
                            kvCacheQuant = prefs[MemoryRepository.PREF_KV_QUANT] ?: "Q8_0",
                            maxModelRamMb = prefs[MemoryRepository.PREF_MAX_MODEL_RAM_MB]?.toIntOrNull() ?: 3800,
                        ),
                        prefs[MemoryRepository.PREF_OFFLINE_ONLY]?.toBooleanStrictOrNull() ?: true,
                    )
                }
                .distinctUntilChanged()
                .collect { (autoUnloadMinutes, config, _) ->
                    runtimeManager.updatePolicy(
                        autoUnloadMinutes = autoUnloadMinutes,
                        config = config,
                    )
                }
        }
        viewModelScope.launch {
            runtimeManager.runtimeNotices.collect { msg ->
                uiSlice.update { it.copy(runtimeNotice = msg) }
            }
        }
        viewModelScope.launch {
            combine(
                com.example.voice.WakeWordService.isRunning,
                com.example.voice.WakeWordService.statusNote,
            ) { running, note -> running to note }.collect { (running, note) ->
                if (!running && wakeWordController.state.value.isActivelyListening) {
                    wakeWordController.stop()
                }
                uiSlice.update { it.copy(wakeWordEnabled = running, wakeWordStatusNote = note) }
            }
        }
        viewModelScope.launch {
            modelStorageRepository.models.collect { models ->
                val targetId = pendingAutoLoadModelId.value ?: return@collect
                val target = models.firstOrNull { it.id == targetId } ?: return@collect
                when (target.downloadState) {
                    com.example.domain.model.ModelDownloadState.INSTALLED -> {
                        pendingAutoLoadModelId.value = null
                        loadModel(modelId = targetId, openChatOnSuccess = true)
                    }
                    com.example.domain.model.ModelDownloadState.FAILED,
                    com.example.domain.model.ModelDownloadState.CANCELLED -> {
                        pendingAutoLoadModelId.value = null
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun areSystemNotificationsEnabled(): Boolean {
        val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                app,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        return runtimeGranted && NotificationManagerCompat.from(app).areNotificationsEnabled()
    }

    private fun buildLivePermissionModules(
        notificationsEnabled: Boolean,
        captureActive: Boolean,
    ): List<PermissionModule> {
        val micGranted = ContextCompat.checkSelfPermission(
            app,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        return JarvisSampleCatalog.initialPermissions().map { mod ->
            val status = when (mod.id) {
                "perm_mic" -> if (micGranted) PermissionStatus.GRANTED else PermissionStatus.DENIED
                "perm_notifications" -> if (notificationsEnabled) PermissionStatus.GRANTED else PermissionStatus.DENIED
                "perm_mediaprojection" -> if (captureActive) PermissionStatus.GRANTED else PermissionStatus.DENIED
                else -> PermissionStatus.DENIED
            }
            mod.copy(status = status)
        }
    }

    fun refreshOsPermissions() {
        voiceController.refreshCapabilities()
        permissionTick.update { it + 1 }
    }

    fun selectConversation(conversationId: String) {
        uiSlice.update { it.copy(activeConversationId = conversationId, pendingAttachmentIds = emptySet()) }
    }

    fun createNewConversation() {
        viewModelScope.launch {
            val activeModelId = uiState.value.activeModel?.id ?: "none"
            val nextNumber = uiState.value.conversations.size + 1
            val id = memoryRepository.createConversation(
                title = "Local Session #$nextNumber",
                modelId = activeModelId,
            )
            uiSlice.update { it.copy(activeConversationId = id, pendingAttachmentIds = emptySet()) }
        }
    }

    fun toggleMemoryInjection() {
        setMemoryEnabled(!uiState.value.memoryEnabled)
    }

    fun setMemoryEnabled(enabled: Boolean) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_MEMORY_ENABLED, enabled.toString())
    }

    fun toggleScreenContextAttachment() {
        uiSlice.update { it.copy(attachScreenContext = !it.attachScreenContext) }
    }

    fun sendPrompt(rawPrompt: String, attachScreenContextOverride: Boolean? = null) {
        val state = uiState.value
        val pendingAttachments = state.activeAttachments.filter { it.id in state.pendingAttachmentIds }
        val typedPrompt = rawPrompt.trim()
        val prompt = when {
            typedPrompt.isNotEmpty() -> typedPrompt
            pendingAttachments.isNotEmpty() -> {
                val hasImage = pendingAttachments.any {
                    val k = AttachmentKind.fromStorage(it.kind)
                    k == AttachmentKind.IMAGE_OCR || k == AttachmentKind.IMAGE_VISION
                }
                if (hasImage) "What is in this image?" else "What is in this file?"
            }
            else -> ""
        }
        if (prompt.isEmpty() || state.isGenerating || state.isSwitchingModel) return

        val activeModel = state.activeModel
        val routeOnlineNow = uiSlice.value.routeChatOnline && state.onlineConfig.isReadyForChat
        if (activeModel == null && !routeOnlineNow) {
            uiSlice.update {
                it.copy(
                    runtimeNotice = if (state.isNativeLlamaAvailable) {
                        "No model is ready yet. Open Models to download one, or switch on Online AI in Settings."
                    } else {
                        "This app build is missing its on-device AI engine. Install the ARM64 native APK build, or enable Online AI in Settings."
                    }
                )
            }
            return
        }

        val sentAttachmentIds = pendingAttachments.mapTo(HashSet()) { it.id }
        val userAttachmentNote = if (pendingAttachments.isNotEmpty()) {
            "Attached: " + pendingAttachments.joinToString(", ") { it.displayName }
        } else {
            ""
        }
        val shouldSearchWeb = state.useWebSearchForNextMessage && summaryPlanHintCheck(prompt).not()
        if (sentAttachmentIds.isNotEmpty() || state.useWebSearchForNextMessage || routeOnlineNow) {
            uiSlice.update {
                it.copy(
                    pendingAttachmentIds = it.pendingAttachmentIds - sentAttachmentIds,
                    useWebSearchForNextMessage = false,
                    isOnlineGenerating = if (routeOnlineNow) true else it.isOnlineGenerating,
                    pendingFallbackOffer = if (routeOnlineNow) null else it.pendingFallbackOffer,
                )
            }
        }

        val prevStopJob = stopJob
        val prevGenerationJob = generationJob
        lateinit var currentJob: Job
        currentJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            prevStopJob?.join()
            if (prevGenerationJob != null && prevGenerationJob !== currentJob) {
                prevGenerationJob.cancel()
                prevGenerationJob.join()
            }
            val convId = state.activeConversationId
                ?: memoryRepository.createConversation(
                    title = prompt.take(36),
                    modelId = activeModel?.id ?: "online-api",
                )
            // Read earlier turns before the new message is stored, omitting secret assignments and canned notices (plus their prompt) from model context.
            val rawMessages = memoryRepository.observeMessages(convId).first()
            val cleanedPairs = mutableListOf<Pair<String, String>>()
            for (msg in rawMessages) {
                if (msg.role == "USER" && com.example.memory.SensitiveDataGuard.isSecretAssignment(msg.content)) {
                    continue
                }
                if (msg.role == "ASSISTANT" && msg.modelName in CANNED_ASSISTANT_LABELS) {
                    if (cleanedPairs.lastOrNull()?.first == "USER") {
                        cleanedPairs.removeAt(cleanedPairs.lastIndex)
                    }
                    continue
                }
                cleanedPairs.add(msg.role to msg.content)
            }
            val history = ChatHistory.pairTurns(cleanedPairs)
            val unansweredUser = ChatHistory.unansweredUserStatements(cleanedPairs)
            uiSlice.update { it.copy(activeConversationId = convId) }
            streamingSlice.value = StreamingSlice(streamingResponse = "", streamingTps = 0f)

            memoryRepository.appendMessage(
                conversationId = convId,
                role = "USER",
                content = prompt,
                modelName = if (routeOnlineNow) state.onlineConfig.chatModel else activeModel?.displayName ?: "PALM",
                backendName = if (routeOnlineNow) {
                    com.example.online.OnlineApiLimits.BACKEND_ONLINE_CHAT
                } else {
                    activeModel?.compatibleBackend?.displayName ?: "Offline"
                },
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = prompt.split(" ").size,
                isSimulatedRuntime = false,
                sourceNote = userAttachmentNote,
            )

            val memoryEnabled = memoryRepository.preferencesMap.first()[MemoryRepository.PREF_MEMORY_ENABLED]
                ?.toBooleanStrictOrNull() ?: true

            // Extract facts ONLY from the USER's own message — never from screen text, files, web pages, or replies.
            val extraction = UserMemoryExtractor.extract(prompt)
            if (extraction.blockedExplicitSecret) {
                uiSlice.update {
                    it.copy(
                        runtimeNotice = "Not saved to memory: PALM never stores passwords, API keys, card numbers, or ID numbers."
                    )
                }
            }
            if (extraction.isPureSecretStatement) {
                memoryRepository.appendMessage(
                    conversationId = convId,
                    role = "ASSISTANT",
                    content = "I didn't save that to memory, and I won't repeat it back. PALM never stores passwords, API keys, card numbers, or government ID numbers.",
                    modelName = "PALM Privacy Guard",
                    backendName = activeModel?.compatibleBackend?.displayName ?: "Offline",
                    tokensPerSec = 0f,
                    ttftMs = 0,
                    tokenCount = 0,
                    isSimulatedRuntime = false,
                )
                if (generationJob === currentJob) {
                    generationJob = null
                    streamingSlice.value = StreamingSlice()
                }
                if (routeOnlineNow) {
                    uiSlice.update { it.copy(isOnlineGenerating = false) }
                }
                return@launch
            }
            if (memoryEnabled) {
                val savedTokens = mutableListOf<MemorySaveUndoToken>()
                for (candidate in extraction.candidates) {
                    val token = memoryRepository.upsertFactReplacingSameKey(
                        category = candidate.category,
                        keyLabel = candidate.keyLabel,
                        content = candidate.content,
                        sourceConversationId = convId,
                        isPinned = candidate.isPinned,
                        replaceAgeEntry = candidate.replacesAgeWhenBirthDateHasYear,
                    )
                    if (token != null) savedTokens.add(token)
                }
                if (savedTokens.isNotEmpty()) {
                    val labelSummary = savedTokens.joinToString(", ") { it.savedFact.keyLabel }
                    _memorySavedEvents.tryEmit(
                        MemorySavedNotice(
                            message = if (savedTokens.size == 1) "Memory saved: $labelSummary"
                            else "Memory saved (${savedTokens.size}): $labelSummary",
                            undoTokens = savedTokens,
                        )
                    )
                }
            }

            val memories = if (memoryEnabled) {
                memoryRepository.buildPromptMemoryContext(prompt)
            } else {
                emptyList()
            }
            // Route to user-configured OpenAI-compatible HTTPS API before local vision/clock/summary hooks.
            if (routeOnlineNow) {
                uiSlice.update { it.copy(isOnlineGenerating = true, pendingFallbackOffer = null) }
                try {
                    val promptGate = OnlineChatCoordinator.checkSendGate(
                        isBusy = false,
                        prompt = prompt,
                        attachedFileText = "",
                    )
                    if (promptGate is OnlineSendGate.Blocked) {
                        uiSlice.update { it.copy(runtimeNotice = promptGate.reason) }
                        if (generationJob === currentJob) {
                            generationJob = null
                            streamingSlice.value = StreamingSlice()
                        }
                        return@launch
                    }

                    val shouldSearchWeb = OnlineChatCoordinator.shouldSearchWebOnline(
                        prompt = prompt,
                        webSearchEnabled = state.webSearchEnabled,
                        useWebSearchForNextMessage = state.useWebSearchForNextMessage,
                        offlineOnly = state.offlineOnly,
                        isSummaryRequest = summaryPlanHintCheck(prompt),
                        providerSupportsWebSearch = state.providers.firstOrNull { it.id == state.activeProviderId }?.supportsWebSearch ?: true,
                    )
                    val webSearchContext = if (shouldSearchWeb) {
                        uiSlice.update { it.copy(isSearchingWeb = true) }
                        streamingSlice.value = StreamingSlice(streamingResponse = "Searching the web...", streamingTps = 0f)
                        try {
                            when (val outcome = webSearchClient.search(prompt)) {
                                is com.example.search.WebSearchOutcome.Success -> outcome.context
                                is com.example.search.WebSearchOutcome.Empty -> {
                                    uiSlice.update { it.copy(runtimeNotice = "No web results found for this question. Aborting online search query.") }
                                    if (generationJob === currentJob) {
                                        generationJob = null
                                        streamingSlice.value = StreamingSlice()
                                    }
                                    return@launch
                                }
                                is com.example.search.WebSearchOutcome.Blocked -> {
                                    uiSlice.update { it.copy(runtimeNotice = outcome.reason) }
                                    if (generationJob === currentJob) {
                                        generationJob = null
                                        streamingSlice.value = StreamingSlice()
                                    }
                                    return@launch
                                }
                                is com.example.search.WebSearchOutcome.Failed -> {
                                    uiSlice.update { it.copy(runtimeNotice = outcome.reason) }
                                    if (generationJob === currentJob) {
                                        generationJob = null
                                        streamingSlice.value = StreamingSlice()
                                    }
                                    return@launch
                                }
                            }
                        } finally {
                            uiSlice.update { it.copy(isSearchingWeb = false) }
                        }
                    } else {
                        null
                    }

                    val attachmentContext = if (pendingAttachments.isNotEmpty()) {
                        attachmentRepository.buildPromptContextForAttachments(convId, prompt, pendingAttachments.mapTo(HashSet()) { it.id })
                    } else {
                        null
                    }
                    val rawAttachedFileText = attachmentContext?.chunks?.joinToString("\n\n") { it.content }.orEmpty()
                    val fileGate = OnlineChatCoordinator.checkSendGate(
                        isBusy = false,
                        prompt = prompt,
                        attachedFileText = rawAttachedFileText,
                    )
                    if (fileGate is OnlineSendGate.Blocked) {
                        uiSlice.update { it.copy(runtimeNotice = fileGate.reason) }
                        if (generationJob === currentJob) {
                            generationJob = null
                            streamingSlice.value = StreamingSlice()
                        }
                        return@launch
                    }

                    val searchContextText = OnlineChatCoordinator.formatWebSearchContext(webSearchContext)
                    val attachedFileText = OnlineChatCoordinator.combineContextText(searchContextText, rawAttachedFileText)

                    streamingSlice.value = StreamingSlice(
                        streamingResponse = "",
                        streamingTps = 0f,
                    )
                    val resolvedSystemInstructions = com.example.domain.model.PersonaCatalog.resolveInstructions(
                        state.personaPreset,
                        state.customSystemInstructions,
                    )
                    val apiKey = apiKeyVault.loadApiKey(state.activeProviderId)
                        ?: apiKeyVault.loadApiKey().orEmpty()
                    val approvedMemLines = if (state.onlineConfig.includeMemoriesApproved && memoryEnabled) {
                        memories.map { "${it.keyLabel}: ${it.content}" }
                    } else {
                        emptyList()
                    }
                    val startMs = System.currentTimeMillis()
                    val streamedBuf = StringBuilder()
                    val onlineOutcome = onlineApiClient.sendChatCompletionStream(
                        config = state.onlineConfig,
                        apiKey = apiKey,
                        currentPrompt = prompt,
                        recentHistory = history.map { it.user to it.assistant },
                        approvedMemoryLines = approvedMemLines,
                        attachedFileText = rawAttachedFileText,
                        systemInstructions = resolvedSystemInstructions,
                        webSearchContextText = searchContextText,
                        onToken = { chunk ->
                            streamedBuf.append(chunk)
                            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000f
                            val approxTokens = (streamedBuf.length / 4f).coerceAtLeast(1f)
                            streamingSlice.value = StreamingSlice(
                                streamingResponse = streamedBuf.toString(),
                                streamingTps = approxTokens / elapsedSec,
                            )
                        },
                    )

                    when (onlineOutcome) {
                        is com.example.online.OnlineChatOutcome.Success -> {
                            val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000f
                            val estTps = if (onlineOutcome.totalTokens > 0) onlineOutcome.totalTokens / elapsedSec else 0f
                            val sentNote = OnlineChatCoordinator.formatSourceNote(
                                fallbackUsedNotice = null,
                                includedMemories = state.onlineConfig.includeMemoriesApproved && approvedMemLines.isNotEmpty(),
                                includedAttachedFile = rawAttachedFileText.isNotBlank(),
                                webSearchContext = webSearchContext,
                            )
                            memoryRepository.appendMessage(
                                conversationId = convId,
                                role = "ASSISTANT",
                                content = onlineOutcome.content,
                                modelName = onlineOutcome.modelUsed,
                                backendName = com.example.online.OnlineApiLimits.BACKEND_ONLINE_CHAT,
                                tokensPerSec = estTps,
                                ttftMs = (System.currentTimeMillis() - startMs).toInt(),
                                tokenCount = onlineOutcome.totalTokens,
                                isSimulatedRuntime = false,
                                sourceNote = sentNote,
                            )
                            if (generationJob === currentJob) {
                                generationJob = null
                                streamingSlice.value = StreamingSlice()
                            }
                            return@launch
                        }
                        is com.example.online.OnlineChatOutcome.FallbackToOffline,
                        is com.example.online.OnlineChatOutcome.Error -> {
                            val currentProv = state.providers.firstOrNull { it.id == state.activeProviderId }
                            val currentName = currentProv?.name ?: "Online provider"
                            val offer = OnlineChatCoordinator.buildFallbackOffer(
                                failedProviderId = state.activeProviderId,
                                failedProviderName = currentName,
                                outcome = onlineOutcome,
                                allProviders = state.providers,
                                alreadyTriedProviderIds = emptySet(),
                                loadedLocalModelId = activeModel?.id,
                                loadedLocalModelName = activeModel?.displayName,
                                originalPrompt = prompt,
                                conversationId = convId,
                                attachedFileText = attachedFileText,
                                sourceSummary = webSearchContext?.sourcesSummary.orEmpty(),
                                hadAttachedFile = rawAttachedFileText.isNotBlank(),
                                usedWebSearch = webSearchContext != null,
                            )
                            if (offer != null) {
                                uiSlice.update {
                                    it.copy(
                                        pendingFallbackOffer = offer,
                                        runtimeNotice = "$currentName failed. Choose whether to switch to ${offer.targetLabel}.",
                                    )
                                }
                            } else {
                                val reason = when (onlineOutcome) {
                                    is com.example.online.OnlineChatOutcome.Error -> onlineOutcome.reason
                                    is com.example.online.OnlineChatOutcome.FallbackToOffline -> onlineOutcome.userNotice
                                    is com.example.online.OnlineChatOutcome.Success -> ""
                                }
                                uiSlice.update {
                                    it.copy(
                                        runtimeNotice = "Online request failed ($reason). No other provider or local model is ready."
                                    )
                                }
                            }
                            if (generationJob === currentJob) {
                                generationJob = null
                                streamingSlice.value = StreamingSlice()
                            }
                            return@launch
                        }
                    }
                } finally {
                    uiSlice.update { it.copy(isOnlineGenerating = false) }
                }
            }

            if (activeModel == null) {
                uiSlice.update {
                    it.copy(runtimeNotice = "No offline model is loaded. Download or load one in Models.")
                }
                if (generationJob === currentJob) {
                    generationJob = null
                    streamingSlice.value = StreamingSlice()
                }
                return@launch
            }

            val shouldAttachScreen = attachScreenContextOverride ?: state.attachScreenContext
            val screenCtx = if (shouldAttachScreen && state.screenCapture.isExplicitVisibleSession) {
                state.screenCapture
            } else {
                null
            }

            val wantsWholeFileSummary = DocumentChunker.isWholeFileSummaryRequest(prompt)
            val summaryPlan = if (wantsWholeFileSummary) {
                attachmentRepository.buildWholeFileSummaryBatches(convId)
            } else {
                null
            }
            val attachmentContext = if (summaryPlan == null) {
                attachmentRepository.buildPromptContext(convId, prompt)
            } else {
                null
            }
            val liveVisionReady = runtimeManager.isVisionReady.value
            val visionImage = if (summaryPlan == null && liveVisionReady) {
                val latestImg = attachmentRepository.getAttachments(convId)
                    .lastOrNull {
                        val k = AttachmentKind.fromStorage(it.kind)
                        k == AttachmentKind.IMAGE_VISION || k == AttachmentKind.IMAGE_OCR
                    }
                if (latestImg != null) {
                    withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.example.attachments.VisionImageDecoder.decodeToRgb(
                            file = java.io.File(latestImg.localFilePath),
                            displayName = latestImg.displayName,
                        ).getOrNull()
                    }
                } else {
                    null
                }
            } else {
                null
            }

            val sentVisionOnlyImage = pendingAttachments.any {
                AttachmentKind.fromStorage(it.kind) == AttachmentKind.IMAGE_VISION
            }
            val sentTextDocument = pendingAttachments.any {
                val k = AttachmentKind.fromStorage(it.kind)
                k == AttachmentKind.TEXT || k == AttachmentKind.PDF || k == AttachmentKind.DOCX
            }
            val hasOcrChunks = attachmentContext?.chunks?.any {
                it.kind == AttachmentKind.IMAGE_OCR
            } == true
            val shouldExplainNoVision = visionImage == null &&
                summaryPlan == null &&
                (
                    sentVisionOnlyImage ||
                        (
                            !hasOcrChunks &&
                                !sentTextDocument &&
                                com.example.runtime.LlamaCppInferenceRuntime.isVisualImageQuestionWithoutImage(prompt)
                            )
                    )
            if (shouldExplainNoVision) {
                val explanation = "I can't see images with this model right now because no vision add-on (mmproj) is loaded.\n\n" +
                    "• To read text inside a photo or screenshot offline, tap + → Read text from image.\n" +
                    "• To describe photos visually, import a matching vision add-on (mmproj) in Models."
                memoryRepository.appendMessage(
                    conversationId = convId,
                    role = "ASSISTANT",
                    content = explanation,
                    modelName = "PALM Vision Notice",
                    backendName = activeModel.compatibleBackend.displayName,
                    tokensPerSec = 0f,
                    ttftMs = 0,
                    tokenCount = 0,
                    isSimulatedRuntime = false,
                )
                if (generationJob === currentJob) {
                    generationJob = null
                    streamingSlice.value = StreamingSlice()
                }
                return@launch
            }

            val directClockAnswer = if (summaryPlan == null && visionImage == null && pendingAttachments.isEmpty()) {
                com.example.search.LiveClockHelper.tryAnswerDateTime(prompt)
            } else {
                null
            }
            if (directClockAnswer != null) {
                memoryRepository.appendMessage(
                    conversationId = convId,
                    role = "ASSISTANT",
                    content = directClockAnswer.text,
                    modelName = "PALM Live Clock",
                    backendName = activeModel.compatibleBackend.displayName,
                    tokensPerSec = 0f,
                    ttftMs = 0,
                    tokenCount = 0,
                    isSimulatedRuntime = false,
                    sourceNote = directClockAnswer.sourceNote,
                )
                if (generationJob === currentJob) {
                    generationJob = null
                    streamingSlice.value = StreamingSlice()
                }
                return@launch
            }

            val webSearchContext = if (shouldSearchWeb && summaryPlan == null && !shouldExplainNoVision) {
                uiSlice.update { it.copy(isSearchingWeb = true) }
                streamingSlice.value = StreamingSlice(streamingResponse = "Searching the web...", streamingTps = 0f)
                try {
                    when (val outcome = webSearchClient.search(prompt)) {
                        is com.example.search.WebSearchOutcome.Success -> outcome.context
                        is com.example.search.WebSearchOutcome.Empty -> {
                            uiSlice.update {
                                it.copy(runtimeNotice = "No web results found for this question. Answering offline.")
                            }
                            null
                        }
                        is com.example.search.WebSearchOutcome.Blocked -> {
                            uiSlice.update { it.copy(runtimeNotice = outcome.reason) }
                            null
                        }
                        is com.example.search.WebSearchOutcome.Failed -> {
                            uiSlice.update { it.copy(runtimeNotice = outcome.reason) }
                            null
                        }
                    }
                } finally {
                    uiSlice.update { it.copy(isSearchingWeb = false) }
                    streamingSlice.value = StreamingSlice(streamingResponse = "", streamingTps = 0f)
                }
            } else {
                null
            }

            val fullText = StringBuilder()
            var lastTps = 0f
            var lastTtft = 0
            var totalTokens = 0
            var sourceNote = listOfNotNull(
                when {
                    visionImage != null -> "Used image (vision): ${visionImage.displayName}"
                    else -> null
                },
                attachmentContext?.sourcesSummary?.takeIf { it.isNotBlank() },
                webSearchContext?.sourcesSummary?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")

            var assistantSaved = false
            try {
                if (summaryPlan != null) {
                    val sectionNotes = mutableListOf<String>()
                    val allUsedSections = mutableListOf<String>()
                    var batchHitLimit = false

                    summaryPlan.batches.forEachIndexed { index, batch ->
                        val header = if (summaryPlan.batches.size > 1) {
                            "Summarizing section ${index + 1} of ${summaryPlan.batches.size}..."
                        } else {
                            "Summarizing ${summaryPlan.attachment.displayName}..."
                        }
                        streamingSlice.value = StreamingSlice(streamingResponse = header, streamingTps = lastTps)
                        batch.chunks.forEach { allUsedSections.add(it.sectionLabel) }

                        val sectionText = StringBuilder()
                        val sectionPrompt = if (summaryPlan.batches.size == 1) {
                            "Summarize the attached file clearly and concisely in plain English. Rely only on the excerpt."
                        } else {
                            "Summarize the key points in this section (part ${index + 1} of ${summaryPlan.batches.size}) in 2 to 4 short bullet points. Rely only on the excerpt."
                        }
                        runtimeManager.streamCompletion(
                            prompt = sectionPrompt,
                            injectedMemories = emptyList(),
                            screenContext = null,
                            history = emptyList(),
                            extraUserContext = emptyList(),
                            attachmentContext = batch,
                        ).collect { chunk ->
                            if (chunk.hitTokenLimit) batchHitLimit = true
                            if (chunk.textDelta.isNotEmpty()) {
                                sectionText.append(chunk.textDelta)
                            }
                            lastTps = chunk.tokensPerSecond
                            lastTtft = chunk.ttftMs
                            totalTokens += if (chunk.isFinished) chunk.totalTokens else 0
                            val preview = if (summaryPlan.batches.size == 1) {
                                sectionText.toString()
                            } else {
                                "$header\n\n$sectionText"
                            }
                            streamingSlice.value = StreamingSlice(
                                streamingResponse = preview,
                                streamingTps = chunk.tokensPerSecond,
                            )
                        }
                        val cleanSummary = sectionText.toString().trim()
                        if (cleanSummary.isNotEmpty()) {
                            sectionNotes.add(cleanSummary)
                        }
                    }

                    if (summaryPlan.batches.size == 1) {
                        fullText.append(sectionNotes.firstOrNull().orEmpty())
                    } else if (sectionNotes.isNotEmpty()) {
                        val combined = sectionNotes.mapIndexed { idx, note ->
                            "Section ${idx + 1}: $note"
                        }.joinToString("\n")
                        fullText.append(combined)
                        if (summaryPlan.isPartiallyRead) {
                            fullText.append("\n\nNote: This file was only partly read (${summaryPlan.batches.size} section groups summarized). Ask about specific parts to read more.")
                        }
                    }
                    if (summaryPlan.batches.size == 1 && summaryPlan.isPartiallyRead && fullText.isNotEmpty()) {
                        fullText.append("\n\nNote: This file was only partly read (${summaryPlan.attachment.statusNote})")
                    }
                    val sectionLabels = allUsedSections.distinct().take(6).joinToString(", ")
                    val ocrSuffix = if (AttachmentKind.fromStorage(summaryPlan.attachment.kind) == AttachmentKind.IMAGE_OCR) {
                        " (text read from image)"
                    } else {
                        ""
                    }
                    val partialSuffix = if (summaryPlan.isPartiallyRead) " · Partly read" else ""
                    sourceNote = "Used: ${summaryPlan.attachment.displayName}$ocrSuffix ($sectionLabels)$partialSuffix"
                    if (batchHitLimit) {
                        uiSlice.update {
                            it.copy(runtimeNotice = "Summary stopped at the length limit. Ask about a specific section for more.")
                        }
                    }
                } else {
                    runtimeManager.streamCompletion(
                        prompt = prompt,
                        injectedMemories = memories,
                        screenContext = screenCtx,
                        history = if (webSearchContext != null) emptyList() else history,
                        extraUserContext = if (webSearchContext != null) emptyList() else unansweredUser,
                        attachmentContext = attachmentContext,
                        visionImage = visionImage,
                        webSearchContext = webSearchContext,
                    ).collect { chunk ->
                        if (chunk.hitTokenLimit) {
                            uiSlice.update {
                                it.copy(runtimeNotice = "Reply stopped at the length limit. Send \"continue\" for more.")
                            }
                        }
                        if (chunk.textDelta.isNotEmpty()) {
                            fullText.append(chunk.textDelta)
                        }
                        lastTps = chunk.tokensPerSecond
                        lastTtft = chunk.ttftMs
                        totalTokens = chunk.totalTokens
                        streamingSlice.value = StreamingSlice(
                            streamingResponse = fullText.toString(),
                            streamingTps = chunk.tokensPerSecond,
                        )
                    }
                }

                if (fullText.isNotEmpty()) {
                    memoryRepository.appendMessage(
                        conversationId = convId,
                        role = "ASSISTANT",
                        content = fullText.toString(),
                        modelName = JarvisSampleCatalog.friendlyNameFor(activeModel),
                        backendName = activeModel.compatibleBackend.displayName,
                        tokensPerSec = lastTps,
                        ttftMs = lastTtft,
                        tokenCount = totalTokens,
                        isSimulatedRuntime = false,
                        sourceNote = sourceNote,
                    )
                    assistantSaved = true
                    uiSlice.update { slice ->
                        val point = InferenceMetricsSnapshot(
                            timestampLabel = "Now",
                            tokensPerSecond = lastTps,
                            ttftMs = lastTtft,
                            memoryMb = uiState.value.ramBudget.usedPhysicalMb,
                            isSimulated = false,
                        )
                        slice.copy(metricsTimeline = (slice.metricsTimeline.takeLast(5) + point))
                    }
                }
            } catch (ce: CancellationException) {
                val partial = fullText.toString()
                if (!assistantSaved && partial.isNotBlank()) {
                    withContext(NonCancellable) {
                        val exists = memoryRepository.conversations.first().any { it.id == convId }
                        if (exists) {
                            memoryRepository.appendMessage(
                                conversationId = convId,
                                role = "ASSISTANT",
                                content = partial,
                                modelName = JarvisSampleCatalog.friendlyNameFor(activeModel),
                                backendName = activeModel.compatibleBackend.displayName,
                                tokensPerSec = lastTps,
                                ttftMs = lastTtft,
                                tokenCount = totalTokens,
                                isSimulatedRuntime = false,
                            )
                            assistantSaved = true
                        }
                    }
                }
                throw ce
            } catch (t: Throwable) {
                if (generationJob === currentJob) {
                    val friendly = if (t.message?.contains("n_ctx", ignoreCase = true) == true) {
                        "This message is too long for the current chat size. Start a new chat or shorten your message."
                    } else {
                        "Could not generate a reply: ${t.message ?: "unknown error"}. Try again or switch to a smaller model."
                    }
                    uiSlice.update { it.copy(runtimeNotice = friendly) }
                }
            } finally {
                if (generationJob === currentJob) {
                    generationJob = null
                    streamingSlice.value = StreamingSlice()
                }
            }
        }
        generationJob = currentJob
        runtimeManager.registerGenerationJob(currentJob)
        currentJob.start()
    }

    fun stopGeneration() {
        val jobToStop = generationJob
        val prevStop = stopJob
        stopJob = viewModelScope.launch {
            prevStop?.join()
            runtimeManager.cancelGeneration(expectedJob = jobToStop)
            jobToStop?.cancel()
            jobToStop?.join()
            if (generationJob === jobToStop) {
                generationJob = null
                streamingSlice.value = StreamingSlice()
                uiSlice.update { it.copy(isOnlineGenerating = false, isSearchingWeb = false) }
            }
        }
    }

    fun setBackendFilter(backend: RuntimeBackend?) {
        uiSlice.update { it.copy(selectedBackendFilter = backend) }
    }

    fun dismissRuntimeNotice() {
        uiSlice.update { it.copy(runtimeNotice = null) }
    }

    fun startOneTapModelDownload(
        modelId: String,
        allowThisDownloadOffline: Boolean = false,
        autoLoadAndOpenChat: Boolean = true,
    ) {
        val target = uiState.value.models.firstOrNull { it.id == modelId } ?: return
        startVerifiedModelDownload(
            modelId = target.id,
            url = target.downloadUrl,
            expectedSha256 = target.expectedSha256,
            expectedBytes = target.expectedBytes,
            allowThisDownloadOffline = allowThisDownloadOffline,
            autoLoadAndOpenChat = autoLoadAndOpenChat,
        )
    }

    fun startVerifiedModelDownload(
        modelId: String,
        url: String,
        expectedSha256: String,
        expectedBytes: Long,
        allowThisDownloadOffline: Boolean = false,
        autoLoadAndOpenChat: Boolean = false,
    ) {
        viewModelScope.launch {
            val effectiveOfflineOnly = if (allowThisDownloadOffline) false else uiState.value.offlineOnly
            if (autoLoadAndOpenChat) {
                pendingAutoLoadModelId.value = modelId
            }
            when (
                val preflight = modelStorageRepository.configureVerifiedSourceAndStartDownload(
                    modelId = modelId,
                    downloadUrl = url,
                    expectedSha256 = expectedSha256,
                    expectedBytes = expectedBytes,
                    offlineOnly = effectiveOfflineOnly,
                )
            ) {
                DownloadPreflightResult.Ready -> {
                    uiSlice.update { it.copy(runtimeNotice = "Download started. You can keep using PALM while it finishes.") }
                }
                is DownloadPreflightResult.BlockedOfflineMode -> {
                    if (autoLoadAndOpenChat) pendingAutoLoadModelId.value = null
                    uiSlice.update { it.copy(runtimeNotice = preflight.reason) }
                }
                is DownloadPreflightResult.InsufficientStorage -> {
                    if (autoLoadAndOpenChat) pendingAutoLoadModelId.value = null
                    val reqGb = preflight.requiredBytes / (1024f * 1024f * 1024f)
                    val availGb = preflight.availableBytes / (1024f * 1024f * 1024f)
                    uiSlice.update {
                        it.copy(
                            runtimeNotice = "Not enough free storage: need ${"%.1f".format(reqGb)} GB (with safety space), only ${"%.1f".format(availGb)} GB free. Free up space and try again."
                        )
                    }
                }
                is DownloadPreflightResult.InvalidMetadata -> {
                    if (autoLoadAndOpenChat) pendingAutoLoadModelId.value = null
                    uiSlice.update { it.copy(runtimeNotice = preflight.reason) }
                }
                is DownloadPreflightResult.ServiceStartFailed -> {
                    if (autoLoadAndOpenChat) pendingAutoLoadModelId.value = null
                    uiSlice.update { it.copy(runtimeNotice = preflight.reason) }
                }
            }
        }
    }

    fun startCustomGgufDownload(
        displayName: String,
        quantization: QuantizationLevel,
        estimatedRamGb: Float,
        downloadUrl: String,
        expectedSha256: String,
        expectedBytes: Long,
    ) {
        viewModelScope.launch {
            when (
                val preflight = modelStorageRepository.registerCustomDownloadAndStart(
                    displayName = displayName,
                    quantization = quantization,
                    estimatedRamGb = estimatedRamGb,
                    contextWindow = uiState.value.contextWindow,
                    downloadUrl = downloadUrl,
                    expectedSha256 = expectedSha256,
                    expectedBytes = expectedBytes,
                    offlineOnly = uiState.value.offlineOnly,
                )
            ) {
                DownloadPreflightResult.Ready -> {
                    uiSlice.update { it.copy(runtimeNotice = "Started custom model download.") }
                }
                is DownloadPreflightResult.BlockedOfflineMode -> {
                    uiSlice.update { it.copy(runtimeNotice = preflight.reason) }
                }
                is DownloadPreflightResult.InsufficientStorage -> {
                    uiSlice.update { it.copy(runtimeNotice = "Not enough free storage for this model. Free up space and try again.") }
                }
                is DownloadPreflightResult.InvalidMetadata -> {
                    uiSlice.update { it.copy(runtimeNotice = preflight.reason) }
                }
                is DownloadPreflightResult.ServiceStartFailed -> {
                    uiSlice.update { it.copy(runtimeNotice = preflight.reason) }
                }
            }
        }
    }

    fun cancelDownload(modelId: String) {
        if (pendingAutoLoadModelId.value == modelId) {
            pendingAutoLoadModelId.value = null
        }
        val sent = modelStorageRepository.requestCancelDownload(modelId)
        if (!sent) {
            viewModelScope.launch {
                modelStorageRepository.markCancelled(modelId)
            }
        }
    }

    fun importLocalGguf(uri: Uri) {
        viewModelScope.launch {
            val result = modelStorageRepository.importLocalGgufFile(uri)
            result.fold(
                onSuccess = { imported ->
                    uiSlice.update {
                        it.copy(
                            runtimeNotice = "Imported ${imported.displayName} into app-private storage.",
                        )
                    }
                },
                onFailure = { err ->
                    uiSlice.update { it.copy(runtimeNotice = "Import failed: ${err.message ?: "check that the file is valid and try again."}") }
                },
            )
        }
    }

    fun deleteInstalledModel(modelId: String) {
        viewModelScope.launch {
            if (uiState.value.activeModel?.id == modelId) {
                runtimeManager.unloadActiveModel("Removed active model from memory.")
            }
            val lastLoaded = memoryRepository.preferencesMap.first()[MemoryRepository.PREF_LAST_LOADED_MODEL_ID]
            if (lastLoaded == modelId) {
                memoryRepository.setPreference(MemoryRepository.PREF_LAST_LOADED_MODEL_ID, "")
            }
            modelStorageRepository.deleteInstalledModelFiles(modelId)
            uiSlice.update { it.copy(runtimeNotice = "Deleted model files from this phone.") }
        }
    }

    private suspend fun maybeAutoReloadLastModel() {
        if (!attemptedStartupAutoReload.compareAndSet(false, true)) return
        if (runtimeManager.activeModel.value != null) return
        if (!runtimeManager.isNativeLlamaAvailable()) return
        if (pendingAutoLoadModelId.value != null) return

        val prefs = memoryRepository.preferencesMap.first()
        val lastLoadedId = prefs[MemoryRepository.PREF_LAST_LOADED_MODEL_ID]
        val models = modelStorageRepository.models.first()
        val target = resolveLastLoadedModelForReload(lastLoadedId, models) ?: return
        val friendlyName = JarvisSampleCatalog.friendlyNameFor(target)
        val config = InferenceConfig(
            contextWindow = prefs[MemoryRepository.PREF_CONTEXT_WINDOW]?.toIntOrNull() ?: 4096,
            kvCacheQuant = prefs[MemoryRepository.PREF_KV_QUANT] ?: "Q8_0",
            maxModelRamMb = prefs[MemoryRepository.PREF_MAX_MODEL_RAM_MB]?.toIntOrNull() ?: 3800,
        )
        val result = runtimeManager.loadModel(model = target, config = config)
        when (result) {
            is ModelLoadResult.Loaded -> {
                val visionNote = tryAttachConfiguredVisionProjector()
                val baseMsg = "Reloaded $friendlyName."
                uiSlice.update { it.copy(runtimeNotice = visionNote?.let { n -> "$baseMsg $n" } ?: baseMsg) }
            }
            is ModelLoadResult.InsufficientRam -> {
                uiSlice.update {
                    it.copy(
                        runtimeNotice = "Could not reload $friendlyName: needs about ${"%.1f".format(result.requiredMb / 1024f)} GB of memory, but only ${"%.1f".format(result.availableMb / 1024f)} GB is free (limit ${"%.1f".format(result.limitMb / 1024f)} GB). Close other apps or pick a smaller model."
                    )
                }
            }
            is ModelLoadResult.LoadError -> {
                uiSlice.update { it.copy(runtimeNotice = "Could not reload $friendlyName. ${result.reason}") }
            }
            is ModelLoadResult.NotInstalled,
            is ModelLoadResult.IncompatibleRuntime,
            is ModelLoadResult.NativeUnavailable -> Unit
        }
    }

    fun loadModel(modelId: String, openChatOnSuccess: Boolean = false) {
        viewModelScope.launch {
            val target = uiState.value.models.firstOrNull { it.id == modelId } ?: return@launch
            val friendlyName = JarvisSampleCatalog.friendlyNameFor(target)
            val state = uiState.value
            val result = runtimeManager.loadModel(
                model = target,
                config = InferenceConfig(
                    contextWindow = state.contextWindow,
                    kvCacheQuant = state.kvQuant,
                    maxModelRamMb = state.maxModelRamMb,
                ),
            )
            val msg = when (result) {
                is ModelLoadResult.Loaded -> {
                    memoryRepository.setPreference(MemoryRepository.PREF_LAST_LOADED_MODEL_ID, target.id)
                    val visionNote = tryAttachConfiguredVisionProjector()
                    if (openChatOnSuccess) {
                        _openChatEvents.tryEmit(Unit)
                    }
                    visionNote?.let { "$friendlyName is ready to chat. $it" } ?: "$friendlyName is ready to chat."
                }
                is ModelLoadResult.IncompatibleRuntime -> result.reason
                is ModelLoadResult.NotInstalled -> result.reason
                is ModelLoadResult.InsufficientRam ->
                    "$friendlyName needs about ${"%.1f".format(result.requiredMb / 1024f)} GB of memory, but only ${"%.1f".format(result.availableMb / 1024f)} GB is free (limit ${"%.1f".format(result.limitMb / 1024f)} GB). Close other apps or pick a smaller model."
                is ModelLoadResult.NativeUnavailable ->
                    "This app build is missing its on-device AI engine. Install the ARM64 native APK build."
                is ModelLoadResult.LoadError ->
                    "Could not load $friendlyName. ${result.reason}"
            }
            uiSlice.update { it.copy(runtimeNotice = msg) }
        }
    }

    fun switchModel(modelId: String) {
        if (uiSlice.value.isSwitchingModel) return
        val state = uiState.value
        val target = state.models.firstOrNull { it.id == modelId } ?: return
        if (state.activeModel?.id == target.id) return
        val targetName = JarvisSampleCatalog.friendlyNameFor(target)

        viewModelScope.launch {
            uiSlice.update {
                it.copy(isSwitchingModel = true, switchingToModelName = targetName)
            }
            try {
                val switchResult = runtimeManager.switchModel(
                    model = target,
                    config = InferenceConfig(
                        contextWindow = state.contextWindow,
                        kvCacheQuant = state.kvQuant,
                        maxModelRamMb = state.maxModelRamMb,
                    ),
                )
                val prevName = switchResult.previousModel?.let { JarvisSampleCatalog.friendlyNameFor(it) }
                val failureReason = when (val r = switchResult.result) {
                    is ModelLoadResult.Loaded -> null
                    is ModelLoadResult.InsufficientRam ->
                        "needs about ${"%.1f".format(r.requiredMb / 1024f)} GB of memory, but only ${"%.1f".format(r.availableMb / 1024f)} GB is free (limit ${"%.1f".format(r.limitMb / 1024f)} GB)."
                    is ModelLoadResult.NativeUnavailable ->
                        "this app build is missing its on-device AI engine."
                    is ModelLoadResult.NotInstalled -> r.reason
                    is ModelLoadResult.IncompatibleRuntime -> r.reason
                    is ModelLoadResult.LoadError -> r.reason
                }
                val notice = when {
                    failureReason == null -> {
                        memoryRepository.setPreference(MemoryRepository.PREF_LAST_LOADED_MODEL_ID, target.id)
                        val visionNote = tryAttachConfiguredVisionProjector()
                        val base = if (prevName != null) "Switched to $targetName. Your chat continues with earlier messages."
                        else "$targetName is ready to chat."
                        visionNote?.let { "$base $it" } ?: base
                    }
                    prevName != null && switchResult.restoredPrevious ->
                        "Could not switch to $targetName: $failureReason Kept $prevName loaded."
                    prevName != null ->
                        "Could not switch to $targetName: $failureReason Could not reload $prevName either (${switchResult.restoreError ?: "unknown error"}). Close other apps and try again."
                    else ->
                        "Could not load $targetName: $failureReason"
                }
                uiSlice.update { it.copy(runtimeNotice = notice) }
            } finally {
                streamingSlice.value = StreamingSlice()
                uiSlice.update {
                    it.copy(isSwitchingModel = false, switchingToModelName = null)
                }
            }
        }
    }

    fun unloadActiveModel() {
        viewModelScope.launch {
            runtimeManager.unloadActiveModel("Model unloaded from RAM.")
        }
    }

    fun updateMemorySearch(query: String) {
        uiSlice.update { it.copy(memorySearchQuery = query) }
    }

    fun setMemoryCategoryFilter(category: String) {
        uiSlice.update { it.copy(memoryCategoryFilter = category) }
    }

    fun addMemoryFact(category: String, keyLabel: String, content: String, isPinned: Boolean = false) {
        if (keyLabel.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            val token = memoryRepository.upsertFactReplacingSameKey(
                category = category,
                keyLabel = keyLabel,
                content = content,
                isPinned = isPinned,
            )
            if (token != null) {
                _memorySavedEvents.tryEmit(
                    MemorySavedNotice(
                        message = "Memory saved: ${token.savedFact.keyLabel}",
                        undoTokens = listOf(token),
                    )
                )
            }
        }
    }

    fun updateMemoryFact(
        id: String,
        category: String,
        keyLabel: String,
        content: String,
        isPinned: Boolean,
    ) {
        if (keyLabel.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            memoryRepository.updateMemoryFact(id, category, keyLabel, content, isPinned)
        }
    }

    fun undoMemorySave(tokens: List<MemorySaveUndoToken>) {
        if (tokens.isEmpty()) return
        viewModelScope.launch {
            tokens.asReversed().forEach { token ->
                memoryRepository.undoMemorySave(token)
            }
            uiSlice.update { it.copy(runtimeNotice = "Memory change undone.") }
        }
    }

    fun exportMemoriesJson(): String =
        MemoryRepository.exportMemoriesAsJson(uiState.value.allMemoryFacts)

    fun toggleMemoryPin(id: String, currentPinned: Boolean) {
        viewModelScope.launch {
            memoryRepository.toggleMemoryPin(id, currentPinned)
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            memoryRepository.deleteMemory(id)
        }
    }

    fun attachDocument(uri: Uri) {
        if (uiSlice.value.isProcessingAttachment) return
        viewModelScope.launch {
            uiSlice.update { it.copy(isProcessingAttachment = true) }
            try {
                val convId = ensureActiveConversationId()
                attachmentRepository.attachDocument(convId, uri).fold(
                    onSuccess = { att ->
                        val partialPrefix = if (att.isPartiallyRead) "Partly read: " else "Attached "
                        uiSlice.update {
                            it.copy(
                                pendingAttachmentIds = it.pendingAttachmentIds + att.id,
                                runtimeNotice = "$partialPrefix${att.displayName}. Tap Send to share it with the chat.",
                            )
                        }
                    },
                    onFailure = { err ->
                        uiSlice.update {
                            it.copy(runtimeNotice = err.message ?: "Could not read this file.")
                        }
                    },
                )
            } finally {
                uiSlice.update { it.copy(isProcessingAttachment = false) }
            }
        }
    }

    fun attachImageForOcr(uri: Uri) {
        if (uiSlice.value.isProcessingAttachment) return
        viewModelScope.launch {
            uiSlice.update { it.copy(isProcessingAttachment = true) }
            try {
                val convId = ensureActiveConversationId()
                val visionReady = runtimeManager.isVisionReady.value
                attachmentRepository.attachImageForOcr(
                    conversationId = convId,
                    uri = uri,
                    allowVisionWithoutText = visionReady,
                ).fold(
                    onSuccess = { att ->
                        val label = if (visionReady) {
                            "Attached ${att.displayName} (ready for visual chat). Tap Send."
                        } else {
                            "Attached ${att.displayName} (${att.statusNote}). Tap Send."
                        }
                        uiSlice.update {
                            it.copy(
                                pendingAttachmentIds = it.pendingAttachmentIds + att.id,
                                runtimeNotice = label,
                            )
                        }
                    },
                    onFailure = { err ->
                        uiSlice.update {
                            it.copy(runtimeNotice = err.message ?: "Could not read text from this image.")
                        }
                    },
                )
            } finally {
                uiSlice.update { it.copy(isProcessingAttachment = false) }
            }
        }
    }

    fun importVisionProjector(uri: Uri) {
        viewModelScope.launch {
            val previousPath = memoryRepository.preferencesMap.first()[MemoryRepository.PREF_VISION_MMPROJ_PATH]
            modelStorageRepository.importMmprojFromUri(uri).fold(
                onSuccess = { imported ->
                    if (!previousPath.isNullOrBlank() && previousPath != imported.filePath) {
                        modelStorageRepository.deleteMmprojFile(previousPath)
                    }
                    memoryRepository.setPreference(MemoryRepository.PREF_VISION_MMPROJ_PATH, imported.filePath)
                    memoryRepository.setPreference(MemoryRepository.PREF_VISION_MMPROJ_NAME, imported.displayName)
                    val notice = if (runtimeManager.activeModel.value != null) {
                        runtimeManager.loadVisionProjector(imported.filePath).fold(
                            onSuccess = { "Vision add-on (${imported.displayName}) is active." },
                            onFailure = { err ->
                                "Saved ${imported.displayName}, but it doesn't match the active model: ${err.message}"
                            },
                        )
                    } else {
                        "Saved vision add-on (${imported.displayName}). Load its matching model to enable visual chat."
                    }
                    uiSlice.update { it.copy(runtimeNotice = notice) }
                },
                onFailure = { err ->
                    uiSlice.update {
                        it.copy(runtimeNotice = err.message ?: "Could not import vision add-on file.")
                    }
                },
            )
        }
    }

    fun removeVisionProjector() {
        viewModelScope.launch {
            val path = memoryRepository.preferencesMap.first()[MemoryRepository.PREF_VISION_MMPROJ_PATH]
            runtimeManager.unloadVisionProjector()
            modelStorageRepository.deleteMmprojFile(path)
            memoryRepository.setPreference(MemoryRepository.PREF_VISION_MMPROJ_PATH, "")
            memoryRepository.setPreference(MemoryRepository.PREF_VISION_MMPROJ_NAME, "")
            uiSlice.update { it.copy(runtimeNotice = "Removed vision add-on. Images will use offline OCR only.") }
        }
    }

    private suspend fun tryAttachConfiguredVisionProjector(): String? {
        val prefs = memoryRepository.preferencesMap.first()
        val path = prefs[MemoryRepository.PREF_VISION_MMPROJ_PATH]?.takeIf { it.isNotBlank() } ?: return null
        val name = prefs[MemoryRepository.PREF_VISION_MMPROJ_NAME]?.takeIf { it.isNotBlank() } ?: "vision add-on"
        if (!java.io.File(path).exists()) {
            memoryRepository.setPreference(MemoryRepository.PREF_VISION_MMPROJ_PATH, "")
            memoryRepository.setPreference(MemoryRepository.PREF_VISION_MMPROJ_NAME, "")
            return null
        }
        return runtimeManager.loadVisionProjector(path).fold(
            onSuccess = { "Vision enabled ($name)." },
            onFailure = { "Vision add-on ($name) does not match this model; using text & OCR only." },
        )
    }

    fun removeAttachment(attachmentId: String) {
        viewModelScope.launch {
            uiSlice.update { it.copy(pendingAttachmentIds = it.pendingAttachmentIds - attachmentId) }
            val removed = attachmentRepository.removeAttachment(attachmentId)
            if (removed) {
                uiSlice.update { it.copy(runtimeNotice = "Attachment removed from this chat.") }
            }
        }
    }

    private suspend fun ensureActiveConversationId(): String {
        val current = uiSlice.value.activeConversationId
            ?: uiState.value.conversations.firstOrNull()?.id
        if (current != null) {
            uiSlice.update { it.copy(activeConversationId = current) }
            return current
        }
        val activeModelId = uiState.value.activeModel?.id ?: "none"
        val nextNumber = uiState.value.conversations.size + 1
        val created = memoryRepository.createConversation(
            title = "Local Session #$nextNumber",
            modelId = activeModelId,
        )
        uiSlice.update { it.copy(activeConversationId = created) }
        return created
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            attachmentRepository.deleteFilesForConversation(id)
            memoryRepository.deleteConversation(id)
            if (uiSlice.value.activeConversationId == id) {
                uiSlice.update { it.copy(activeConversationId = null) }
            }
        }
    }

    fun clearAllLocalMemory() {
        viewModelScope.launch {
            attachmentRepository.deleteAllAttachmentFiles()
            memoryRepository.clearAllUserMemory()
            uiSlice.update {
                it.copy(
                    activeConversationId = null,
                    pendingAttachmentIds = emptySet(),
                    runtimeNotice = "Wiped conversations, attachments, memory facts, and logs.",
                )
            }
        }
    }

    fun createMediaProjectionIntent(): Intent = screenController.createConsentIntent()

    fun onMediaProjectionResult(resultCode: Int, data: Intent?) {
        if (data != null && resultCode == android.app.Activity.RESULT_OK) {
            screenController.startSingleFrameCapture(resultCode, data)
            uiSlice.update { it.copy(runtimeNotice = "Capturing single frame via MediaProjection...") }
        } else {
            uiSlice.update { it.copy(runtimeNotice = "MediaProjection screen capture cancelled by user.") }
        }
    }

    fun stopScreenCapture() {
        screenController.stopActiveCapture()
        uiSlice.update { it.copy(runtimeNotice = "Screen capture session stopped.") }
    }

    fun clearScreenCapture() {
        screenController.clearCapture()
    }

    fun approvePendingAction(action: AgentActionLog) {
        viewModelScope.launch {
            val resolution = agentController.resolveApproval(action)
            memoryRepository.updateAgentAuditStatus(
                id = action.id,
                status = resolution.status,
                durationMs = null,
            )
            uiSlice.update { it.copy(runtimeNotice = resolution.notice) }
        }
    }

    fun denyPendingAction(actionId: String) {
        viewModelScope.launch {
            memoryRepository.updateAgentAuditStatus(actionId, AgentStepStatus.DENIED, null)
        }
    }

    fun startVoiceListening() {
        voiceController.startListening()
    }

    fun stopVoiceListening() {
        voiceController.stopListening()
    }

    fun speakLastAssistantMessage() {
        val state = uiState.value
        val lastReply = state.activeMessages.lastOrNull { it.role == "ASSISTANT" }?.content
            ?: state.voiceState.lastTranscript
        if (lastReply.isBlank()) return

        val ttsCfg = state.onlineTtsConfig
        if (ttsCfg.isReady && !state.offlineOnly) {
            val ttsKey = apiKeyVault.loadApiKey(com.example.online.ApiKeyVault.TTS_SLOT)
            if (!ttsKey.isNullOrBlank()) {
                viewModelScope.launch {
                    when (val outcome = onlineApiClient.synthesizeSpeech(ttsCfg, ttsKey, lastReply, state.speechSpeedPercent)) {
                        is com.example.online.OnlineTtsOutcome.Success -> {
                            val ext = when {
                                outcome.mimeType.contains("wav") -> "wav"
                                outcome.mimeType.contains("ogg") -> "ogg"
                                outcome.mimeType.contains("opus") -> "opus"
                                else -> "mp3"
                            }
                            onlineTtsPlayer.playBytes(
                                audioBytes = outcome.audioBytes,
                                extension = ext,
                                onError = { err ->
                                    uiSlice.update { it.copy(runtimeNotice = "$err Falling back to local voice.") }
                                    speakWithLocalVoice(state, lastReply)
                                },
                            )
                        }
                        is com.example.online.OnlineTtsOutcome.Error -> {
                            uiSlice.update { it.copy(runtimeNotice = "${outcome.reason} Falling back to local voice.") }
                            speakWithLocalVoice(state, lastReply)
                        }
                    }
                }
                return
            }
        }

        speakWithLocalVoice(state, lastReply)
    }

    private fun speakWithLocalVoice(state: JarvisUiState, text: String) {
        val selectedId = state.selectedTtsVoiceId
        if (selectedId == com.example.voice.PiperVoiceCatalog.VOICE_ID_SYSTEM_TTS) {
            voiceController.setSpeechRatePercent(state.speechSpeedPercent)
            voiceController.speakOffline(text)
            return
        }

        viewModelScope.launch {
            val result = piperVoiceManager.speakWithRamCheckAndRelease(
                voiceId = selectedId,
                text = text,
                activeModelRamMb = state.ramBudget.modelLoadedMb + state.ramBudget.kvCacheMb,
                availablePhysicalRamMb = state.ramBudget.availablePhysicalMb,
                maxModelRamMb = state.maxModelRamMb,
                speedPercent = state.speechSpeedPercent,
            )
            when (result) {
                is com.example.voice.PiperSpeakResult.Spoken -> {
                    uiSlice.update {
                        it.copy(runtimeNotice = "Spoke with Piper voice (peak ~${result.measuredPeakRamMb} MB RAM, released).")
                    }
                }
                is com.example.voice.PiperSpeakResult.FallbackToSystemTts -> {
                    uiSlice.update { it.copy(runtimeNotice = result.reason) }
                    voiceController.setSpeechRatePercent(state.speechSpeedPercent)
                    voiceController.speakOffline(text)
                }
            }
        }
    }

    fun selectTtsVoice(voiceId: String) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_SELECTED_TTS_VOICE, voiceId)
    }

    fun downloadPiperVoice(
        voiceId: String,
        expectedSha256: String,
        allowThisDownloadOffline: Boolean,
    ) = viewModelScope.launch {
        val res = piperVoiceManager.downloadVoice(
            voiceId = voiceId,
            expectedSha256Input = expectedSha256,
            offlineOnly = uiState.value.offlineOnly,
            allowThisDownloadOffline = allowThisDownloadOffline,
        )
        res.fold(
            onSuccess = { spec ->
                val mb = spec.measuredSizeBytes / (1024f * 1024f)
                uiSlice.update {
                    it.copy(runtimeNotice = "Verified & saved ${spec.displayName} (${"%.1f".format(mb)} MB).")
                }
            },
            onFailure = { err ->
                uiSlice.update {
                    it.copy(runtimeNotice = err.message ?: "Could not download Piper voice.")
                }
            },
        )
    }

    fun deletePiperVoice(voiceId: String) = viewModelScope.launch {
        piperVoiceManager.deleteVoice(voiceId)
        if (uiState.value.selectedTtsVoiceId == voiceId) {
            memoryRepository.setPreference(
                MemoryRepository.PREF_SELECTED_TTS_VOICE,
                com.example.voice.PiperVoiceCatalog.VOICE_ID_SYSTEM_TTS,
            )
        }
        uiSlice.update { it.copy(runtimeNotice = "Deleted Piper voice pack from this phone.") }
    }

    fun stopSpeaking() {
        onlineTtsPlayer.stop()
        voiceController.stopSpeaking()
    }

    override fun onCleared() {
        onlineTtsPlayer.stop()
        super.onCleared()
    }

    fun notifyWakeWordUnsupported() {
        uiSlice.update { it.copy(runtimeNotice = voiceController.toggleWakeWordNote()) }
    }

    fun setOfflineOnly(enabled: Boolean) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_OFFLINE_ONLY, enabled.toString())
        if (enabled) {
            uiSlice.update { it.copy(useWebSearchForNextMessage = false) }
            runCatching { modelStorageRepository.cancelAllActiveDownloads() }
        }
    }

    fun setWebSearchEnabled(enabled: Boolean) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_WEB_SEARCH_ENABLED, enabled.toString())
        if (!enabled) {
            uiSlice.update { it.copy(useWebSearchForNextMessage = false) }
        }
    }

    fun setUseWebSearchForNextMessage(enabled: Boolean) {
        uiSlice.update { it.copy(useWebSearchForNextMessage = enabled) }
    }

    // ---- Step 2: Online AI (OpenAI-compatible HTTPS API) ----

    fun setOnlineAiEnabled(enabled: Boolean) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_AI_ENABLED, enabled.toString())
        if (!enabled) {
            uiSlice.update { it.copy(routeChatOnline = false, onlineTestStatus = null) }
        }
    }

    fun saveOnlineApiSettings(
        baseUrl: String,
        chatModel: String,
        imageModel: String,
        newApiKey: String,
        includeMemoriesApproved: Boolean,
    ) = viewModelScope.launch {
        val urlCheck = com.example.online.OnlineUrlValidator.validateHttpsBaseUrl(baseUrl)
        if (urlCheck !is com.example.online.BaseUrlValidationResult.Valid) {
            val reason = (urlCheck as com.example.online.BaseUrlValidationResult.Invalid).reason
            uiSlice.update { it.copy(runtimeNotice = reason, onlineTestStatus = reason) }
            return@launch
        }
        val cleanChatModel = chatModel.trim().ifBlank { com.example.online.OnlineApiLimits.DEFAULT_CHAT_MODEL }
        val cleanImageModel = imageModel.trim()
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_BASE_URL, urlCheck.normalizedUrl)
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_CHAT_MODEL, cleanChatModel)
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_IMAGE_MODEL, cleanImageModel)
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_INCLUDE_MEMORIES, includeMemoriesApproved.toString())

        val keyMessage = if (newApiKey.isNotBlank()) {
            val saved = runCatching { apiKeyVault.saveApiKey(newApiKey) }.getOrDefault(false)
            apiKeyTick.update { it + 1 }
            if (saved) "API key encrypted with Android Keystore." else "Could not store API key securely."
        } else {
            if (apiKeyVault.hasApiKey()) "Settings saved (existing encrypted key kept)."
            else "Settings saved. Add an API key to enable online chat."
        }
        uiSlice.update { it.copy(runtimeNotice = keyMessage, onlineTestStatus = keyMessage) }
    }

    fun deleteOnlineApiKey() = viewModelScope.launch {
        apiKeyVault.deleteApiKey()
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_CONSENT_ACK, "false")
        apiKeyTick.update { it + 1 }
        uiSlice.update {
            it.copy(
                routeChatOnline = false,
                onlineTestStatus = "Encrypted API key deleted from this phone.",
                runtimeNotice = "Encrypted API key deleted from this phone.",
            )
        }
    }

    fun testOnlineConnection(baseUrlOverride: String? = null, apiKeyOverride: String? = null) {
        if (uiSlice.value.isTestingOnlineConnection) return
        viewModelScope.launch {
            uiSlice.update { it.copy(isTestingOnlineConnection = true, onlineTestStatus = "Testing HTTPS connection...") }
            val cfg = uiState.value.onlineConfig
            val targetUrl = baseUrlOverride?.takeIf { it.isNotBlank() } ?: cfg.baseUrl
            val targetKey = apiKeyOverride?.takeIf { it.isNotBlank() } ?: apiKeyVault.loadApiKey().orEmpty()
            val status = when (val res = onlineApiClient.testConnection(targetUrl, targetKey)) {
                is com.example.online.OnlineTestResult.Success ->
                    "Connected to ${res.host} (${res.modelCount} model${if (res.modelCount == 1) "" else "s"} listed)."
                is com.example.online.OnlineTestResult.Error -> res.reason
            }
            uiSlice.update {
                it.copy(
                    isTestingOnlineConnection = false,
                    onlineTestStatus = status,
                    runtimeNotice = status,
                )
            }
        }
    }

    fun setRouteChatOnline(enabled: Boolean) {
        if (enabled && !uiState.value.onlineConfig.isReadyForChat) {
            uiSlice.update {
                it.copy(runtimeNotice = "Turn on Online AI and save an HTTPS URL + API key in Settings first.")
            }
            return
        }
        uiSlice.update { it.copy(routeChatOnline = enabled) }
    }

    fun acknowledgeOnlineConsent() = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_CONSENT_ACK, "true")
    }

    // ---- Step 3: Image generation via Step 2 HTTPS API ----

    fun generateImageFromPrompt(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || uiSlice.value.isGeneratingImage) return
        val imgCfg = uiState.value.imageProviderConfig
        val sameHostAsChat = imgCfg.baseUrl.trimEnd('/')
            .equals(uiState.value.onlineConfig.baseUrl.trimEnd('/'), ignoreCase = true)
        val imageKey = apiKeyVault.loadApiKey(com.example.online.ApiKeyVault.IMAGE_SLOT)
            ?: if (sameHostAsChat) apiKeyVault.loadApiKey(uiState.value.activeProviderId) ?: apiKeyVault.loadApiKey() else null
        if (imageKey.isNullOrBlank()) {
            uiSlice.update {
                it.copy(runtimeNotice = "An API key is required for this image provider. Save a key in the Image Generation dialog.")
            }
            return
        }
        viewModelScope.launch {
            uiSlice.update { it.copy(isGeneratingImage = true) }
            try {
                val convId = ensureActiveConversationId()
                memoryRepository.appendMessage(
                    conversationId = convId,
                    role = "USER",
                    content = "Generate image: $prompt",
                    modelName = imgCfg.model,
                    backendName = com.example.online.OnlineApiLimits.BACKEND_ONLINE_IMAGE,
                    tokensPerSec = 0f,
                    ttftMs = 0,
                    tokenCount = 0,
                    isSimulatedRuntime = false,
                    sourceNote = "Image request · sent prompt only over HTTPS",
                )
                val onlineApiConfig = com.example.online.OnlineApiConfig(
                    enabled = true,
                    baseUrl = imgCfg.baseUrl,
                    imageModel = imgCfg.model,
                    hasApiKey = true,
                )
                when (val outcome = onlineApiClient.generateImage(onlineApiConfig, imageKey, prompt)) {
                    is com.example.online.OnlineImageOutcome.Success -> {
                        val saved = attachmentRepository.saveGeneratedImage(
                            conversationId = convId,
                            imageBytes = outcome.imageBytes,
                            mimeType = outcome.mimeType,
                            fileExtension = outcome.fileExtension,
                            modelName = outcome.modelUsed,
                        )
                        saved.fold(
                            onSuccess = { att ->
                                val caption = outcome.revisedPrompt?.takeIf { it.isNotBlank() }
                                    ?: "Generated image for: $prompt"
                                memoryRepository.appendMessage(
                                    conversationId = convId,
                                    role = "ASSISTANT",
                                    content = caption,
                                    modelName = outcome.modelUsed,
                                    backendName = com.example.online.OnlineApiLimits.BACKEND_ONLINE_IMAGE,
                                    tokensPerSec = 0f,
                                    ttftMs = 0,
                                    tokenCount = 0,
                                    isSimulatedRuntime = false,
                                    sourceNote = "Generated image · ${att.displayName}",
                                )
                                uiSlice.update { it.copy(runtimeNotice = "Image saved privately in this chat.") }
                            },
                            onFailure = { err ->
                                uiSlice.update {
                                    it.copy(runtimeNotice = "Could not save generated image: ${err.message ?: "unknown error"}")
                                }
                            },
                        )
                    }
                    is com.example.online.OnlineImageOutcome.Offline -> {
                        memoryRepository.appendMessage(
                            conversationId = convId,
                            role = "ASSISTANT",
                            content = outcome.reason,
                            modelName = "PALM Image Notice",
                            backendName = com.example.online.OnlineApiLimits.BACKEND_ONLINE_IMAGE,
                            tokensPerSec = 0f,
                            ttftMs = 0,
                            tokenCount = 0,
                            isSimulatedRuntime = false,
                        )
                        uiSlice.update { it.copy(runtimeNotice = outcome.reason) }
                    }
                    is com.example.online.OnlineImageOutcome.Error -> {
                        uiSlice.update { it.copy(runtimeNotice = outcome.reason) }
                    }
                }
            } finally {
                uiSlice.update { it.copy(isGeneratingImage = false) }
            }
        }
    }

    fun saveProviderConfig(provider: com.example.online.AiProviderConfig, apiKey: String?) = viewModelScope.launch {
        val urlCheck = com.example.online.OnlineUrlValidator.validateHttpsBaseUrl(provider.baseUrl)
        if (urlCheck is com.example.online.BaseUrlValidationResult.Invalid) {
            uiSlice.update { it.copy(runtimeNotice = "Invalid provider URL: ${urlCheck.reason}") }
            return@launch
        }
        val normalizedUrl = (urlCheck as com.example.online.BaseUrlValidationResult.Valid).normalizedUrl
        val cleanModels = provider.chatModels.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val defaultModel = provider.defaultChatModel.trim().ifBlank { cleanModels.firstOrNull() ?: "gpt-4o-mini" }
        val sanitized = provider.copy(
            name = provider.name.trim().ifBlank { "Custom Provider" },
            baseUrl = normalizedUrl,
            chatModels = if (cleanModels.isEmpty()) listOf(defaultModel) else cleanModels,
            defaultChatModel = defaultModel,
            hasApiKey = false,
        )
        val current = uiState.value.providers.map { it.copy(hasApiKey = false) }
        val updatedList = if (current.any { it.id == sanitized.id }) {
            current.map { if (it.id == sanitized.id) sanitized else it }
        } else {
            current + sanitized
        }
        memoryRepository.setPreference(
            MemoryRepository.PREF_ONLINE_PROVIDERS_JSON,
            com.example.online.OnlineProviderCatalog.encodeProvidersJson(updatedList),
        )
        if (!apiKey.isNullOrBlank()) {
            apiKeyVault.saveApiKey(apiKey, keySlot = sanitized.id)
            if (sanitized.id == uiState.value.activeProviderId) {
                apiKeyVault.saveApiKey(apiKey, keySlot = com.example.online.ApiKeyVault.DEFAULT_SLOT)
            }
        }
        apiKeyTick.update { it + 1 }
        uiSlice.update { it.copy(runtimeNotice = "Saved provider: ${sanitized.name}") }
    }

    fun deleteProviderKey(providerId: String) = viewModelScope.launch {
        apiKeyVault.deleteApiKey(providerId)
        if (providerId == "provider_openai") {
            apiKeyVault.deleteApiKey(com.example.online.ApiKeyVault.DEFAULT_SLOT)
        }
        apiKeyTick.update { it + 1 }
        uiSlice.update { it.copy(runtimeNotice = "Deleted API key from Android Keystore.") }
    }

    fun removeCustomProvider(providerId: String) = viewModelScope.launch {
        val defaultIds = com.example.online.OnlineProviderCatalog.DEFAULT_PROVIDERS.mapTo(HashSet()) { it.id }
        if (providerId in defaultIds) return@launch
        val updated = uiState.value.providers
            .filterNot { it.id == providerId }
            .map { it.copy(hasApiKey = false) }
        memoryRepository.setPreference(
            MemoryRepository.PREF_ONLINE_PROVIDERS_JSON,
            com.example.online.OnlineProviderCatalog.encodeProvidersJson(updated),
        )
        apiKeyVault.deleteApiKey(providerId)
        if (uiState.value.activeProviderId == providerId) {
            setActiveProvider("provider_openai")
        }
        apiKeyTick.update { it + 1 }
    }

    fun getMaskedProviderKey(providerId: String): String? =
        apiKeyVault.getMaskedKey(providerId)
            ?: if (providerId == "provider_openai") apiKeyVault.getMaskedKey(com.example.online.ApiKeyVault.DEFAULT_SLOT) else null

    fun getMaskedImageKey(): String? =
        apiKeyVault.getMaskedKey(com.example.online.ApiKeyVault.IMAGE_SLOT)

    fun setSpeechSpeedPercent(percent: Int) = viewModelScope.launch {
        val clamped = percent.coerceIn(50, 200)
        voiceController.setSpeechRatePercent(clamped)
        memoryRepository.setPreference(MemoryRepository.PREF_SPEECH_SPEED_PERCENT, clamped.toString())
    }

    fun setActiveProvider(providerId: String) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_ACTIVE_PROVIDER_ID, providerId)
        val prov = uiState.value.providers.firstOrNull { it.id == providerId }
        if (prov != null) {
            memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_BASE_URL, prov.baseUrl)
            memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_CHAT_MODEL, prov.defaultChatModel)
            val provKey = apiKeyVault.loadApiKey(prov.id)
            if (!provKey.isNullOrBlank()) {
                apiKeyVault.saveApiKey(provKey, keySlot = com.example.online.ApiKeyVault.DEFAULT_SLOT)
            }
        }
        uiSlice.update { it.copy(activeProviderIdOverride = providerId) }
        apiKeyTick.update { it + 1 }
    }

    fun selectModelFromPicker(entry: com.example.online.ModelPickerEntry) {
        if (entry.isOffline) {
            uiSlice.update { it.copy(routeChatOnline = false) }
            loadModel(entry.id)
        } else {
            setActiveProvider(entry.providerId)
            viewModelScope.launch {
                memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_CHAT_MODEL, entry.displayName)
                memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_AI_ENABLED, "true")
                uiSlice.update { it.copy(routeChatOnline = true) }
            }
        }
    }

    fun saveImageProviderConfig(baseUrl: String, model: String, apiKey: String?) = viewModelScope.launch {
        val cleanUrl = baseUrl.trim()
        val urlCheck = com.example.online.OnlineUrlValidator.validateHttpsBaseUrl(cleanUrl)
        if (urlCheck is com.example.online.BaseUrlValidationResult.Valid) {
            memoryRepository.setPreference(MemoryRepository.PREF_IMAGE_GEN_BASE_URL, urlCheck.normalizedUrl)
        }
        val cleanModel = model.trim().ifBlank { com.example.online.OnlineApiLimits.DEFAULT_IMAGE_MODEL }
        memoryRepository.setPreference(MemoryRepository.PREF_IMAGE_GEN_MODEL, cleanModel)
        if (!apiKey.isNullOrBlank()) {
            apiKeyVault.saveApiKey(apiKey, keySlot = com.example.online.ApiKeyVault.IMAGE_SLOT)
        }
        apiKeyTick.update { it + 1 }
    }

    fun saveOnlineTtsConfig(
        enabled: Boolean,
        baseUrl: String,
        model: String,
        voice: String,
        apiKey: String?,
    ) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_TTS_ENABLED, enabled.toString())
        val urlCheck = com.example.online.OnlineUrlValidator.validateHttpsBaseUrl(baseUrl.trim())
        if (urlCheck is com.example.online.BaseUrlValidationResult.Valid) {
            memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_TTS_BASE_URL, urlCheck.normalizedUrl)
        }
        val cleanModel = model.trim().ifBlank { com.example.online.OnlineTtsLimits.DEFAULT_TTS_MODEL }
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_TTS_MODEL, cleanModel)
        val cleanVoice = voice.trim().ifBlank { com.example.online.OnlineTtsLimits.DEFAULT_TTS_VOICE }
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_TTS_VOICE, cleanVoice)
        if (!apiKey.isNullOrBlank()) {
            apiKeyVault.saveApiKey(apiKey, keySlot = com.example.online.ApiKeyVault.TTS_SLOT)
        }
        apiKeyTick.update { it + 1 }
        uiSlice.update { it.copy(runtimeNotice = "Online TTS settings saved.") }
    }

    fun deleteOnlineTtsKey() = viewModelScope.launch {
        apiKeyVault.deleteApiKey(com.example.online.ApiKeyVault.TTS_SLOT)
        memoryRepository.setPreference(MemoryRepository.PREF_ONLINE_TTS_ENABLED, "false")
        apiKeyTick.update { it + 1 }
        uiSlice.update { it.copy(runtimeNotice = "Online TTS API key deleted and disabled.") }
    }

    fun getMaskedOnlineTtsKey(): String? =
        apiKeyVault.getMaskedKey(com.example.online.ApiKeyVault.TTS_SLOT)

    fun setPersonaPreset(presetId: String, customInstructions: String = "") = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_PERSONA_PRESET, presetId)
        if (customInstructions.isNotBlank()) {
            memoryRepository.setPreference(MemoryRepository.PREF_CUSTOM_SYSTEM_INSTRUCTIONS, customInstructions.trim())
        }
    }

    fun setCustomSystemInstructions(instructions: String) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_CUSTOM_SYSTEM_INSTRUCTIONS, instructions.trim())
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        if (enabled) {
            val started = wakeWordController.start(
                hasMicPermission = voiceController.hasRecordAudioPermission(),
                isOnDeviceSttAvailable = voiceController.isOnDeviceSttAvailable(),
            )
            if (started) {
                com.example.voice.WakeWordService.start(app)
            }
            uiSlice.update {
                it.copy(
                    wakeWordEnabled = started,
                    wakeWordStatusNote = wakeWordController.state.value.statusNote,
                    runtimeNotice = wakeWordController.state.value.statusNote,
                )
            }
        } else {
            wakeWordController.stop()
            com.example.voice.WakeWordService.stop(app)
            uiSlice.update {
                it.copy(
                    wakeWordEnabled = false,
                    wakeWordStatusNote = wakeWordController.state.value.statusNote,
                    runtimeNotice = wakeWordController.state.value.statusNote,
                )
            }
        }
    }

    fun dismissFallbackOffer() {
        uiSlice.update { it.copy(pendingFallbackOffer = null) }
    }

    fun acceptFallbackOffer() {
        val offer = uiSlice.value.pendingFallbackOffer ?: return
        uiSlice.update { it.copy(pendingFallbackOffer = null) }
        when (val target = offer.target) {
            is FallbackTarget.LocalModel -> {
                uiSlice.update {
                    it.copy(
                        routeChatOnline = false,
                        runtimeNotice = "Switched to local model (${target.displayName}) after ${offer.failedProviderName} failed.",
                    )
                }
                sendPrompt(offer.originalPrompt)
            }
            is FallbackTarget.NextProvider -> {
                val state = uiState.value
                val nextProv = target.provider
                val nextKey = apiKeyVault.loadApiKey(nextProv.id)
                if (nextKey.isNullOrBlank()) {
                    uiSlice.update { it.copy(runtimeNotice = "No API key saved for ${nextProv.name}.") }
                    return
                }
                generationJob = viewModelScope.launch {
                    uiSlice.update { it.copy(isOnlineGenerating = true) }
                    val startMs = System.currentTimeMillis()
                    val streamedBuf = StringBuilder()
                    try {
                        val nextCfg = state.onlineConfig.copy(
                            baseUrl = nextProv.baseUrl,
                            chatModel = nextProv.defaultChatModel,
                        )
                        val resolvedInstructions = com.example.domain.model.PersonaCatalog.resolveInstructions(
                            state.personaPreset,
                            state.customSystemInstructions,
                        )
                        val attempt = onlineApiClient.sendChatCompletionStream(
                            config = nextCfg,
                            apiKey = nextKey,
                            currentPrompt = offer.originalPrompt,
                            recentHistory = emptyList(),
                            approvedMemoryLines = emptyList(),
                            attachedFileText = offer.attachedFileText,
                            systemInstructions = resolvedInstructions,
                            onToken = { chunk ->
                                streamedBuf.append(chunk)
                                val elapsed = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000f
                                streamingSlice.value = StreamingSlice(
                                    streamingResponse = streamedBuf.toString(),
                                    streamingTps = (streamedBuf.length / 4f).coerceAtLeast(1f) / elapsed,
                                )
                            },
                        )
                        when (attempt) {
                            is com.example.online.OnlineChatOutcome.Success -> {
                                val notice = "Switched to ${nextProv.name} (${attempt.modelUsed}) after ${offer.failedProviderName} failed"
                                val note = buildString {
                                    append(notice)
                                    if (offer.hadAttachedFile) append(" · included attached file")
                                    if (offer.sourceSummary.isNotBlank()) append(" · ").append(offer.sourceSummary)
                                }
                                memoryRepository.appendMessage(
                                    conversationId = offer.conversationId,
                                    role = "ASSISTANT",
                                    content = attempt.content,
                                    modelName = attempt.modelUsed,
                                    backendName = com.example.online.OnlineApiLimits.BACKEND_ONLINE_CHAT,
                                    tokensPerSec = 0f,
                                    ttftMs = (System.currentTimeMillis() - startMs).toInt(),
                                    tokenCount = attempt.totalTokens,
                                    isSimulatedRuntime = false,
                                    sourceNote = note,
                                )
                                uiSlice.update { it.copy(runtimeNotice = notice) }
                            }
                            else -> {
                                val nextOffer = OnlineChatCoordinator.buildFallbackOffer(
                                    failedProviderId = nextProv.id,
                                    failedProviderName = nextProv.name,
                                    outcome = attempt,
                                    allProviders = state.providers,
                                    alreadyTriedProviderIds = offer.alreadyTriedProviderIds,
                                    loadedLocalModelId = state.activeModel?.id,
                                    loadedLocalModelName = state.activeModel?.displayName,
                                    originalPrompt = offer.originalPrompt,
                                    conversationId = offer.conversationId,
                                    attachedFileText = offer.attachedFileText,
                                    sourceSummary = offer.sourceSummary,
                                    hadAttachedFile = offer.hadAttachedFile,
                                    usedWebSearch = offer.usedWebSearch,
                                )
                                uiSlice.update {
                                    it.copy(
                                        pendingFallbackOffer = nextOffer,
                                        runtimeNotice = if (nextOffer != null) {
                                            "${nextProv.name} also failed. Offer to switch to ${nextOffer.targetLabel}."
                                        } else {
                                            "${nextProv.name} failed and no further fallback is available."
                                        },
                                    )
                                }
                            }
                        }
                    } finally {
                        generationJob = null
                        streamingSlice.value = StreamingSlice()
                        uiSlice.update { it.copy(isOnlineGenerating = false) }
                    }
                }
            }
        }
    }

    fun exportCurrentChatAsMarkdown(): String {
        val title = uiState.value.conversations.firstOrNull { it.id == uiState.value.activeConversationId }?.title ?: "Chat"
        return com.example.chat.ChatTextExporter.exportAsMarkdown(title, uiState.value.activeMessages)
    }

    fun exportCurrentChatAsJson(): String {
        val title = uiState.value.conversations.firstOrNull { it.id == uiState.value.activeConversationId }?.title ?: "Chat"
        return com.example.chat.ChatTextExporter.exportAsJson(title, uiState.value.activeMessages)
    }

    fun shareChatText(content: String, filename: String, mimeType: String, chooserTitle: String) {
        com.example.chat.ChatTextExporter.shareTextFile(app, content, filename, mimeType, chooserTitle)
    }

    fun setAutoUnloadMinutes(minutes: Int) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_AUTO_UNLOAD_MINUTES, minutes.toString())
    }

    fun setContextWindow(window: Int) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_CONTEXT_WINDOW, window.toString())
    }

    fun setMaxModelRamMb(limitMb: Int) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_MAX_MODEL_RAM_MB, limitMb.toString())
    }

    fun setRequireAgentConfirmation(required: Boolean) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_REQUIRE_AGENT_CONFIRM, required.toString())
    }

    fun setDarkTheme(dark: Boolean) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_DARK_THEME, dark.toString())
    }

    fun setKvQuant(quant: String) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_KV_QUANT, quant)
    }

    companion object {
        private val CANNED_ASSISTANT_LABELS = setOf(
            "PALM Live Clock",
            "PALM Vision Notice",
            "PALM Privacy Guard",
            "PALM Image Notice",
        )

        internal fun summaryPlanHintCheck(prompt: String): Boolean =
            DocumentChunker.isWholeFileSummaryRequest(prompt)

        internal fun resolveLastLoadedModelForReload(
            lastLoadedModelId: String?,
            models: List<LocalModelSpec>,
        ): LocalModelSpec? {
            val targetId = lastLoadedModelId?.trim().orEmpty()
            if (targetId.isEmpty()) return null
            val candidate = models.firstOrNull { it.id == targetId } ?: return null
            if (candidate.compatibleBackend != RuntimeBackend.LLAMA_CPP) return null
            if (!candidate.isInstalledOnDisk || candidate.localFilePath.isNullOrBlank()) return null
            return candidate
        }
    }
}

private data class CoreStateBundle(
    val slice: ChatAndFilterSlice,
    val models: List<LocalModelSpec>,
    val activeModel: LocalModelSpec?,
    val isGenerating: Boolean,
    val conversations: List<ConversationEntity>,
    val messages: List<MessageEntity>,
    val attachments: List<AttachmentEntity>,
    val memories: List<MemoryFactEntity>,
    val allMemories: List<MemoryFactEntity>,
    val prefs: Map<String, String>,
)

private data class SystemStateBundle(
    val hardware: HardwareProfile,
    val audits: List<AgentActionLog>,
    val capture: ScreenCaptureContext,
    val captureActive: Boolean,
    val voice: VoiceAssistantState,
)

private data class PermissionSnapshot(
    val notificationsEnabled: Boolean,
    val permissions: List<PermissionModule>,
    val isOnDeviceSttAvailable: Boolean,
)
