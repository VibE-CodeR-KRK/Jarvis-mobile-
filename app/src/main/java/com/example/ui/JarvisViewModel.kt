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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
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
    val injectMemoryContext: Boolean = false,
    val attachScreenContext: Boolean = false,
    val memoryFacts: List<MemoryFactEntity> = emptyList(),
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

private data class ChatAndFilterSlice(
    val selectedBackendFilter: RuntimeBackend? = null,
    val runtimeNotice: String? = null,
    val activeConversationId: String? = null,
    val streamingResponse: String? = null,
    val streamingTps: Float = 0f,
    val injectMemoryContext: Boolean = false,
    val attachScreenContext: Boolean = false,
    val memorySearchQuery: String = "",
    val memoryCategoryFilter: String = "ALL",
    val metricsTimeline: List<InferenceMetricsSnapshot> = emptyList(),
    val permissionRefreshTick: Int = 0,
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
    private var generationJob: Job? = null
    private var stopJob: Job? = null

    private val activeMessagesFlow = combine(
        uiSlice,
        memoryRepository.conversations,
    ) { slice, convs ->
        slice.activeConversationId ?: convs.firstOrNull()?.id
    }
        .distinctUntilChanged()
        .flatMapLatest { convId ->
            if (convId == null) flowOf(emptyList())
            else memoryRepository.observeMessages(convId)
        }

    private val filteredMemoriesFlow = uiSlice.flatMapLatest { slice ->
        memoryRepository.searchMemories(slice.memorySearchQuery)
    }

    private val coreDataFlow = combine(
        uiSlice,
        modelStorageRepository.models,
        runtimeManager.activeModel,
        runtimeManager.isGenerating,
        memoryRepository.conversations,
        activeMessagesFlow,
        filteredMemoriesFlow,
        memoryRepository.preferencesMap,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        CoreStateBundle(
            slice = values[0] as ChatAndFilterSlice,
            models = values[1] as List<LocalModelSpec>,
            activeModel = values[2] as LocalModelSpec?,
            isGenerating = values[3] as Boolean,
            conversations = values[4] as List<ConversationEntity>,
            messages = values[5] as List<MessageEntity>,
            memories = values[6] as List<MemoryFactEntity>,
            prefs = values[7] as Map<String, String>,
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

    val uiState: StateFlow<JarvisUiState> = combine(coreDataFlow, systemStateFlow) { core, sys ->
        val slice = core.slice
        val prefs = core.prefs
        val offlineOnly = prefs[MemoryRepository.PREF_OFFLINE_ONLY]?.toBooleanStrictOrNull() ?: true
        val autoUnloadMinutes = prefs[MemoryRepository.PREF_AUTO_UNLOAD_MINUTES]?.toIntOrNull() ?: 10
        val contextWindow = prefs[MemoryRepository.PREF_CONTEXT_WINDOW]?.toIntOrNull() ?: 4096
        val maxModelRamMb = prefs[MemoryRepository.PREF_MAX_MODEL_RAM_MB]?.toIntOrNull() ?: 3800
        val requireConfirm = prefs[MemoryRepository.PREF_REQUIRE_AGENT_CONFIRM]?.toBooleanStrictOrNull() ?: true
        val darkTheme = prefs[MemoryRepository.PREF_DARK_THEME]?.toBooleanStrictOrNull() ?: true
        val kvQuant = prefs[MemoryRepository.PREF_KV_QUANT] ?: "Q8_0"

        runtimeManager.updatePolicy(
            autoUnloadMinutes = autoUnloadMinutes,
            config = InferenceConfig(
                contextWindow = contextWindow,
                kvCacheQuant = kvQuant,
                maxModelRamMb = maxModelRamMb,
            ),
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

        val notificationsEnabled = areSystemNotificationsEnabled()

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
            streamingResponse = slice.streamingResponse,
            streamingTps = slice.streamingTps,
            isGenerating = core.isGenerating,
            injectMemoryContext = slice.injectMemoryContext,
            attachScreenContext = slice.attachScreenContext,
            memoryFacts = filteredMemories,
            memorySearchQuery = slice.memorySearchQuery,
            memoryCategoryFilter = slice.memoryCategoryFilter,
            agentLogs = sys.audits,
            screenCapture = sys.capture,
            isScreenSessionActive = sys.captureActive,
            areNotificationsEnabled = notificationsEnabled,
            permissions = buildLivePermissionModules(
                notificationsEnabled = notificationsEnabled,
                captureActive = sys.captureActive,
            ),
            voiceState = sys.voice,
            isOnDeviceSttAvailable = voiceController.isOnDeviceSttAvailable(),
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
            runtimeManager.runtimeNotices.collect { msg ->
                uiSlice.update { it.copy(runtimeNotice = msg) }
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
        uiSlice.update { it.copy(permissionRefreshTick = it.permissionRefreshTick + 1) }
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
        uiSlice.update { it.copy(injectMemoryContext = !it.injectMemoryContext) }
    }

    fun toggleScreenContextAttachment() {
        uiSlice.update { it.copy(attachScreenContext = !it.attachScreenContext) }
    }

    fun sendPrompt(rawPrompt: String, attachScreenContextOverride: Boolean? = null) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || uiState.value.isGenerating) return

        val state = uiState.value
        val activeModel = state.activeModel
        if (activeModel == null) {
            uiSlice.update {
                it.copy(
                    runtimeNotice = if (state.isNativeLlamaAvailable) {
                        "No GGUF model loaded. Install and load a model in the Models tab first."
                    } else {
                        "No model loaded. Native libjarvis_llama.so is not compiled in this APK (NDK build required)."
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
            // Read earlier turns before the new message is stored.
            val history = ChatHistory.pairTurns(
                memoryRepository.observeMessages(convId).first().map { it.role to it.content }
            )
            uiSlice.update {
                it.copy(
                    activeConversationId = convId,
                    streamingResponse = "",
                    streamingTps = 0f,
                )
            }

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

            val memories = if (state.injectMemoryContext) {
                memoryRepository.retrieveRelevantMemories(prompt, limit = 5)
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
                    uiSlice.update {
                        it.copy(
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
                        modelName = activeModel.displayName,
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
                                modelName = activeModel.displayName,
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
                    uiSlice.update { it.copy(runtimeNotice = "Inference error: ${t.message}") }
                }
            } finally {
                if (generationJob === currentJob) {
                    generationJob = null
                    uiSlice.update { it.copy(streamingResponse = null, streamingTps = 0f) }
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
                uiSlice.update { it.copy(streamingResponse = null, streamingTps = 0f) }
            }
        }
    }

    fun setBackendFilter(backend: RuntimeBackend?) {
        uiSlice.update { it.copy(selectedBackendFilter = backend) }
    }

    fun dismissRuntimeNotice() {
        uiSlice.update { it.copy(runtimeNotice = null) }
    }

    fun startVerifiedModelDownload(
        modelId: String,
        url: String,
        expectedSha256: String,
        expectedBytes: Long,
    ) {
        viewModelScope.launch {
            when (
                val preflight = modelStorageRepository.configureVerifiedSourceAndStartDownload(
                    modelId = modelId,
                    downloadUrl = url,
                    expectedSha256 = expectedSha256,
                    expectedBytes = expectedBytes,
                    offlineOnly = uiState.value.offlineOnly,
                )
            ) {
                DownloadPreflightResult.Ready -> {
                    uiSlice.update { it.copy(runtimeNotice = "Started verified foreground download.") }
                }
                is DownloadPreflightResult.BlockedOfflineMode -> {
                    uiSlice.update { it.copy(runtimeNotice = preflight.reason) }
                }
                is DownloadPreflightResult.InsufficientStorage -> {
                    val reqGb = preflight.requiredBytes / (1024f * 1024f * 1024f)
                    val availGb = preflight.availableBytes / (1024f * 1024f * 1024f)
                    uiSlice.update {
                        it.copy(
                            runtimeNotice = "Insufficient storage: requires ${"%.2f".format(reqGb)} GB free (incl. 1 GB margin), only ${"%.2f".format(availGb)} GB available."
                        )
                    }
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
                    uiSlice.update { it.copy(runtimeNotice = "Started custom GGUF download.") }
                }
                is DownloadPreflightResult.BlockedOfflineMode -> {
                    uiSlice.update { it.copy(runtimeNotice = preflight.reason) }
                }
                is DownloadPreflightResult.InsufficientStorage -> {
                    uiSlice.update { it.copy(runtimeNotice = "Insufficient free storage for custom model.") }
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
        modelStorageRepository.requestCancelDownload(modelId)
    }

    fun importLocalGguf(uri: Uri) {
        viewModelScope.launch {
            val result = modelStorageRepository.importLocalGgufFile(uri)
            result.fold(
                onSuccess = { imported ->
                    uiSlice.update {
                        it.copy(
                            runtimeNotice = "Imported ${imported.displayName} into app-private storage (SHA-256 ${imported.expectedSha256.take(12)}...).",
                        )
                    }
                },
                onFailure = { err ->
                    uiSlice.update { it.copy(runtimeNotice = "Import failed: ${err.message}") }
                },
            )
        }
    }

    fun deleteInstalledModel(modelId: String) {
        viewModelScope.launch {
            if (uiState.value.activeModel?.id == modelId) {
                runtimeManager.unloadActiveModel("Unloaded model before deleting weights.")
            }
            modelStorageRepository.deleteInstalledModelFiles(modelId)
            uiSlice.update { it.copy(runtimeNotice = "Deleted model files from app-private storage.") }
        }
    }

    fun loadModel(modelId: String) {
        viewModelScope.launch {
            val target = uiState.value.models.firstOrNull { it.id == modelId } ?: return@launch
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
                is ModelLoadResult.Loaded ->
                    "Loaded ${target.displayName} (${result.architecture ?: "gguf"}) into llama.cpp."
                is ModelLoadResult.IncompatibleRuntime -> result.reason
                is ModelLoadResult.NotInstalled -> result.reason
                is ModelLoadResult.InsufficientRam ->
                    "Blocked load: ${target.displayName} needs ~${result.requiredMb} MB; limit is ${result.limitMb} MB and live free physical RAM is ${result.availableMb} MB."
                is ModelLoadResult.NativeUnavailable -> result.reason
                is ModelLoadResult.LoadError -> result.reason
            }
            uiSlice.update { it.copy(runtimeNotice = msg) }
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

    fun addMemoryFact(category: String, keyLabel: String, content: String) {
        if (keyLabel.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            memoryRepository.addMemoryFact(category, keyLabel, content)
        }
    }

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
    val prefs: Map<String, String>,
)

private data class SystemStateBundle(
    val hardware: HardwareProfile,
    val audits: List<AgentActionLog>,
    val capture: ScreenCaptureContext,
    val captureActive: Boolean,
    val voice: VoiceAssistantState,
)
