package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ConversationEntity
import com.example.data.local.JarvisDatabase
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.example.data.repository.JarvisSampleCatalog
import com.example.data.repository.MemoryRepository
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStep
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.HardwareProfile
import com.example.domain.model.InferenceMetricsSnapshot
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.OfflineSpeechEngine
import com.example.domain.model.PermissionModule
import com.example.domain.model.PermissionStatus
import com.example.domain.model.RamBudget
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import com.example.domain.model.SensitivityLevel
import com.example.domain.model.VoiceAssistantState
import com.example.runtime.HardwareTelemetryProvider
import com.example.runtime.ModelLoadResult
import com.example.runtime.SimulatedLocalInferenceAdapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class JarvisUiState(
    val models: List<LocalModelSpec> = emptyList(),
    val selectedBackendFilter: RuntimeBackend? = null,
    val ramBudget: RamBudget = RamBudget(8192, 5120, 2660, 2508, 320),
    val runtimeNotice: String? = null,
    val conversations: List<ConversationEntity> = emptyList(),
    val activeConversationId: String? = null,
    val activeMessages: List<MessageEntity> = emptyList(),
    val streamingResponse: String? = null,
    val streamingTps: Float = 0f,
    val isGenerating: Boolean = false,
    val injectMemoryContext: Boolean = true,
    val attachScreenContext: Boolean = false,
    val memoryFacts: List<MemoryFactEntity> = emptyList(),
    val memorySearchQuery: String = "",
    val memoryCategoryFilter: String = "ALL",
    val agentLogs: List<AgentActionLog> = emptyList(),
    val screenCapture: ScreenCaptureContext = JarvisSampleCatalog.initialScreenCapture(),
    val isScreenSessionActive: Boolean = false,
    val permissions: List<PermissionModule> = emptyList(),
    val voiceState: VoiceAssistantState = VoiceAssistantState(),
    val hardwareProfile: HardwareProfile,
    val metricsTimeline: List<InferenceMetricsSnapshot> = emptyList(),
    val offlineOnly: Boolean = true,
    val autoUnloadMinutes: Int = 10,
    val contextWindow: Int = 4096,
    val requireAgentConfirmation: Boolean = true,
    val darkTheme: Boolean = true,
    val kvQuant: String = "Q8_0",
) {
    val activeModel: LocalModelSpec? get() = models.firstOrNull { it.isLoaded }
    val pendingConfirmationCount: Int get() = agentLogs.count { it.status == AgentStepStatus.AWAITING_CONFIRMATION }
}

private data class RuntimeUiSlice(
    val models: List<LocalModelSpec> = JarvisSampleCatalog.initialModels(),
    val selectedBackendFilter: RuntimeBackend? = null,
    val runtimeNotice: String? = null,
    val activeConversationId: String? = null,
    val streamingResponse: String? = null,
    val streamingTps: Float = 0f,
    val isGenerating: Boolean = false,
    val injectMemoryContext: Boolean = true,
    val attachScreenContext: Boolean = false,
    val memorySearchQuery: String = "",
    val memoryCategoryFilter: String = "ALL",
)

private data class SystemUiSlice(
    val agentLogs: List<AgentActionLog> = JarvisSampleCatalog.initialAgentLogs(),
    val screenCapture: ScreenCaptureContext = JarvisSampleCatalog.initialScreenCapture(),
    val isScreenSessionActive: Boolean = false,
    val permissions: List<PermissionModule> = JarvisSampleCatalog.initialPermissions(),
    val voiceState: VoiceAssistantState = VoiceAssistantState(),
    val metricsTimeline: List<InferenceMetricsSnapshot> = JarvisSampleCatalog.initialMetricsTimeline(),
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    private val database = JarvisDatabase.getInstance(application)
    private val memoryRepository = MemoryRepository(
        conversationDao = database.conversationDao(),
        memoryFactDao = database.memoryFactDao(),
        preferenceDao = database.preferenceDao(),
    )
    private val telemetryProvider = HardwareTelemetryProvider(application)
    private val liteRtRuntime = SimulatedLocalInferenceAdapter(RuntimeBackend.LITERT_LM)
    private val llamaCppRuntime = SimulatedLocalInferenceAdapter(RuntimeBackend.LLAMA_CPP)

    private val initialHardware = telemetryProvider.readHardwareProfile()
    private val runtimeSlice = MutableStateFlow(RuntimeUiSlice())
    private val systemSlice = MutableStateFlow(SystemUiSlice())

    private var generationJob: Job? = null
    private var downloadJob: Job? = null

    private val activeMessagesFlow = runtimeSlice
        .flatMapLatest { slice ->
            val convId = slice.activeConversationId
            if (convId == null) flowOf(emptyList())
            else memoryRepository.observeMessages(convId)
        }

    val uiState: StateFlow<JarvisUiState> = combine(
        runtimeSlice,
        systemSlice,
        memoryRepository.conversations,
        activeMessagesFlow,
        memoryRepository.memoryFacts,
        memoryRepository.preferencesMap,
    ) { values ->
        val rSlice = values[0] as RuntimeUiSlice
        val sSlice = values[1] as SystemUiSlice
        @Suppress("UNCHECKED_CAST")
        val conversations = values[2] as List<ConversationEntity>
        @Suppress("UNCHECKED_CAST")
        val messages = values[3] as List<MessageEntity>
        @Suppress("UNCHECKED_CAST")
        val memories = values[4] as List<MemoryFactEntity>
        @Suppress("UNCHECKED_CAST")
        val prefs = values[5] as Map<String, String>

        val resolvedConvId = rSlice.activeConversationId ?: conversations.firstOrNull()?.id
        val loadedModel = rSlice.models.firstOrNull { it.isLoaded }
        val contextWindow = prefs[MemoryRepository.PREF_CONTEXT_WINDOW]?.toIntOrNull() ?: 4096
        val modelMb = loadedModel?.let { (it.estimatedRamGb * 1024).toInt() } ?: 0
        val kvMb = if (loadedModel != null) ((contextWindow / 4096f) * 320).toInt() else 0
        val totalPhysMb = (initialHardware.physicalRamGb * 1024).toInt()

        val filteredMemories = memories.filter { fact ->
            val matchesCategory = rSlice.memoryCategoryFilter == "ALL" || fact.category == rSlice.memoryCategoryFilter
            val matchesQuery = rSlice.memorySearchQuery.isBlank() ||
                fact.keyLabel.contains(rSlice.memorySearchQuery, ignoreCase = true) ||
                fact.content.contains(rSlice.memorySearchQuery, ignoreCase = true)
            matchesCategory && matchesQuery
        }

        JarvisUiState(
            models = rSlice.models,
            selectedBackendFilter = rSlice.selectedBackendFilter,
            ramBudget = RamBudget(
                totalPhysicalMb = totalPhysMb,
                virtualSwapMb = (initialHardware.virtualRamGb * 1024).toInt(),
                osReservedMb = 2660,
                modelLoadedMb = modelMb,
                kvCacheMb = kvMb,
            ),
            runtimeNotice = rSlice.runtimeNotice,
            conversations = conversations,
            activeConversationId = resolvedConvId,
            activeMessages = messages,
            streamingResponse = rSlice.streamingResponse,
            streamingTps = rSlice.streamingTps,
            isGenerating = rSlice.isGenerating,
            injectMemoryContext = rSlice.injectMemoryContext,
            attachScreenContext = rSlice.attachScreenContext,
            memoryFacts = filteredMemories,
            memorySearchQuery = rSlice.memorySearchQuery,
            memoryCategoryFilter = rSlice.memoryCategoryFilter,
            agentLogs = sSlice.agentLogs,
            screenCapture = sSlice.screenCapture,
            isScreenSessionActive = sSlice.isScreenSessionActive,
            permissions = sSlice.permissions,
            voiceState = sSlice.voiceState,
            hardwareProfile = initialHardware,
            metricsTimeline = sSlice.metricsTimeline,
            offlineOnly = prefs[MemoryRepository.PREF_OFFLINE_ONLY]?.toBooleanStrictOrNull() ?: true,
            autoUnloadMinutes = prefs[MemoryRepository.PREF_AUTO_UNLOAD_MINUTES]?.toIntOrNull() ?: 10,
            contextWindow = contextWindow,
            requireAgentConfirmation = prefs[MemoryRepository.PREF_REQUIRE_AGENT_CONFIRM]?.toBooleanStrictOrNull() ?: true,
            darkTheme = prefs[MemoryRepository.PREF_DARK_THEME]?.toBooleanStrictOrNull() ?: true,
            kvQuant = prefs[MemoryRepository.PREF_KV_QUANT] ?: "Q8_0",
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = JarvisUiState(hardwareProfile = initialHardware),
    )

    init {
        viewModelScope.launch {
            memoryRepository.ensureSeeded()
            memoryRepository.conversations.collect { list ->
                if (runtimeSlice.value.activeConversationId == null && list.isNotEmpty()) {
                    runtimeSlice.update { it.copy(activeConversationId = list.first().id) }
                }
            }
        }
    }

    fun selectConversation(conversationId: String) {
        runtimeSlice.update { it.copy(activeConversationId = conversationId) }
    }

    fun createNewConversation() {
        viewModelScope.launch {
            val activeModelId = uiState.value.activeModel?.id ?: "qwen25-3b-q4km"
            val nextNumber = uiState.value.conversations.size + 1
            val id = memoryRepository.createConversation(
                title = "Local Session #$nextNumber",
                modelId = activeModelId,
            )
            runtimeSlice.update { it.copy(activeConversationId = id) }
        }
    }

    fun toggleMemoryInjection() {
        runtimeSlice.update { it.copy(injectMemoryContext = !it.injectMemoryContext) }
    }

    fun toggleScreenContextAttachment() {
        runtimeSlice.update { it.copy(attachScreenContext = !it.attachScreenContext) }
    }

    fun sendPrompt(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || runtimeSlice.value.isGenerating) return

        val state = uiState.value
        val activeModel = state.activeModel
        if (activeModel == null) {
            runtimeSlice.update {
                it.copy(runtimeNotice = "No local model is loaded. Load a model in the Models tab first.")
            }
            return
        }

        generationJob?.cancel()
        generationJob = viewModelScope.launch {
            val convId = state.activeConversationId
                ?: memoryRepository.createConversation(
                    title = prompt.take(36),
                    modelId = activeModel.id,
                )
            runtimeSlice.update { it.copy(activeConversationId = convId, isGenerating = true, streamingResponse = "", streamingTps = 0f) }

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

            val runtime = when (activeModel.compatibleBackend) {
                RuntimeBackend.LITERT_LM -> liteRtRuntime
                RuntimeBackend.LLAMA_CPP -> llamaCppRuntime
            }

            val memories = if (state.injectMemoryContext) state.memoryFacts.take(3) else emptyList()
            val screenCtx = if (state.attachScreenContext) state.screenCapture else null

            val fullText = StringBuilder()
            var lastTps = activeModel.tpsEstimateMi10T
            var lastTtft = 220
            var totalTokens = 0

            runtime.streamCompletion(
                prompt = prompt,
                model = activeModel,
                injectedMemories = memories,
                screenContext = screenCtx,
            ).collect { chunk ->
                if (fullText.isNotEmpty()) fullText.append(' ')
                fullText.append(chunk.textDelta)
                lastTps = chunk.tokensPerSecond
                lastTtft = chunk.ttftMs
                totalTokens = chunk.totalTokens
                runtimeSlice.update {
                    it.copy(
                        streamingResponse = fullText.toString(),
                        streamingTps = chunk.tokensPerSecond,
                    )
                }
            }

            memoryRepository.appendMessage(
                conversationId = convId,
                role = "ASSISTANT",
                content = fullText.toString(),
                modelName = activeModel.displayName,
                backendName = activeModel.compatibleBackend.displayName,
                tokensPerSec = lastTps,
                ttftMs = lastTtft,
                tokenCount = totalTokens,
                isSimulatedRuntime = true,
            )

            systemSlice.update { sys ->
                val newPoint = InferenceMetricsSnapshot(
                    timestampLabel = "Now",
                    tokensPerSecond = lastTps,
                    ttftMs = lastTtft,
                    memoryMb = uiState.value.ramBudget.usedPhysicalMb,
                )
                sys.copy(metricsTimeline = (sys.metricsTimeline.takeLast(5) + newPoint))
            }

            runtimeSlice.update {
                it.copy(
                    isGenerating = false,
                    streamingResponse = null,
                    streamingTps = 0f,
                )
            }
        }
    }

    fun stopGeneration() {
        generationJob?.cancel()
        runtimeSlice.update { it.copy(isGenerating = false, streamingResponse = null) }
    }

    fun setBackendFilter(backend: RuntimeBackend?) {
        runtimeSlice.update { it.copy(selectedBackendFilter = backend) }
    }

    fun dismissRuntimeNotice() {
        runtimeSlice.update { it.copy(runtimeNotice = null) }
    }

    fun simulateDownloadModel(modelId: String) {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            for (step in 1..5) {
                val progress = step / 5f
                runtimeSlice.update { slice ->
                    slice.copy(
                        models = slice.models.map { m ->
                            if (m.id == modelId) m.copy(
                                downloadProgress = progress,
                                isDownloaded = step == 5,
                            ) else m
                        }
                    )
                }
                delay(180)
            }
            runtimeSlice.update {
                it.copy(runtimeNotice = "Prototype download complete (simulated local storage allocation).")
            }
        }
    }

    fun loadModel(modelId: String, requestedBackend: RuntimeBackend? = null) {
        viewModelScope.launch {
            val target = runtimeSlice.value.models.firstOrNull { it.id == modelId } ?: return@launch
            if (!target.isDownloaded) {
                runtimeSlice.update {
                    it.copy(runtimeNotice = "Download ${target.displayName} weights first before loading into RAM.")
                }
                return@launch
            }
            val backendToUse = requestedBackend ?: target.compatibleBackend
            val runtime = when (backendToUse) {
                RuntimeBackend.LITERT_LM -> liteRtRuntime
                RuntimeBackend.LLAMA_CPP -> llamaCppRuntime
            }
            val availablePhysicalGb = (uiState.value.hardwareProfile.physicalRamGb - 2.6f).coerceAtLeast(1.5f)
            when (val result = runtime.loadModel(target, availablePhysicalGb)) {
                is ModelLoadResult.Loaded -> {
                    runtimeSlice.update { slice ->
                        slice.copy(
                            models = slice.models.map { m -> m.copy(isLoaded = m.id == modelId) },
                            runtimeNotice = "Loaded ${target.displayName} into ${backendToUse.displayName} (~${target.estimatedRamGb} GB).",
                        )
                    }
                }
                is ModelLoadResult.IncompatibleRuntime -> {
                    runtimeSlice.update { it.copy(runtimeNotice = result.reason) }
                }
                is ModelLoadResult.InsufficientRam -> {
                    runtimeSlice.update {
                        it.copy(
                            runtimeNotice = "Blocked load: ${target.displayName} needs ~${result.requiredGb} GB, " +
                                "exceeding safe ${"%.1f".format(result.availableGb)} GB Mi 10T physical headroom."
                        )
                    }
                }
            }
        }
    }

    fun unloadActiveModel() {
        viewModelScope.launch {
            liteRtRuntime.unloadModel()
            llamaCppRuntime.unloadModel()
            runtimeSlice.update { slice ->
                slice.copy(
                    models = slice.models.map { it.copy(isLoaded = false) },
                    runtimeNotice = "Unloaded active model weights and reclaimed KV cache RAM.",
                )
            }
        }
    }

    fun updateMemorySearch(query: String) {
        runtimeSlice.update { it.copy(memorySearchQuery = query) }
    }

    fun setMemoryCategoryFilter(category: String) {
        runtimeSlice.update { it.copy(memoryCategoryFilter = category) }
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
            if (runtimeSlice.value.activeConversationId == id) {
                runtimeSlice.update { it.copy(activeConversationId = null) }
            }
        }
    }

    fun clearAllLocalMemory() {
        viewModelScope.launch {
            memoryRepository.clearAllUserMemory()
            runtimeSlice.update { it.copy(activeConversationId = null, runtimeNotice = "Cleared local Room conversations and memory facts.") }
        }
    }

    fun triggerSimulatedScreenCapture() {
        systemSlice.update { sys ->
            val toggled = !sys.isScreenSessionActive
            val updatedCapture = if (toggled) {
                sys.screenCapture.copy(capturedAtLabel = "Active Prototype Session · Just now")
            } else {
                sys.screenCapture.copy(capturedAtLabel = "Session stopped by user")
            }
            sys.copy(
                isScreenSessionActive = toggled,
                screenCapture = updatedCapture,
            )
        }
    }

    fun queueSimulatedAgentAction(title: String, targetApp: String, sensitivity: SensitivityLevel) {
        val requireConfirm = uiState.value.requireAgentConfirmation && sensitivity == SensitivityLevel.SENSITIVE_ACTION
        val newLog = AgentActionLog(
            id = "act-${UUID.randomUUID().toString().take(6)}",
            title = title,
            targetApp = targetApp,
            description = "Prototype workflow queued for $targetApp via AccessibilityBridge interface.",
            steps = listOf(
                AgentStep("Check permission & allowlist", "$targetApp verified", true),
                AgentStep("Inspect AccessibilityNodeInfo tree", "Interactive targets located", true),
                AgentStep(
                    label = if (requireConfirm) "Await explicit user approval" else "Execute step",
                    detail = if (requireConfirm) "Sensitive action locked" else "Simulated execution complete",
                    isDone = !requireConfirm,
                ),
            ),
            status = if (requireConfirm) AgentStepStatus.AWAITING_CONFIRMATION else AgentStepStatus.COMPLETED,
            sensitivity = sensitivity,
            timestampLabel = "Just now",
            durationMs = if (requireConfirm) null else 420,
            confirmationPrompt = if (requireConfirm) "Approve '$title' in $targetApp? This is a prototype confirmation gate." else null,
        )
        systemSlice.update { it.copy(agentLogs = listOf(newLog) + it.agentLogs) }
    }

    fun approvePendingAction(actionId: String) {
        systemSlice.update { sys ->
            sys.copy(
                agentLogs = sys.agentLogs.map { log ->
                    if (log.id == actionId) {
                        log.copy(
                            status = AgentStepStatus.COMPLETED,
                            timestampLabel = "Approved · Just now",
                            durationMs = 310,
                            steps = log.steps.map { it.copy(isDone = true) },
                            confirmationPrompt = null,
                        )
                    } else log
                }
            )
        }
    }

    fun denyPendingAction(actionId: String) {
        systemSlice.update { sys ->
            sys.copy(
                agentLogs = sys.agentLogs.map { log ->
                    if (log.id == actionId) {
                        log.copy(
                            status = AgentStepStatus.DENIED,
                            timestampLabel = "Denied · Just now",
                            confirmationPrompt = null,
                        )
                    } else log
                }
            )
        }
    }

    fun toggleSimulatedPermission(permissionId: String) {
        systemSlice.update { sys ->
            sys.copy(
                permissions = sys.permissions.map { perm ->
                    if (perm.id == permissionId) {
                        val nextStatus = when (perm.status) {
                            PermissionStatus.GRANTED_SIMULATED -> PermissionStatus.REVOKED
                            PermissionStatus.DENIED, PermissionStatus.REVOKED -> PermissionStatus.GRANTED_SIMULATED
                        }
                        perm.copy(status = nextStatus)
                    } else perm
                }
            )
        }
    }

    fun togglePushToTalk() {
        val currentlyListening = systemSlice.value.voiceState.isListening
        if (!currentlyListening) {
            systemSlice.update { sys ->
                sys.copy(
                    voiceState = sys.voiceState.copy(
                        isListening = true,
                        lastTranscript = "Listening locally via ${sys.voiceState.selectedSttEngine.label} (simulated)...",
                    )
                )
            }
        } else {
            systemSlice.update { sys ->
                sys.copy(
                    voiceState = sys.voiceState.copy(
                        isListening = false,
                        lastTranscript = "Check Mi 10T RAM budget and switch to Gemma 2 2B if headroom drops.",
                    )
                )
            }
        }
    }

    fun toggleWakeWord() {
        systemSlice.update { sys ->
            sys.copy(voiceState = sys.voiceState.copy(wakeWordEnabled = !sys.voiceState.wakeWordEnabled))
        }
    }

    fun selectSttEngine(engine: OfflineSpeechEngine) {
        systemSlice.update { sys ->
            sys.copy(voiceState = sys.voiceState.copy(selectedSttEngine = engine))
        }
    }

    fun setOfflineOnly(enabled: Boolean) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_OFFLINE_ONLY, enabled.toString())
    }

    fun setAutoUnloadMinutes(minutes: Int) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_AUTO_UNLOAD_MINUTES, minutes.toString())
    }

    fun setContextWindow(window: Int) = viewModelScope.launch {
        memoryRepository.setPreference(MemoryRepository.PREF_CONTEXT_WINDOW, window.toString())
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
