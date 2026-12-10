package com.example.domain.model

enum class AgentStepStatus(val label: String) {
    QUEUED("Queued"),
    RUNNING("Running"),
    AWAITING_CONFIRMATION("Awaiting Approval"),
    COMPLETED("Completed"),
    DENIED("Denied by User"),
}

enum class SensitivityLevel(val label: String) {
    READ_ONLY("Read-Only"),
    APP_NAVIGATION("App Navigation"),
    SENSITIVE_ACTION("Sensitive / Irreversible"),
}

data class AgentStep(
    val label: String,
    val detail: String,
    val isDone: Boolean,
)

data class AgentActionLog(
    val id: String,
    val title: String,
    val targetApp: String,
    val description: String,
    val steps: List<AgentStep>,
    val status: AgentStepStatus,
    val sensitivity: SensitivityLevel,
    val timestampLabel: String,
    val durationMs: Int? = null,
    val confirmationPrompt: String? = null,
)

data class ScreenUiElement(
    val id: String,
    val role: String,
    val label: String,
    val boundsSummary: String,
    val isInteractive: Boolean,
)

data class ScreenCaptureContext(
    val id: String,
    val sourceApp: String,
    val resolution: String,
    val capturedAtLabel: String,
    val summary: String,
    val extractedKeyValues: List<Pair<String, String>>,
    val detectedUiElements: List<ScreenUiElement>,
    val isExplicitVisibleSession: Boolean = true,
)

enum class PermissionStatus(val label: String) {
    GRANTED_SIMULATED("Granted (Prototype)"),
    DENIED("Not Granted"),
    REVOKED("Revoked"),
}

data class PermissionModule(
    val id: String,
    val title: String,
    val androidApi: String,
    val manifestOrSystemSetting: String,
    val purpose: String,
    val scopeLabel: String,
    val status: PermissionStatus,
    val isSensitive: Boolean,
    val playPolicyNote: String,
)

enum class OfflineSpeechEngine(val label: String, val footprintMb: Int) {
    WHISPER_CPP_TINY("whisper.cpp (tiny.en INT8)", 78),
    SHERPA_ONNX_ZIPFORMER("Sherpa-ONNX Zipformer", 64),
    ANDROID_OFFLINE_STT("Android On-Device Recognizer", 0),
}

data class VoiceAssistantState(
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val isPushToTalkMode: Boolean = true,
    val wakeWordEnabled: Boolean = false,
    val selectedSttEngine: OfflineSpeechEngine = OfflineSpeechEngine.WHISPER_CPP_TINY,
    val ttsVoiceLabel: String = "Offline Piper En-US (Medium)",
    val lastTranscript: String = "Tap and hold Push-to-Talk to test simulated offline speech routing.",
    val waveformPhase: Float = 0f,
)
