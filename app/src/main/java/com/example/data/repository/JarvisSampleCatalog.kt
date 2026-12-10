package com.example.data.repository

import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.domain.model.ModelFamily
import com.example.domain.model.ModelFormat
import com.example.domain.model.PermissionModule
import com.example.domain.model.PermissionStatus
import com.example.domain.model.QuantizationLevel
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext

/**
 * Curated architectural reference catalog.
 * Does NOT fabricate download URLs, SHA-256 digests, or pre-installed status:
 * users supply a verified HTTPS URL + SHA-256 or import a local .gguf via Android SAF.
 */
object JarvisSampleCatalog {

    fun initialModels(): List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "qwen25-1.5b-q4km",
            displayName = "Qwen 2.5 1.5B Instruct",
            family = ModelFamily.QWEN,
            parameterCount = "1.5B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 1.05f,
            estimatedRamGb = 1.45f,
            contextWindow = 4096,
            tpsEstimateNote = "Primary Mi 10T baseline benchmark target",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Smallest recommended Mi 10T bring-up target for llama.cpp CPU baseline validation.",
        ),
        LocalModelSpec(
            id = "qwen25-3b-q4km",
            displayName = "Qwen 2.5 3B Instruct",
            family = ModelFamily.QWEN,
            parameterCount = "3.1B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 1.98f,
            estimatedRamGb = 2.55f,
            contextWindow = 4096,
            tpsEstimateNote = "Measure on Mi 10T after 1.5B baseline",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Target daily assistant model; monitor MIUI physical RAM headroom during multitasking.",
        ),
        LocalModelSpec(
            id = "phi35-mini-q4km",
            displayName = "Phi-3.5 Mini Instruct",
            family = ModelFamily.PHI,
            parameterCount = "3.8B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 2.39f,
            estimatedRamGb = 3.10f,
            contextWindow = 4096,
            tpsEstimateNote = "Close heavy background apps on 8 GB devices",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Code/logic focused 3.8B GGUF; keep context <= 4096 on 8 GB physical RAM.",
        ),
        LocalModelSpec(
            id = "gemma2-2b-it-int4",
            displayName = "Gemma 2 2B IT (.task)",
            family = ModelFamily.GEMMA,
            parameterCount = "2.6B",
            quantization = QuantizationLevel.INT4_AWQ,
            format = ModelFormat.TASK_LITERT,
            compatibleBackend = RuntimeBackend.LITERT_LM,
            fileSizeGb = 1.45f,
            estimatedRamGb = 1.95f,
            contextWindow = 4096,
            tpsEstimateNote = "Deferred — Phase P2 LiteRT-LM backend",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Requires deferred LiteRT-LM backend (.task). Incompatible with llama.cpp.",
        ),
        LocalModelSpec(
            id = "qwen25-7b-q4km",
            displayName = "Qwen 2.5 7B Instruct",
            family = ModelFamily.QWEN,
            parameterCount = "7.6B",
            quantization = QuantizationLevel.Q4_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 4.68f,
            estimatedRamGb = 5.85f,
            contextWindow = 4096,
            tpsEstimateNote = "Blocked by default 3.8 GB physical RAM safety cap",
            downloadState = ModelDownloadState.NOT_DOWNLOADED,
            notes = "Exceeds safe physical RAM on 8 GB Mi 10T; retained to verify OOM guardrails.",
        ),
    )

    fun initialEmptyScreenCapture(): ScreenCaptureContext = ScreenCaptureContext(
        id = "cap-none",
        sourceApp = "No Active Capture",
        resolution = "—",
        capturedAtLabel = "No frame captured",
        summary = "Tap 'Capture Screen' to request explicit Android MediaProjection consent and inspect the visible screen locally.",
        extractedKeyValues = emptyList(),
        detectedUiElements = emptyList(),
        isExplicitVisibleSession = false,
    )

    fun initialPermissions(): List<PermissionModule> = listOf(
        PermissionModule(
            id = "perm_mediaprojection",
            title = "Screen Intelligence (MediaProjection)",
            androidApi = "MediaProjectionManager + ForegroundService",
            manifestOrSystemSetting = "FOREGROUND_SERVICE_MEDIA_PROJECTION + OS Consent Dialog",
            purpose = "Captures a visible single-frame screenshot only when explicitly triggered by the user, with a persistent status-bar indicator.",
            scopeLabel = "Single-session OS consent",
            status = PermissionStatus.DENIED,
            isSensitive = true,
            playPolicyNote = "Requires visible foreground notification and per-session system consent on Android 12+.",
        ),
        PermissionModule(
            id = "perm_accessibility",
            title = "UI Automation (AccessibilityService)",
            androidApi = "AccessibilityService + AccessibilityNodeInfo",
            manifestOrSystemSetting = "BIND_ACCESSIBILITY_SERVICE (Android Settings)",
            purpose = "Reads non-password UI trees and performs user-authorized clicks or app navigation.",
            scopeLabel = "Explicitly enabled in OS Settings",
            status = PermissionStatus.DENIED,
            isSensitive = true,
            playPolicyNote = "Never captures password fields or bypasses lockscreen/biometrics.",
        ),
        PermissionModule(
            id = "perm_mic",
            title = "Offline Voice Input (Microphone)",
            androidApi = "AudioRecord / SpeechRecognizer (RECORD_AUDIO)",
            manifestOrSystemSetting = "android.permission.RECORD_AUDIO",
            purpose = "Streams audio strictly to on-device SpeechRecognizer / local audio meter during Push-to-Talk.",
            scopeLabel = "Runtime permission",
            status = PermissionStatus.DENIED,
            isSensitive = false,
            playPolicyNote = "Requested only when user initiates Push-to-Talk.",
        ),
        PermissionModule(
            id = "perm_notifications",
            title = "Foreground Service Notifications",
            androidApi = "NotificationManager (API 33+ POST_NOTIFICATIONS)",
            manifestOrSystemSetting = "android.permission.POST_NOTIFICATIONS",
            purpose = "Displays live model download progress and visible Screen Capture status.",
            scopeLabel = "Automatic on Android 12; runtime on Android 13+",
            status = PermissionStatus.DENIED,
            isSensitive = false,
            playPolicyNote = "Ensures background downloads and MediaProjection are always visible.",
        ),
    )
}
