package com.example.ui

import com.example.data.local.AttachmentEntity
import com.example.data.local.ConversationEntity
import com.example.data.local.MemoryFactEntity
import com.example.data.local.MessageEntity
import com.example.data.repository.JarvisSampleCatalog
import com.example.data.repository.MemorySaveUndoToken
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.HardwareProfile
import com.example.domain.model.InferenceMetricsSnapshot
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.PermissionModule
import com.example.domain.model.RamBudget
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import com.example.domain.model.VoiceAssistantState
import com.example.memory.MemoryProfileSummary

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
    val wakeWordConsentAcknowledged: Boolean = false,
    val speechSpeedPercent: Int = 100,
    val onlineTtsConfig: com.example.online.OnlineTtsConfig = com.example.online.OnlineTtsConfig(),
    val pendingFallbackOffer: PendingFallbackOffer? = null,
) {
    val activeModel: LocalModelSpec? get() = models.firstOrNull { it.isLoaded }
    val pendingConfirmationCount: Int get() = agentLogs.count { it.status == AgentStepStatus.AWAITING_CONFIRMATION }
}

internal data class StreamingSlice(
    val streamingResponse: String? = null,
    val streamingTps: Float = 0f,
)

data class MemorySavedNotice(
    val message: String,
    val undoTokens: List<MemorySaveUndoToken>,
)

internal data class ChatAndFilterSlice(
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
    val wakeWordConsentAckOverride: Boolean = false,
    val pendingFallbackOffer: PendingFallbackOffer? = null,
)

internal data class CoreStateBundle(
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

internal data class SystemStateBundle(
    val hardware: HardwareProfile,
    val audits: List<AgentActionLog>,
    val capture: ScreenCaptureContext,
    val captureActive: Boolean,
    val voice: VoiceAssistantState,
)

internal data class PermissionSnapshot(
    val notificationsEnabled: Boolean,
    val permissions: List<PermissionModule>,
    val isOnDeviceSttAvailable: Boolean,
)
