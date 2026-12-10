package com.example.data.repository

import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStep
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.InferenceMetricsSnapshot
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelFamily
import com.example.domain.model.ModelFormat
import com.example.domain.model.PermissionModule
import com.example.domain.model.PermissionStatus
import com.example.domain.model.QuantizationLevel
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import com.example.domain.model.ScreenUiElement
import com.example.domain.model.SensitivityLevel

object JarvisSampleCatalog {

    fun initialModels(): List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "gemma2-2b-it-int4",
            displayName = "Gemma 2 2B IT",
            family = ModelFamily.GEMMA,
            parameterCount = "2.6B",
            quantization = QuantizationLevel.INT4_AWQ,
            format = ModelFormat.TASK_LITERT,
            compatibleBackend = RuntimeBackend.LITERT_LM,
            fileSizeGb = 1.45f,
            estimatedRamGb = 1.95f,
            contextWindow = 4096,
            tpsEstimateMi10T = 23.4f,
            isDownloaded = true,
            isLoaded = false,
            sha256Short = "7a9f2d...c14b",
            notes = "Fastest Adreno 650 GPU-delegated assistant for daily voice & screen summaries.",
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
            estimatedRamGb = 2.45f,
            contextWindow = 8192,
            tpsEstimateMi10T = 18.4f,
            isDownloaded = true,
            isLoaded = true,
            sha256Short = "3f18a0...88e2",
            notes = "Balanced reasoning, structured JSON tool plans, and safe 8 GB RAM headroom.",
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
            estimatedRamGb = 3.05f,
            contextWindow = 8192,
            tpsEstimateMi10T = 14.6f,
            isDownloaded = true,
            isLoaded = false,
            sha256Short = "b4129c...10f9",
            notes = "Strong code & logic density on Kryo 585 CPU threads with NEON dotprod.",
        ),
        LocalModelSpec(
            id = "gemma3-4b-it-int4",
            displayName = "Gemma 3 4B IT",
            family = ModelFamily.GEMMA,
            parameterCount = "4.0B",
            quantization = QuantizationLevel.INT4_AWQ,
            format = ModelFormat.TASK_LITERT,
            compatibleBackend = RuntimeBackend.LITERT_LM,
            fileSizeGb = 2.65f,
            estimatedRamGb = 3.45f,
            contextWindow = 8192,
            tpsEstimateMi10T = 13.8f,
            isDownloaded = false,
            isLoaded = false,
            sha256Short = "9c04e1...42a7",
            notes = "Multimodal-capable LiteRT-LM bundle; tight fit when MIUI camera/browser is open.",
        ),
        LocalModelSpec(
            id = "phi4-mini-q5km",
            displayName = "Phi-4 Mini Instruct",
            family = ModelFamily.PHI,
            parameterCount = "3.8B",
            quantization = QuantizationLevel.Q5_K_M,
            format = ModelFormat.GGUF,
            compatibleBackend = RuntimeBackend.LLAMA_CPP,
            fileSizeGb = 2.86f,
            estimatedRamGb = 3.65f,
            contextWindow = 8192,
            tpsEstimateMi10T = 11.9f,
            isDownloaded = false,
            isLoaded = false,
            sha256Short = "5e72ba...90d3",
            notes = "Higher-precision Q5_K_M weights for coding workflows; close other heavy apps first.",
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
            tpsEstimateMi10T = 5.4f,
            isDownloaded = false,
            isLoaded = false,
            sha256Short = "d810fe...61c4",
            notes = "Exceeds safe physical RAM on 8 GB Mi 10T; triggers swap thrashing under MIUI.",
        ),
    )

    fun initialAgentLogs(): List<AgentActionLog> = listOf(
        AgentActionLog(
            id = "act-pending-1",
            title = "Send Drafted Reply in Messaging",
            targetApp = "Messages",
            description = "Prepared a reply summarizing your Mi 10T benchmark results. Requires explicit approval before tapping Send.",
            steps = listOf(
                AgentStep("Locate active conversation", "Accessibility node: com.android.messaging", true),
                AgentStep("Populate compose field", "Draft verified (142 chars)", true),
                AgentStep("Tap Send action button", "Blocked pending user authorization", false),
            ),
            status = AgentStepStatus.AWAITING_CONFIRMATION,
            sensitivity = SensitivityLevel.SENSITIVE_ACTION,
            timestampLabel = "Pending now",
            confirmationPrompt = "Allow JARVIS Agent to tap 'Send' in Messages? External messages cannot be undone.",
        ),
        AgentActionLog(
            id = "act-done-1",
            title = "Summarize Active Settings Screen",
            targetApp = "MIUI Settings",
            description = "Read visible battery & memory extension parameters via explicit MediaProjection session.",
            steps = listOf(
                AgentStep("Acquire MediaProjection frame", "1080x2400 single-frame snapshot", true),
                AgentStep("Run local OCR + element extraction", "6 nodes parsed in 140 ms", true),
                AgentStep("Return summary to Chat", "Delivered to active thread", true),
            ),
            status = AgentStepStatus.COMPLETED,
            sensitivity = SensitivityLevel.READ_ONLY,
            timestampLabel = "12m ago",
            durationMs = 890,
        ),
        AgentActionLog(
            id = "act-done-2",
            title = "Open Local Notes & Jump to Checklist",
            targetApp = "Obsidian",
            description = "Launched package via standard Android Intent and scrolled to 'Mi 10T Bring-up' heading.",
            steps = listOf(
                AgentStep("Launch Intent", "md.obsidian", true),
                AgentStep("Inspect accessible headings", "Found 'Mi 10T Bring-up'", true),
            ),
            status = AgentStepStatus.COMPLETED,
            sensitivity = SensitivityLevel.APP_NAVIGATION,
            timestampLabel = "1h ago",
            durationMs = 640,
        ),
    )

    fun initialScreenCapture(): ScreenCaptureContext = ScreenCaptureContext(
        id = "cap-miui-mem",
        sourceApp = "MIUI Additional Settings · Memory Extension",
        resolution = "1080 × 2400 (144Hz)",
        capturedAtLabel = "Prototype Sample Snapshot",
        summary = "MIUI Memory Extension is active (+5.0 GB swap allocated from UFS 3.1 storage). Physical LPDDR5 remains 8.0 GB.",
        extractedKeyValues = listOf(
            "Physical RAM" to "8.0 GB LPDDR5",
            "Virtual Swap" to "+5.0 GB Enabled",
            "Available UFS 3.1" to "40.2 GB",
        ),
        detectedUiElements = listOf(
            ScreenUiElement("node_1", "Switch", "Memory extension (+5 GB)", "[840, 612, 996, 680]", true),
            ScreenUiElement("node_2", "TextView", "Uses 5.0 GB of storage to expand RAM", "[72, 692, 820, 742]", false),
            ScreenUiElement("node_3", "Button", "Reboot to apply", "[72, 2100, 1008, 2224]", true),
        ),
        isExplicitVisibleSession = true,
    )

    fun initialPermissions(): List<PermissionModule> = listOf(
        PermissionModule(
            id = "perm_mediaprojection",
            title = "Screen Intelligence (MediaProjection)",
            androidApi = "MediaProjectionManager + ForegroundService",
            manifestOrSystemSetting = "FOREGROUND_SERVICE_MEDIA_PROJECTION + OS Consent Dialog",
            purpose = "Captures visible screen frames only when explicitly triggered by the user, with a persistent status-bar indicator.",
            scopeLabel = "Single-screen explicit session",
            status = PermissionStatus.DENIED,
            isSensitive = true,
            playPolicyNote = "Requires visible foreground notification and per-session system consent on Android 12+.",
        ),
        PermissionModule(
            id = "perm_accessibility",
            title = "UI Automation (AccessibilityService)",
            androidApi = "AccessibilityService + AccessibilityNodeInfo",
            manifestOrSystemSetting = "BIND_ACCESSIBILITY_SERVICE (Manual OS Settings Toggle)",
            purpose = "Reads structured UI trees and executes user-approved taps or navigation steps in supported apps.",
            scopeLabel = "Allowlisted apps · Confirm sensitive actions",
            status = PermissionStatus.DENIED,
            isSensitive = true,
            playPolicyNote = "Must disclose exact automation purpose; never bypasses lockscreen, biometrics, or payment dialogs.",
        ),
        PermissionModule(
            id = "perm_mic",
            title = "Offline Voice Input (Microphone)",
            androidApi = "AudioRecord + RECORD_AUDIO",
            manifestOrSystemSetting = "android.permission.RECORD_AUDIO",
            purpose = "Streams PCM audio locally to whisper.cpp / Sherpa-ONNX for offline speech-to-text.",
            scopeLabel = "Push-to-talk active only",
            status = PermissionStatus.GRANTED_SIMULATED,
            isSensitive = false,
            playPolicyNote = "Requested only when entering Push-to-Talk or enabling optional wake-word.",
        ),
        PermissionModule(
            id = "perm_notifications",
            title = "Runtime & Agent Service Alerts",
            androidApi = "NotificationManager (Foreground Service)",
            manifestOrSystemSetting = "POST_NOTIFICATIONS (Android 13+)",
            purpose = "Displays active model RAM lock, background GGUF download progress, and live Screen Capture indicator.",
            scopeLabel = "Persistent runtime transparency",
            status = PermissionStatus.GRANTED_SIMULATED,
            isSensitive = false,
            playPolicyNote = "Keeps long-running local inference and model downloads transparent to the user.",
        ),
    )

    fun initialMetricsTimeline(): List<InferenceMetricsSnapshot> = listOf(
        InferenceMetricsSnapshot("09:41", 19.2f, 240, 4820),
        InferenceMetricsSnapshot("09:44", 18.7f, 255, 5010),
        InferenceMetricsSnapshot("09:48", 18.4f, 270, 5120),
        InferenceMetricsSnapshot("09:51", 17.9f, 285, 5180),
        InferenceMetricsSnapshot("09:55", 18.5f, 260, 5090),
    )
}
