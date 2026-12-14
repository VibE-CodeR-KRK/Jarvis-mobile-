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
    val autoUnloadMinutes: Int = 10,
    val contextWindow: Int = 4096,
    val maxModelRamMb: Int = 3800,
    val requireAgentConfirmation: Boolean = true,
    val darkTheme: Boolean = true,
    val kvQuant: String = "Q8_0",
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
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as JarvisApplication
    private val memoryRepository = app.memoryRepository
    private val modelStorageRepository = app.modelStorageRepository
    private val telemetryProvider = app.telemetryProvider
    private val runtimeManager = app.runtimeManager
    private val voiceController = app.voiceController
    private val screenController = app.screenController
    private val agentController = app.agentController

    private val uiSlice = MutableStateFlow(ChatAndFilterSlice())
    private val streamingSlice = MutableStateFlow(StreamingSlice())
    private val permissionTick = MutableStateFlow(0)
    private val pendingAutoLoadModelId = MutableStateFlow<String?>(null)
    private val _openChatEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val openChatEvents: SharedFlow<Unit> = _openChatEvents.asSharedFlow()
    private val _memorySavedEvents = MutableSharedFlow<MemorySavedNotice>(extraBufferCapacity = 4)
    val memorySavedEvents: SharedFlow<MemorySavedNotice> = _memorySavedEvents.asSharedFlow()

    private var generationJob: Job? = null
    private var stopJob: Job? = null

    private val activeMessagesFlow = combine(
        uiSlice.map { it.activeConversationId }.distinctUntilChanged(),
        memoryRepository.conversations.map { it.firstOrNull()?.id }.distinctUntilChanged(),
    ) { selectedId, firstConvId ->
        selectedId ?: firstConvId
    }
        .distinctUntilChanged()
        .flatMapLatest { convId ->
            if (convId == null) flowOf(emptyList())
            else memoryRepository.observeMessages(convId)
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
        activeMessagesFlow,
        memoryListsFlow,
        memoryRepository.preferencesMap,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val memPair = values[6] as Pair<List<MemoryFactEntity>, List<MemoryFactEntity>>
        CoreStateBundle(
            slice = values[0] as ChatAndFilterSlice,
            models = values[1] as List<LocalModelSpec>,
            activeModel = values[2] as LocalModelSpec?,
            isGenerating = values[3] as Boolean,
            conversations = values[4] as List<ConversationEntity>,
            messages = values[5] as List<MessageEntity>,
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

    private val stableUiStateFlow = combine(
        coreDataFlow,
        systemStateFlow,
        permissionSnapshotFlow,
    ) { core, sys, perm ->
        val slice = core.slice
        val prefs = core.prefs
        val offlineOnly = prefs[MemoryRepository.PREF_OFFLINE_ONLY]?.toBooleanStrictOrNull() ?: true
        val autoUnloadMinutes = prefs[MemoryRepository.PREF_AUTO_UNLOAD_MINUTES]?.toIntOrNull() ?: 10
        val contextWindow = prefs[MemoryRepository.PREF_CONTEXT_WINDOW]?.toIntOrNull() ?: 4096
        val maxModelRamMb = prefs[MemoryRepository.PREF_MAX_MODEL_RAM_MB]?.toIntOrNull() ?: 3800
        val requireConfirm = prefs[MemoryRepository.PREF_REQUIRE_AGENT_CONFIRM]?.toBooleanStrictOrNull() ?: true
        val darkTheme = prefs[MemoryRepository.PREF_DARK_THEME]?.toBooleanStrictOrNull() ?: true
        val kvQuant = prefs[MemoryRepository.PREF_KV_QUANT] ?: "Q8_0"
        val memoryEnabled = prefs[MemoryRepository.PREF_MEMORY_ENABLED]?.toBooleanStrictOrNull() ?: true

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
            isGenerating = core.isGenerating,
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
            autoUnloadMinutes = autoUnloadMinutes,
            contextWindow = contextWindow,
            maxModelRamMb = maxModelRamMb,
            requireAgentConfirmation = requireConfirm,
            darkTheme = darkTheme,
            kvQuant = kvQuant,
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
        uiSlice.update { it.copy(activeConversationId = conversationId) }
    }

    fun createNewConversation() {
        viewModelScope.launch {
            val activeModelId = uiState.value.activeModel?.id ?: "none"
            val nextNumber = uiState.value.conversations.size + 1
            val id = memoryRepository.createConversation(
                title = "Local Session #$nextNumber",
                modelId = activeModelId,
            )
            uiSlice.update { it.copy(activeConversationId = id) }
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
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || uiState.value.isGenerating || uiState.value.isSwitchingModel) return

        val state = uiState.value
        val activeModel = state.activeModel
        if (activeModel == null) {
            uiSlice.update {
                it.copy(
                    runtimeNotice = if (state.isNativeLlamaAvailable) {
                        "No model is ready yet. Open Models to download or select one."
                    } else {
                        "This app build is missing its on-device AI engine. Install the ARM64 native APK build."
                    }
                )
            }
            return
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
                    modelId = activeModel.id,
                )
            // Read earlier turns before the new message is stored, omitting secret assignments from model context.
            val rawPairs = memoryRepository.observeMessages(convId).first().map { it.role to it.content }
            val safeRawPairs = rawPairs.filterNot { (role, content) ->
                role == "USER" && com.example.memory.SensitiveDataGuard.isSecretAssignment(content)
            }
            val history = ChatHistory.pairTurns(safeRawPairs)
            val unansweredUser = ChatHistory.unansweredUserStatements(safeRawPairs)
            uiSlice.update { it.copy(activeConversationId = convId) }
            streamingSlice.value = StreamingSlice(streamingResponse = "", streamingTps = 0f)

            memoryRepository.appendMessage(
                conversationId = convId,
                role = "USER",
                content = prompt,
                modelName = activeModel.displayName,
                backendName = activeModel.compatibleBackend.displayName,
                tokensPerSec = 0f,
                ttftMs = 0,
                tokenCount = prompt.split(" ").size,
                isSimulatedRuntime = false,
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
            val shouldAttachScreen = attachScreenContextOverride ?: state.attachScreenContext
            val screenCtx = if (shouldAttachScreen && state.screenCapture.isExplicitVisibleSession) {
                state.screenCapture
            } else {
                null
            }

            val fullText = StringBuilder()
            var lastTps = 0f
            var lastTtft = 0
            var totalTokens = 0

            var assistantSaved = false
            try {
                runtimeManager.streamCompletion(
                    prompt = prompt,
                    injectedMemories = memories,
                    screenContext = screenCtx,
                    history = history,
                    extraUserContext = unansweredUser,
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
            modelStorageRepository.deleteInstalledModelFiles(modelId)
            uiSlice.update { it.copy(runtimeNotice = "Deleted model files from this phone.") }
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
                    if (openChatOnSuccess) {
                        _openChatEvents.tryEmit(Unit)
                    }
                    "$friendlyName is ready to chat."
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
                    failureReason == null ->
                        if (prevName != null) "Switched to $targetName. Your chat continues with earlier messages."
                        else "$targetName is ready to chat."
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

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            memoryRepository.deleteConversation(id)
            if (uiSlice.value.activeConversationId == id) {
                uiSlice.update { it.copy(activeConversationId = null) }
            }
        }
    }

    fun clearAllLocalMemory() {
        viewModelScope.launch {
            memoryRepository.clearAllUserMemory()
            uiSlice.update {
                it.copy(
                    activeConversationId = null,
                    runtimeNotice = "Wiped conversations, memory facts, and agent logs from Room.",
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
        val lastReply = uiState.value.activeMessages.lastOrNull { it.role == "ASSISTANT" }?.content
            ?: uiState.value.voiceState.lastTranscript
        if (lastReply.isNotBlank()) {
            voiceController.speakOffline(lastReply)
        }
    }

    fun stopSpeaking() {
        voiceController.stopSpeaking()
    }

    fun notifyWakeWordUnsupported() {
        uiSlice.update { it.copy(runtimeNotice = voiceController.toggleWakeWordNote()) }
    }

    fun setOfflineOnly(enabled: Boolean) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_OFFLINE_ONLY, enabled.toString())
        if (enabled) {
            runCatching { modelStorageRepository.cancelAllActiveDownloads() }
        }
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
}

private data class CoreStateBundle(
    val slice: ChatAndFilterSlice,
    val models: List<LocalModelSpec>,
    val activeModel: LocalModelSpec?,
    val isGenerating: Boolean,
    val conversations: List<ConversationEntity>,
    val messages: List<MessageEntity>,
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
